package com.livraria.ecommerce.infrastructure.messaging;

import com.livraria.ecommerce.domain.port.in.FiscalUseCase;
import com.livraria.ecommerce.infrastructure.adapters.in.messaging.NfeEmissionListener;
import com.livraria.ecommerce.infrastructure.adapters.out.messaging.PaymentApprovedMessage;
import com.livraria.ecommerce.infrastructure.adapters.out.messaging.RabbitPaymentEventPublisher;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.config.RabbitMQConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class PaymentApprovedMessagingTest {

    private final UUID tenantId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final RabbitPaymentEventPublisher publisher = new RabbitPaymentEventPublisher(rabbitTemplate);

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clear();
        TenantContext.clear();
    }

    @Test
    @DisplayName("Só publica depois do commit, na exchange e chave que a fila de NF-e escuta")
    void publishesOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        publisher.publishPaymentApproved(tenantId, orderId);
        verifyNoInteractions(rabbitTemplate);

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        verify(rabbitTemplate).convertAndSend("ecommerce.direct", "nfe.emission", new PaymentApprovedMessage(tenantId, orderId));
    }

    @Test
    @DisplayName("RabbitMQ fora do ar não derruba a confirmação do pagamento")
    void brokerFailureDoesNotPropagate() {
        doThrow(new AmqpConnectException(new java.net.ConnectException("fora")))
                .when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class));
        assertThatCode(() -> publisher.publishPaymentApproved(tenantId, orderId)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Consumidor trabalha na loja da mensagem, limpa o contexto e propaga a falha para nova tentativa")
    void listenerUsesTenantOfMessage() {
        FiscalUseCase fiscal = mock(FiscalUseCase.class);
        doAnswer(i -> {
            assertThat(TenantContext.getTenantId()).contains(tenantId);
            throw new IllegalStateException("SEFAZ");
        }).when(fiscal).emitNfeForPaidOrder(orderId);

        assertThatThrownBy(() -> new NfeEmissionListener(fiscal).onPaymentApproved(new PaymentApprovedMessage(tenantId, orderId)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.getTenantId()).isEmpty();
    }

    @Test
    @DisplayName("Mensagem esgotada tem para onde ir: a DLQ está ligada à chave configurada na fila de NF-e")
    void deadLetterQueueIsBound() {
        RabbitMQConfig config = new RabbitMQConfig();
        var binding = config.nfeDeadLetterBinding(config.nfeDeadLetterQueue(), config.deadLetterExchange());
        assertThat(config.nfeQueue().getArguments())
                .containsEntry("x-dead-letter-exchange", binding.getExchange())
                .containsEntry("x-dead-letter-routing-key", binding.getRoutingKey());
    }
}
