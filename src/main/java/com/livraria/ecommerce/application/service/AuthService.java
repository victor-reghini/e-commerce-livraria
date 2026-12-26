package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.domain.exception.AuthenticationFailedException;
import com.livraria.ecommerce.domain.exception.TenantNotFoundException;
import com.livraria.ecommerce.domain.model.permission.RolePermissions;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.model.user.User;
import com.livraria.ecommerce.domain.port.in.AuthUseCase;
import com.livraria.ecommerce.domain.port.out.TenantRepositoryPort;
import com.livraria.ecommerce.domain.port.out.UserRepositoryPort;
import com.livraria.ecommerce.infrastructure.security.JwtTokenProvider;
import com.livraria.ecommerce.infrastructure.security.UserSessionStore.TokenSession;
import com.livraria.ecommerce.infrastructure.security.UserSessionStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.livraria.ecommerce.infrastructure.security.LoginAttemptLimiter;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class AuthService implements AuthUseCase {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String REDIS_REFRESH_PREFIX = "auth:refresh:";

    private final UserRepositoryPort userRepository;
    private final TenantRepositoryPort tenantRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final StringRedisTemplate redisTemplate;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final UserSessionStore sessions;

    public AuthService(UserRepositoryPort userRepository,
                       TenantRepositoryPort tenantRepository,
                       PasswordEncoder passwordEncoder,
                       JwtTokenProvider jwtTokenProvider,
                       StringRedisTemplate redisTemplate,
                       LoginAttemptLimiter loginAttemptLimiter,
                       UserSessionStore sessions) {
        this.userRepository = userRepository;
        this.tenantRepository = tenantRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.redisTemplate = redisTemplate;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.sessions = sessions;
    }

    @Override
    @Transactional(readOnly = true)
    public AuthResult authenticate(AuthCommand command) {
        loginAttemptLimiter.assertAllowed(command.tenantId(), command.email());

        User user = userRepository.findByEmailAndTenantId(command.email(), command.tenantId())
                .orElseThrow(() -> {
                    loginAttemptLimiter.recordFailure(command.tenantId(), command.email());
                    return new AuthenticationFailedException("Credenciais inválidas para o tenant informado");
                });

        if (!user.isActive()) {
            throw new AuthenticationFailedException("Usuário inativo no sistema");
        }

        if (!passwordEncoder.matches(command.password(), user.getPasswordHash())) {
            loginAttemptLimiter.recordFailure(command.tenantId(), command.email());
            throw new AuthenticationFailedException("Credenciais inválidas para o tenant informado");
        }

        if (userRepository.isExpired(user.getId())) {
            log.warn("Login recusado: conta temporária expirada (userId={})", user.getId());
            throw new AuthenticationFailedException("Credenciais inválidas para o tenant informado");
        }

        loginAttemptLimiter.reset(command.tenantId(), command.email());

        return issueTokens(user, new TokenSession(user.getId(), user.getTenantId(), UUID.randomUUID(),
                sessions.currentVersion(user.getTenantId(), user.getId())));
    }

    @Override
    @Transactional(readOnly = true)
    public AuthResult refreshToken(String refreshToken) {
        if (!jwtTokenProvider.validateToken(refreshToken) || !jwtTokenProvider.isRefreshToken(refreshToken)) {
            throw new AuthenticationFailedException("Refresh token inválido ou expirado");
        }

        TokenSession session = jwtTokenProvider.getSession(refreshToken);
        if (sessions.findActive(session).isEmpty()) {
            throw new AuthenticationFailedException("Sessão encerrada. Faça login novamente.");
        }
        if (!isCurrentRefreshToken(session, refreshToken)) {
            throw new AuthenticationFailedException("Refresh token revogado ou substituído");
        }

        User user = userRepository.findById(session.userId())
                .orElseThrow(() -> new AuthenticationFailedException("Usuário não encontrado"));

        // Token anterior à versão com sessões: ganha uma identificação na primeira renovação
        UUID sessionId = session.sessionId() != null ? session.sessionId() : UUID.randomUUID();
        return issueTokens(user, new TokenSession(session.userId(), session.tenantId(), sessionId, session.version()));
    }

    private AuthResult issueTokens(User user, TokenSession session) {
        Set<String> permissions = RolePermissions.getPermissionsForRole(user.getRole());
        String accessToken = jwtTokenProvider.generateAccessToken(user, permissions, session);
        String refreshToken = jwtTokenProvider.generateRefreshToken(user, session);

        storeRefreshToken(session, refreshToken);

        return new AuthResult(
                accessToken,
                refreshToken,
                "Bearer",
                jwtTokenProvider.getExpirationSeconds(),
                user.getId(),
                user.getTenantId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                permissions
        );
    }

    // Sem @Transactional: a transação prenderia a conexão à loja da requisição, e o RLS esconderia o usuário
    @Override
    public void logout(String token) {
        if (token != null && jwtTokenProvider.validateToken(token)) {
            sessions.revoke(jwtTokenProvider.getSession(token), jwtTokenProvider.getRefreshExpirationSeconds());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public TenantPublicInfo resolveTenantForLogin(String domainOrSlug) {
        if (domainOrSlug == null || domainOrSlug.isBlank()) {
            throw new TenantNotFoundException("Identificador de loja não informado");
        }

        String cleaned = domainOrSlug.trim();
        Optional<Tenant> tenantOpt = Optional.empty();

        // 1. Tenta buscar diretamente por ID caso o identificador seja um UUID válido
        try {
            UUID tenantId = UUID.fromString(cleaned);
            tenantOpt = tenantRepository.findById(tenantId);
        } catch (IllegalArgumentException ignored) {
            // Não é UUID, prossegue com busca por slug ou domínio
        }

        // 2. Tenta buscar por slug
        if (tenantOpt.isEmpty()) {
            tenantOpt = tenantRepository.findBySlug(cleaned.toLowerCase());
        }

        // 3. Tenta buscar por domínio
        if (tenantOpt.isEmpty()) {
            tenantOpt = tenantRepository.findByDomain(cleaned.toLowerCase());
        }

        // 4. Fallback para localhost em ambiente de desenvolvimento local quando acessado via IP
        if (tenantOpt.isEmpty() && ("127.0.0.1".equals(cleaned) || "localhost".equalsIgnoreCase(cleaned))) {
            tenantOpt = tenantRepository.findByDomain("localhost");
        }

        Tenant tenant = tenantOpt.orElseThrow(() ->
                new TenantNotFoundException("Livraria/Loja não encontrada com o identificador: " + domainOrSlug));

        return new TenantPublicInfo(
                tenant.getId(),
                tenant.getSlug(),
                tenant.getName(),
                tenant.getTradeName(),
                filterPublicSettings(tenant.getSettings())
        );
    }

    private Map<String, Object> filterPublicSettings(Map<String, Object> settings) {
        if (settings == null || settings.isEmpty()) {
            return java.util.Collections.emptyMap();
        }
        java.util.Set<String> allowedKeys = java.util.Set.of(
                "logoUrl", "logo_url",
                "primaryColor", "primary_color",
                "secondaryColor", "secondary_color",
                "faviconUrl", "tagline", "topBarMessage",
                "freeShippingThreshold", "supportEmail", "supportPhone",
                "whatsappNumber", "instagramUrl", "facebookUrl",
                "address", "footerText"
        );
        Map<String, Object> safe = new java.util.LinkedHashMap<>();
        settings.forEach((key, value) -> {
            if (key != null && value != null && allowedKeys.contains(key)) {
                safe.put(key, value);
            }
        });
        return safe;
    }

    private void storeRefreshToken(TokenSession session, String refreshToken) {
        try {
            long duration = jwtTokenProvider.getRefreshExpirationSeconds();
            redisTemplate.opsForValue().set(refreshKey(session), refreshToken, Duration.ofSeconds(duration));
        } catch (Exception e) {
            log.warn("Não foi possível persistir o refresh token no Redis: {}", e.getMessage());
        }
    }

    /** Um registro por sessão: entrar em outro aparelho não derruba este. */
    private static String refreshKey(TokenSession session) {
        return REDIS_REFRESH_PREFIX + session.userId() + ":" + session.sessionId();
    }

    /** Impede reusar um refresh token já trocado. O encerramento da sessão não depende do Redis (UserSessionStore). */
    private boolean isCurrentRefreshToken(TokenSession session, String refreshToken) {
        try {
            String storedToken = redisTemplate.opsForValue().get(refreshKey(session));
            return storedToken == null || storedToken.equals(refreshToken);
        } catch (Exception e) {
            log.warn("Falha ao checar refresh token no Redis, permitindo fallback: {}", e.getMessage());
            return true;
        }
    }
}
