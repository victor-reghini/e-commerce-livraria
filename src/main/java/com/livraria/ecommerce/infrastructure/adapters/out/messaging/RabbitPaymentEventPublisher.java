package com.livraria.ecommerce.infrastructure.adapters.out.messaging;

import com.livraria.ecommerce.domain.port.out.PaymentEventPublisherPort;
import com.livraria.ecommerce.infrastructure.config.RabbitMQConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

@Component
public class RabbitPaymentEventPublisher implements PaymentEventPublisherPort {

    private static final Logger log = LoggerFactory.getLogger(RabbitPaymentEventPublisher.class);

    private final RabbitTemplate rabbitTemplate;

    public RabbitPaymentEventPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    @Override
    public void publishPaymentApproved(UUID tenantId, UUID orderId) {
        PaymentApprovedMessage message = new PaymentApprovedMessage(tenantId, orderId);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            send(message);
            return;
        }
        // Depois do commit: o consumidor precisa enxergar o pedido já pago, e um rollback não pode gerar nota.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                send(message);
            }
        });
    }

    private void send(PaymentApprovedMessage message) {
        try {
            rabbitTemplate.convertAndSend(RabbitMQConfig.DIRECT_EXCHANGE, RabbitMQConfig.NFE_ROUTING_KEY, message);
        } catch (AmqpException e) {
            // O pagamento já foi confirmado; a nota pode ser emitida manualmente no Admin.
            log.error("RabbitMQ indisponível: NF-e do pedido {} (loja {}) não foi enfileirada e precisa ser emitida manualmente: {}",
                    message.orderId(), message.tenantId(), e.getMessage());
        }
    }
}
