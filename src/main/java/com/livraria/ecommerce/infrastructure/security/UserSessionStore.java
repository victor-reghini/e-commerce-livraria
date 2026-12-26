package com.livraria.ecommerce.infrastructure.security;

import com.livraria.ecommerce.domain.model.user.UserRole;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Situação ATUAL do usuário, lida do banco a cada requisição: bloqueio, papel, filiais e saída valem na hora, sem
 * esperar o token vencer. É uma consulta por chave primária; não há cache de propósito, porque atrasaria o bloqueio.
 */
@Component
public class UserSessionStore {

    /** Dados gravados no token. {@code sessionId} é nulo em tokens emitidos antes da versão com sessões. */
    public record TokenSession(UUID userId, UUID tenantId, UUID sessionId, int version) {}

    public record SessionUser(String name, String email, UserRole role, Set<UUID> companyIds) {}

    private final JdbcTemplate jdbc;

    public UserSessionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Vazio se a conta foi bloqueada ou expirou, ou se a sessão foi encerrada. */
    public Optional<SessionUser> findActive(TokenSession session) {
        return inTenant(session.tenantId(), () -> jdbc.query("""
                SELECT u.name, u.email, u.role,
                       ARRAY(SELECT uc.company_id FROM user_companies uc WHERE uc.user_id = u.id) AS company_ids
                FROM users u
                WHERE u.id = ? AND u.tenant_id = ? AND u.active AND u.session_version = ?
                  AND (u.expires_at IS NULL OR u.expires_at > now())
                  AND NOT EXISTS (SELECT 1 FROM revoked_sessions r WHERE r.session_id = ?::uuid)
                """,
                (rs, i) -> new SessionUser(rs.getString("name"), rs.getString("email"),
                        UserRole.valueOf(rs.getString("role")),
                        Set.of((UUID[]) rs.getArray("company_ids").getArray())),
                session.userId(), session.tenantId(), session.version(), session.sessionId()).stream().findFirst());
    }

    public int currentVersion(UUID tenantId, UUID userId) {
        return inTenant(tenantId, () -> jdbc.queryForObject(
                "SELECT session_version FROM users WHERE id = ?", Integer.class, userId));
    }

    /**
     * Encerra só esta sessão; os outros aparelhos do usuário continuam conectados. Token antigo, sem identificação de
     * sessão, encerra todas.
     */
    public void revoke(TokenSession session, long ttlSeconds) {
        inTenant(session.tenantId(), () -> {
            if (session.sessionId() == null) {
                return jdbc.update("UPDATE users SET session_version = session_version + 1 WHERE id = ?", session.userId());
            }
            jdbc.update("DELETE FROM revoked_sessions WHERE expires_at < now()");
            return jdbc.update("INSERT INTO revoked_sessions (session_id, user_id, tenant_id, expires_at) "
                            + "SELECT ?, id, tenant_id, now() + make_interval(secs => ?) FROM users WHERE id = ? "
                            + "ON CONFLICT DO NOTHING",
                    session.sessionId(), ttlSeconds, session.userId());
        });
    }

    /** A loja da requisição pode ser outra (SUPER_ADMIN); o RLS só mostra o usuário na loja do próprio login. */
    private static <T> T inTenant(UUID tenantId, Supplier<T> query) {
        UUID requested = TenantContext.getTenantId().orElse(null);
        TenantContext.setTenantId(tenantId);
        try {
            return query.get();
        } finally {
            TenantContext.setTenantId(requested);
        }
    }
}
