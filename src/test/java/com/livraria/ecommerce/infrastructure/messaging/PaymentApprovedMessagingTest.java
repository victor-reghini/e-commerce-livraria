package com.livraria.ecommerce.infrastructure.messaging;

import com.livraria.ecommerce.domain.port.in.FiscalUseCase;
import com.livraria.ecommerce.infrastructure.adapters.in.messaging.NfeEmissionListener;
import com.livraria.ecommerce.infrastructure.adapters.out.messaging.NfeOutboxRelay;
import com.livraria.ecommerce.infrastructure.adapters.out.messaging.OutboxPaymentEventPublisher;
import com.livraria.ecommerce.infrastructure.adapters.out.messaging.PaymentApprovedMessage;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.config.RabbitMQConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentApprovedMessagingTest {

    private final UUID tenantId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final UUID messageId = UUID.randomUUID();
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final NfeOutboxRelay relay = new NfeOutboxRelay(jdbc,
            new TransactionTemplate(mock(PlatformTransactionManager.class)), rabbitTemplate, new SimpleMeterRegistry(), 7);

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Pedido pago só grava o aviso no banco, na transação de quem chamou")
    void approvalIsRecordedInOutbox() {
        new OutboxPaymentEventPublisher(jdbc).publishPaymentApproved(tenantId, orderId);
        verify(jdbc).update(startsWith("INSERT INTO nfe_outbox"), any(UUID.class), eq(tenantId), eq(orderId));
    }

    @Test
    @DisplayName("Aviso confirmado pelo broker é marcado como publicado, na exchange e chave que a fila de NF-e escuta")
    void confirmedMessageIsMarkedAsPublished() throws Exception {
        givenOnePendingMessage();
        whenSent(c -> c.getFuture().complete(new CorrelationData.Confirm(true, null)));

        relay.publishPending();

        verify(rabbitTemplate).convertAndSend(eq("ecommerce.direct"), eq("nfe.emission"),
                eq((Object) new PaymentApprovedMessage(tenantId, orderId)), any(CorrelationData.class));
        verify(jdbc).update(contains("published_at = now()"), eq(messageId));
    }

    @Test
    @DisplayName("Aviso recusado, sem fila de destino ou com RabbitMQ fora continua pendente")
    void unconfirmedMessageStaysPending() throws Exception {
        givenOnePendingMessage();
        whenSent(c -> c.getFuture().complete(new CorrelationData.Confirm(false, "disco cheio")));
        relay.publishPending();
        verify(jdbc).update(contains("last_error = ?"), eq("recusado pelo RabbitMQ: disco cheio"), eq(messageId));

        whenSent(c -> {
            c.setReturned(new ReturnedMessage(new Message(new byte[0]), 312, "NO_ROUTE", "x", "y"));
            c.getFuture().complete(new CorrelationData.Confirm(true, null));
        });
        relay.publishPending();
        verify(jdbc).update(contains("last_error = ?"), eq("nenhuma fila recebeu: NO_ROUTE"), eq(messageId));

        whenSent(c -> { throw new AmqpConnectException(new java.net.ConnectException("fora")); });
        relay.publishPending();
        verify(jdbc).update(contains("last_error = ?"), contains("fora"), eq(messageId));

        verify(jdbc, never()).update(contains("published_at = now()"), any(UUID.class));
    }

    private void whenSent(Consumer<CorrelationData> reaction) {
        doAnswer(i -> { reaction.accept(i.getArgument(3)); return null; })
                .when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class), any(CorrelationData.class));
    }

    @SuppressWarnings("unchecked")
    private void givenOnePendingMessage() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("id", UUID.class)).thenReturn(messageId);
        when(row.getObject("tenant_id", UUID.class)).thenReturn(tenantId);
        when(row.getObject("order_id", UUID.class)).thenReturn(orderId);
        when(jdbc.query(contains("SKIP LOCKED"), any(RowMapper.class), any()))
                .thenAnswer(i -> List.of(((RowMapper<?>) i.getArgument(1)).mapRow(row, 0)));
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
