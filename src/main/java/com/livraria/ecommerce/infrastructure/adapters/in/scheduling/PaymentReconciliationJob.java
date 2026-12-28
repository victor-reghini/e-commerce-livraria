package com.livraria.ecommerce.infrastructure.adapters.in.scheduling;

import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.in.EcommerceUseCase;
import com.livraria.ecommerce.domain.port.out.TenantRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Resolve os pagamentos em que o Pagar.me não respondeu a tempo, ou em que a API caiu entre gravar o pedido e gravar a
 * resposta: consulta a cobrança pelo código do pedido e nunca cobra o cartão de novo.
 *
 * <p>Roda loja por loja com o {@link TenantContext} dela, então o isolamento por loja (RLS) continua valendo. Pode rodar
 * em várias réplicas: o resultado é gravado com o pedido travado.
 */
@Component
public class PaymentReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationJob.class);

    /** O minuto de espera deixa terminar a compra que ainda está em andamento. */
    private static final String UNCONFIRMED_SQL = """
            SELECT DISTINCT p.order_id FROM order_payments p JOIN orders o ON o.id = p.order_id
            WHERE p.tenant_id = ? AND p.gateway = 'PAGARME' AND p.status = 'PENDENTE' AND p.gateway_transaction_id IS NULL
              AND o.status IN ('AGUARDANDO_PAGAMENTO', 'FATURADO_A_PRAZO') AND p.created_at < now() - interval '1 minute'
            LIMIT 50
            """;

    private final TenantRepositoryPort tenantRepository;
    private final EcommerceUseCase ecommerceUseCase;
    private final JdbcTemplate jdbc;

    public PaymentReconciliationJob(TenantRepositoryPort tenantRepository, EcommerceUseCase ecommerceUseCase, JdbcTemplate jdbc) {
        this.tenantRepository = tenantRepository;
        this.ecommerceUseCase = ecommerceUseCase;
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelayString = "${app.payments.reconciliation-interval-ms:60000}", initialDelay = 30000)
    public void reconcile() {
        try {
            for (Tenant tenant : tenantRepository.findAll()) {
                TenantContext.setTenantId(tenant.getId());
                List<UUID> orders = jdbc.queryForList(UNCONFIRMED_SQL, UUID.class, tenant.getId());
                for (UUID orderId : orders) {
                    reconcile(tenant.getId(), orderId);
                }
            }
        } catch (Exception e) {
            log.error("Falha na conferência dos pagamentos sem resposta; nova tentativa em instantes", e);
        } finally {
            TenantContext.clear();
        }
    }

    private void reconcile(UUID tenantId, UUID orderId) {
        try {
            ecommerceUseCase.reconcilePayment(tenantId, orderId);
        } catch (Exception e) {
            log.warn("Pagamento do pedido {} ainda sem confirmação: {}", orderId, e.getMessage());
        }
    }
}
