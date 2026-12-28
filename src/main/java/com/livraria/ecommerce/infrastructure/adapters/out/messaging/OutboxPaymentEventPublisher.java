package com.livraria.ecommerce.infrastructure.adapters.out.messaging;

import com.livraria.ecommerce.domain.port.out.PaymentEventPublisherPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Grava o aviso de pedido pago na tabela {@code nfe_outbox}, na transação de quem chama: o aviso existe se, e somente
 * se, o pagamento foi confirmado. Quem leva ao RabbitMQ é o {@link NfeOutboxRelay}.
 */
@Component
public class OutboxPaymentEventPublisher implements PaymentEventPublisherPort {

    private final JdbcTemplate jdbc;

    public OutboxPaymentEventPublisher(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void publishPaymentApproved(UUID tenantId, UUID orderId) {
        jdbc.update("INSERT INTO nfe_outbox (id, tenant_id, order_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), tenantId, orderId);
    }
}
