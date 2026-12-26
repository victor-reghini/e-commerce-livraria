package com.livraria.ecommerce.infrastructure.security;

import com.livraria.ecommerce.domain.model.permission.RolePermissions;
import com.livraria.ecommerce.domain.model.user.UserRole;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final JwtTokenProvider tokenProvider;
    private final HandlerExceptionResolver exceptionResolver;

    public JwtAuthenticationFilter(JwtTokenProvider tokenProvider,
                                   @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.tokenProvider = tokenProvider;
        this.exceptionResolver = exceptionResolver;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String jwt = resolveToken(request);

        if (StringUtils.hasText(jwt) && tokenProvider.validateToken(jwt) && tokenProvider.isAccessToken(jwt)) {
            UUID userId = tokenProvider.getUserIdFromToken(jwt);
            UUID tenantId = tokenProvider.getTenantIdFromToken(jwt);
            UserRole role = tokenProvider.getRoleFromToken(jwt);

            // O login vale só para a própria loja: trocar o X-Tenant-ID não dá acesso a outra (exceto SUPER_ADMIN)
            UUID requestedTenant = TenantContext.getTenantId().orElse(tenantId);
            if (role != UserRole.SUPER_ADMIN && !requestedTenant.equals(tenantId)) {
                log.warn("Acesso entre lojas recusado: usuário {} da loja {} pediu a loja {}", userId, tenantId, requestedTenant);
                exceptionResolver.resolveException(request, response, null,
                        new AccessDeniedException("Seu login não dá acesso à loja informada."));
                return;
            }

            String email = tokenProvider.getEmailFromToken(jwt);
            String name = tokenProvider.getClaims(jwt).get("name", String.class);

            List<String> tokenPermissions = tokenProvider.getPermissionsFromToken(jwt);
            Set<String> permissions = new HashSet<>(tokenPermissions);
            if (permissions.isEmpty()) {
                permissions.addAll(RolePermissions.getPermissionsForRole(role));
            }

            UserPrincipal principal = new UserPrincipal(userId, tenantId, name, email, role, permissions);

            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

            SecurityContextHolder.getContext().setAuthentication(authentication);

            // Garante que o contexto de tenant da conexão do banco respeite o tenant do JWT
            if (TenantContext.getTenantId().isEmpty()) {
                TenantContext.setTenantId(tenantId);
            }
        }

        filterChain.doFilter(request, response);
    }

    private String resolveToken(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }
}
