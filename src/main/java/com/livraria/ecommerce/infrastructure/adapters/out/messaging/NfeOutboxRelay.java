package com.livraria.ecommerce.infrastructure.adapters.out.messaging;

import com.livraria.ecommerce.infrastructure.config.RabbitMQConfig;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Leva os avisos da tabela {@code nfe_outbox} ao RabbitMQ, repetindo até o broker confirmar o recebimento.
 *
 * <p>Várias réplicas podem rodar juntas: cada uma reserva as suas linhas ({@code FOR UPDATE SKIP LOCKED}) já marcando a
 * próxima tentativa, e só depois publica, sem segurar conexão com o banco. Se a réplica cair no meio, a linha volta a
 * ser tentada quando a espera vencer. O mesmo aviso pode, portanto, chegar duas vezes; o consumidor aceita isso porque
 * trava o pedido e não emite se já houver nota ({@code FiscalService.emitNfeForPaidOrder}).
 *
 * <p>Roda com o bypass de RLS ({@code app.bypass_rls}) porque age sobre todas as lojas.
 */
@Component
public class NfeOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(NfeOutboxRelay.class);
    private static final int BATCH_SIZE = 50;
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    /** Espera antes da próxima tentativa: 15s, 30s, 1min, 2min e daí em diante 5min. */
    private static final String CLAIM_SQL = """
            UPDATE nfe_outbox
            SET attempts = attempts + 1,
                next_attempt_at = now() + make_interval(secs => LEAST(15 * power(2, LEAST(attempts, 10)), 300))
            WHERE id IN (SELECT id FROM nfe_outbox
                         WHERE published_at IS NULL AND next_attempt_at <= now()
                         ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED)
            RETURNING id, tenant_id, order_id
            """;

    private record Pending(UUID id, PaymentApprovedMessage message) {}

    private record InFlight(Pending pending, CorrelationData correlation) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final RabbitTemplate rabbitTemplate;
    private final int retentionDays;
    private final AtomicLong pendingCount = new AtomicLong();
    private final AtomicLong oldestAgeSeconds = new AtomicLong();

    public NfeOutboxRelay(JdbcTemplate jdbc, TransactionTemplate tx, RabbitTemplate rabbitTemplate,
                          MeterRegistry meterRegistry,
                          @Value("${app.nfe-outbox.retention-days:7}") int retentionDays) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.rabbitTemplate = rabbitTemplate;
        this.retentionDays = retentionDays;
        // Todas as réplicas informam o mesmo número (é o da tabela): em alertas use max(), não sum()
        Gauge.builder("nfe.outbox.pending", pendingCount, AtomicLong::get)
                .description("Avisos de NF-e ainda não entregues ao RabbitMQ")
                .register(meterRegistry);
        Gauge.builder("nfe.outbox.oldest.age", oldestAgeSeconds, AtomicLong::get)
                .description("Idade do aviso de NF-e pendente mais antigo")
                .baseUnit("seconds")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${app.nfe-outbox.interval-ms:2000}")
    public void publishPending() {
        try {
            List<Pending> batch = tx.execute(status -> {
                bypassRls();
                return jdbc.query(CLAIM_SQL, (rs, i) -> new Pending(rs.getObject("id", UUID.class),
                        new PaymentApprovedMessage(rs.getObject("tenant_id", UUID.class), rs.getObject("order_id", UUID.class))),
                        BATCH_SIZE);
            });
            if (batch != null && !batch.isEmpty()) {
                publish(batch);
            }
        } catch (Exception e) {
            log.error("Falha na publicação dos avisos de NF-e pendentes; nova tentativa em instantes", e);
        }
    }

    private void publish(List<Pending> batch) {
        List<UUID> published = new ArrayList<>();
        List<InFlight> inFlight = new ArrayList<>();
        String error = null;
        for (Pending pending : batch) {
            CorrelationData correlation = new CorrelationData(pending.id().toString());
            try {
                rabbitTemplate.convertAndSend(RabbitMQConfig.DIRECT_EXCHANGE, RabbitMQConfig.NFE_ROUTING_KEY,
                        pending.message(), correlation);
                inFlight.add(new InFlight(pending, correlation));
            } catch (AmqpException e) {
                error = describe(e);
                break; // broker fora: insistir no resto do lote só somaria tempo de espera
            }
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(CONFIRM_TIMEOUT_SECONDS);
        for (InFlight sent : inFlight) {
            String refusal = awaitConfirm(sent.correlation(), deadline - System.nanoTime());
            if (refusal == null) {
                published.add(sent.pending().id());
            } else {
                error = refusal;
            }
        }
        List<UUID> failed = batch.stream().map(Pending::id).filter(id -> !published.contains(id)).toList();
        String lastError = error;
        tx.executeWithoutResult(status -> {
            bypassRls();
            published.forEach(id -> jdbc.update("UPDATE nfe_outbox SET published_at = now(), last_error = NULL WHERE id = ?", id));
            failed.forEach(id -> jdbc.update("UPDATE nfe_outbox SET last_error = ? WHERE id = ?", lastError, id));
        });
        if (!failed.isEmpty()) {
            log.warn("{} aviso(s) de NF-e não entregue(s) ao RabbitMQ; serão reenviados automaticamente: {}", failed.size(), lastError);
        }
    }

    /** Devolve null quando o broker confirmou e a mensagem caiu em alguma fila; senão, o motivo. */
    private String awaitConfirm(CorrelationData correlation, long remainingNanos) {
        try {
            CorrelationData.Confirm confirm = correlation.getFuture().get(Math.max(remainingNanos, 1), TimeUnit.NANOSECONDS);
            if (!confirm.ack()) {
                return "recusado pelo RabbitMQ: " + confirm.reason();
            }
            return correlation.getReturned() == null ? null
                    : "nenhuma fila recebeu: " + correlation.getReturned().getReplyText();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "interrompido antes da confirmação";
        } catch (Exception e) {
            return "sem confirmação do RabbitMQ em " + CONFIRM_TIMEOUT_SECONDS + "s";
        }
    }

    private static String describe(Exception e) {
        String text = String.valueOf(e.getMessage());
        return text.length() > 500 ? text.substring(0, 500) : text;
    }

    @Scheduled(fixedDelayString = "${app.nfe-outbox.metrics-interval-ms:15000}")
    public void refreshMetrics() {
        try {
            tx.executeWithoutResult(status -> {
                bypassRls();
                jdbc.query("SELECT count(*) AS pending, COALESCE(EXTRACT(EPOCH FROM now() - min(created_at)), 0)::bigint AS age "
                        + "FROM nfe_outbox WHERE published_at IS NULL", rs -> {
                    pendingCount.set(rs.getLong("pending"));
                    oldestAgeSeconds.set(rs.getLong("age"));
                });
            });
        } catch (Exception e) {
            log.warn("Não foi possível atualizar as métricas dos avisos de NF-e: {}", e.getMessage());
        }
    }

    /** Todo dia às 04:10 (horário do servidor). Só apaga o que já foi entregue. */
    @Scheduled(cron = "${app.nfe-outbox.cleanup-cron:0 10 4 * * *}")
    public void removePublished() {
        try {
            Integer removed = tx.execute(status -> {
                bypassRls();
                return jdbc.update("DELETE FROM nfe_outbox WHERE published_at < now() - make_interval(days => ?)", retentionDays);
            });
            log.info("Limpeza dos avisos de NF-e já entregues: {} removido(s)", removed);
        } catch (Exception e) {
            log.error("Falha na limpeza dos avisos de NF-e já entregues", e);
        }
    }

    private void bypassRls() {
        jdbc.queryForObject("SELECT set_config('app.bypass_rls', 'true', true)", String.class);
    }
}
