package com.livraria.ecommerce.infrastructure.adapters.in.messaging;

import com.livraria.ecommerce.domain.port.in.FiscalUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.messaging.PaymentApprovedMessage;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.config.RabbitMQConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Emite a NF-e dos pedidos pagos. Exceção aqui significa nova tentativa (3 no total, ver application.yml) e,
 * esgotadas as tentativas, a mensagem vai para {@link RabbitMQConfig#NFE_DEAD_LETTER_QUEUE}.
 */
@Component
public class NfeEmissionListener {

    private static final Logger log = LoggerFactory.getLogger(NfeEmissionListener.class);

    private final FiscalUseCase fiscalUseCase;

    public NfeEmissionListener(FiscalUseCase fiscalUseCase) {
        this.fiscalUseCase = fiscalUseCase;
    }

    @RabbitListener(queues = RabbitMQConfig.NFE_QUEUE)
    public void onPaymentApproved(PaymentApprovedMessage message) {
        TenantContext.setTenantId(message.tenantId());
        try {
            fiscalUseCase.emitNfeForPaidOrder(message.orderId());
        } catch (RuntimeException e) {
            log.error("Falha ao emitir NF-e do pedido {} (loja {}): {}", message.orderId(), message.tenantId(), e.getMessage());
            throw e;
        } finally {
            TenantContext.clear();
        }
    }
}
