package com.livraria.ecommerce.infrastructure.adapters.out.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Chamadas HTTP à API v5 do Pagar.me. Nunca lança por falha de rede: quem cobra precisa saber se a requisição pode ter
 * chegado lá. Nada do que é enviado vai para o log (dados pessoais e token do cartão).
 */
@Component
public class PagarmeClient {

    private static final Logger log = LoggerFactory.getLogger(PagarmeClient.class);

    /** Resposta do Pagar.me, ou a falta dela ({@link #NOT_SENT} e {@link #NO_ANSWER}). */
    public record Reply(int status, JsonNode body) {

        /** Não houve conexão: o pedido com certeza não chegou. */
        static final int NOT_SENT = -1;
        /** Foi enviado e não veio resposta: pode ter sido processado. */
        static final int NO_ANSWER = 0;

        boolean ok() {
            return status >= 200 && status < 300;
        }

        /** Vale a pena repetir (com a mesma chave de idempotência). */
        boolean retryable() {
            return status <= 0 || status == 409 || status == 429 || status >= 500;
        }

        /** Pode ainda estar em processamento do lado de lá, mesmo que uma consulta agora não encontre nada. */
        boolean mayStillBeProcessing() {
            return status == NO_ANSWER || status == 409 || status == 502 || status == 504;
        }

        /** Mensagens de erro do Pagar.me: "campo: motivo", inclusive as que vêm dentro da transação. */
        List<String> errors() {
            List<String> errors = new ArrayList<>();
            body.path("errors").properties().forEach(field ->
                    field.getValue().forEach(reason -> errors.add(field.getKey() + ": " + reason.asString(""))));
            if (errors.isEmpty() && !body.path("message").asString("").isBlank()) {
                errors.add(body.path("message").asString(""));
            }
            return errors;
        }
    }

    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final Duration timeout;
    private final HttpClient http;

    public PagarmeClient(ObjectMapper objectMapper,
                         @Value("${app.payments.pagarme.base-url:https://api.pagar.me/core/v5}") String baseUrl,
                         @Value("${app.payments.pagarme.timeout:15s}") Duration timeout) {
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    Reply get(String secretKey, String path) {
        return send(secretKey, "GET", path, null, null);
    }

    Reply post(String secretKey, String path, Object body, String idempotencyKey) {
        return send(secretKey, "POST", path, body, idempotencyKey);
    }

    Reply delete(String secretKey, String path, String idempotencyKey) {
        return send(secretKey, "DELETE", path, null, idempotencyKey);
    }

    private Reply send(String secretKey, String method, String path, Object body, String idempotencyKey) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Authorization", "Basic " + Base64.getEncoder()
                        .encodeToString((secretKey + ":").getBytes(StandardCharsets.UTF_8)))
                .header("Accept", "application/json");
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }

        String endpoint = method + " " + path.replaceAll("\\?.*", "");
        Reply reply = execute(request.build(), endpoint);
        if (reply.status() > 0 && !reply.ok()) {
            log.warn("Pagar.me respondeu {} em {}: {}", reply.status(), endpoint, reply.errors());
        }
        return reply;
    }

    private Reply execute(HttpRequest request, String endpoint) {
        CompletableFuture<HttpResponse<String>> call = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            // O prazo vale para a resposta inteira, não só para o começo dela
            HttpResponse<String> response = call.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return new Reply(response.statusCode(), parse(response.body()));
        } catch (TimeoutException e) {
            call.cancel(true);
            log.warn("Pagar.me não respondeu em {}s: {}", timeout.toSeconds(), endpoint);
            return noReply(Reply.NO_ANSWER);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            call.cancel(true);
            return noReply(Reply.NO_ANSWER);
        } catch (ExecutionException e) {
            boolean notSent = e.getCause() instanceof ConnectException
                    || e.getCause() instanceof HttpConnectTimeoutException;
            log.warn("Falha de rede ao chamar o Pagar.me ({}): {}", endpoint, String.valueOf(e.getCause()));
            return noReply(notSent ? Reply.NOT_SENT : Reply.NO_ANSWER);
        }
    }

    private Reply noReply(int status) {
        return new Reply(status, objectMapper.createObjectNode());
    }

    private JsonNode parse(String body) {
        try {
            JsonNode json = body == null || body.isBlank() ? null : objectMapper.readTree(body);
            return json != null ? json : objectMapper.createObjectNode();
        } catch (JacksonException e) {
            return objectMapper.createObjectNode(); // página de erro em HTML de um proxy, por exemplo
        }
    }
}
