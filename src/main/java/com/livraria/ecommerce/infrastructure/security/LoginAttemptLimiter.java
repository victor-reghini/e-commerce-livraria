package com.livraria.ecommerce.infrastructure.security;

import com.livraria.ecommerce.domain.exception.TooManyRequestsException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * Proteção contra força bruta no login: conta falhas por (tenant, e-mail) em uma janela e bloqueia novas
 * tentativas ao atingir o limite. Independe do IP do cliente (que atrás do balanceador pode não ser confiável).
 * Se o Redis estiver indisponível o limitador "falha aberto" (não impede o login legítimo) e registra o erro.
 */
@Component
public class LoginAttemptLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptLimiter.class);
    private static final String PREFIX = "auth:login-fail:";

    private final StringRedisTemplate redis;
    private final int maxFailures;
    private final Duration window;

    public LoginAttemptLimiter(StringRedisTemplate redis,
                               @Value("${app.security.login.max-failures:5}") int maxFailures,
                               @Value("${app.security.login.window-minutes:15}") int windowMinutes) {
        this.redis = redis;
        this.maxFailures = maxFailures;
        this.window = Duration.ofMinutes(windowMinutes);
    }

    /** Lança 429 se a conta já estourou o limite de falhas na janela. */
    public void assertAllowed(UUID tenantId, String email) {
        try {
            String value = redis.opsForValue().get(key(tenantId, email));
            if (value != null && Integer.parseInt(value) >= maxFailures) {
                Long ttl = redis.getExpire(key(tenantId, email));
                long retry = ttl != null && ttl > 0 ? ttl : window.toSeconds();
                log.warn("Login bloqueado por excesso de tentativas (tenant={})", tenantId);
                throw new TooManyRequestsException("Muitas tentativas de login. Tente novamente mais tarde.", retry);
            }
        } catch (TooManyRequestsException e) {
            throw e;
        } catch (Exception e) {
            log.error("Limitador de login indisponível (seguindo sem bloqueio): {}", e.toString());
        }
    }

    public void recordFailure(UUID tenantId, String email) {
        try {
            String k = key(tenantId, email);
            Long count = redis.opsForValue().increment(k);
            if (count != null && count == 1L) {
                redis.expire(k, window);
            }
        } catch (Exception e) {
            log.error("Não foi possível registrar falha de login: {}", e.toString());
        }
    }

    public void reset(UUID tenantId, String email) {
        try {
            redis.delete(key(tenantId, email));
        } catch (Exception e) {
            log.error("Não foi possível limpar o contador de login: {}", e.toString());
        }
    }

    private String key(UUID tenantId, String email) {
        return PREFIX + tenantId + ":" + (email == null ? "" : email.trim().toLowerCase());
    }
}
