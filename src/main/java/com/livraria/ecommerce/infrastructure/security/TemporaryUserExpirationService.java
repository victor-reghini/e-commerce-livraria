package com.livraria.ecommerce.infrastructure.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

/**
 * Ciclo de vida da conta administrativa inicial ("bootstrap") usada para a configuração do ambiente.
 *
 * <ul>
 *   <li>Com {@code app.security.bootstrap-admin.expiry-days} &gt; 0 (produção), a conta do seed ganha uma data
 *       de expiração = agora + N dias (uma única vez; reinícios não renovam o prazo).</li>
 *   <li>Depois dessa data o login é recusado (ver {@code AuthService}) e uma rotina diária remove a conta.
 *       A conta é inutilizada e anonimizada (o histórico de auditoria é preservado).</li>
 *   <li>Com 0 (padrão, desenvolvimento) nada é alterado.</li>
 * </ul>
 * A rotina roda com o bypass de RLS ({@code app.bypass_rls}) porque age sobre todos os tenants.
 */
@Component
public class TemporaryUserExpirationService {

    private static final Logger log = LoggerFactory.getLogger(TemporaryUserExpirationService.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final int expiryDays;
    private final UUID bootstrapAdminId;

    public TemporaryUserExpirationService(JdbcTemplate jdbc,
                                          TransactionTemplate tx,
                                          @Value("${app.security.bootstrap-admin.expiry-days:0}") int expiryDays,
                                          @Value("${app.security.bootstrap-admin.id:00000000-0000-0000-0000-000000000100}") UUID bootstrapAdminId) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.expiryDays = expiryDays;
        this.bootstrapAdminId = bootstrapAdminId;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void scheduleBootstrapAdminExpiration() {
        if (expiryDays <= 0) {
            return;
        }
        try {
            tx.executeWithoutResult(status -> {
                bypassRls();
                jdbc.update("UPDATE users SET expires_at = now() + make_interval(days => ?) "
                        + "WHERE id = ? AND expires_at IS NULL", expiryDays, bootstrapAdminId);
                List<String> expiry = jdbc.queryForList(
                        "SELECT to_char(expires_at AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI') FROM users WHERE id = ? AND expires_at IS NOT NULL",
                        String.class, bootstrapAdminId);
                expiry.forEach(date -> log.warn(
                        "Conta administrativa inicial é TEMPORÁRIA: expira em {} UTC (prazo de {} dias). "
                                + "Crie os administradores definitivos antes disso.", date, expiryDays));
            });
        } catch (Exception e) {
            log.error("Não foi possível agendar a expiração da conta administrativa inicial", e);
        }
    }

    /** Todo dia às 03:30 (horário do servidor). Idempotente: várias réplicas podem executar sem conflito. */
    @Scheduled(cron = "${app.security.bootstrap-admin.cleanup-cron:0 30 3 * * *}")
    public void removeExpiredUsers() {
        try {
            // Cada conta em sua própria transação: se o DELETE falhar (FK), só ela é revertida.
            List<UUID> expired = tx.execute(status -> {
                bypassRls();
                return jdbc.query("SELECT id FROM users WHERE expires_at IS NOT NULL AND expires_at < now() "
                        + "AND password_hash <> '!expired'",
                        (rs, i) -> rs.getObject("id", UUID.class));
            });
            if (expired != null) {
                for (UUID id : expired) {
                    try {
                        removeOrDisable(id);
                    } catch (Exception e) {
                        log.error("Falha ao remover/desativar a conta temporária expirada (userId={})", id, e);
                    }
                }
            }
        } catch (Exception e) {
            log.error("Falha na rotina de remoção de contas temporárias expiradas", e);
        }
    }

    /**
     * "Remove" a conta: o usuário não pode ser apagado fisicamente porque a trilha de auditoria é imutável (regra
     * no banco que impede o ON DELETE SET NULL de audit_logs) e há turnos de caixa/pedidos ligados a ele. Então a
     * conta é INUTILIZADA: desativada, senha inválida, sem filiais, e nome/e-mail anonimizados (o e-mail original
     * fica livre para ser usado por um administrador definitivo).
     */
    private void removeOrDisable(UUID id) {
        tx.executeWithoutResult(inner -> {
            bypassRls();
            jdbc.update("UPDATE users SET active = false, password_hash = '!expired', "
                    + "name = 'Conta temporária expirada', email = 'expired-' || id || '@invalid.local' WHERE id = ?", id);
            jdbc.update("DELETE FROM user_companies WHERE user_id = ?", id);
        });
        log.warn("Conta temporária expirada REMOVIDA do acesso (inutilizada e anonimizada) (userId={})", id);
    }

    private void bypassRls() {
        jdbc.queryForObject("SELECT set_config('app.bypass_rls', 'true', true)", String.class);
    }
}
