package com.livraria.ecommerce.infrastructure.adapters.out.payment;

import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.ecommerce.ChargeCancellation;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderItem;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentMode;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentTransactionResult;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.out.TenantRepositoryPort;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Conversa com um servidor HTTP local que responde o que a documentação da v5 descreve. */
class PagarmeGatewayAdapterTest {

    /** Resposta que nunca chega dentro do prazo. */
    private static final Response TIMEOUT = new Response(0, "");

    private record Response(int status, String body) {}

    private record Received(String route, String authorization, String idempotencyKey, JsonNode body) {}

    private final ObjectMapper json = new ObjectMapper();
    private final UUID tenantId = UUID.randomUUID();
    private final Map<String, Object> pagarme = new HashMap<>(Map.of("apiKey", "sk_test_abc"));
    private final Map<String, Deque<Response>> responses = new HashMap<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            byte[] body = exchange.getRequestBody().readAllBytes();
            received.add(new Received(route, exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key"), body.length > 0 ? json.readTree(body) : null));
            Deque<Response> queue = responses.getOrDefault(route, new ArrayDeque<>());
            Response response = queue.size() > 1 ? queue.poll() : queue.peek();
            if (response == null) {
                response = new Response(404, "{\"message\":\"rota não preparada no teste: " + route + "\"}");
            }
            if (response == TIMEOUT) {
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
                return;
            }
            byte[] out = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(response.status(), out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private PagarmeGatewayAdapter adapter(boolean simulated) {
        Tenant tenant = mock(Tenant.class);
        when(tenant.getSettings()).thenReturn(Map.of("pagarme", pagarme));
        TenantRepositoryPort tenants = mock(TenantRepositoryPort.class);
        when(tenants.findById(any())).thenReturn(Optional.of(tenant));
        return new PagarmeGatewayAdapter(tenants, new PagarmeClient(json,
                "http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofMillis(500)), simulated, 1);
    }

    private void given(String route, Response... queue) {
        responses.put(route, new ArrayDeque<>(List.of(queue)));
    }

    private static Response ok(String body) {
        return new Response(200, body);
    }

    private Order order(BigDecimal discount) {
        return Order.create(tenantId, "PED-20261228-1234", null, "Maria da Silva", "maria@email.com", "123.456.789-09",
                "(44) 99999-8888", UUID.randomUUID(), discount, new BigDecimal("15.90"), ShippingCarrier.CORREIOS, ShippingService.PAC,
                new ShippingAddress("Rua das Flores", "10", "Apto 2", "Centro", "Maringá", "PR", "87013-000"),
                List.of(new OrderItem(null, UUID.randomUUID(), "SKU-1", "Livro", 2, new BigDecimal("30.05"), null, null, null, null)), null);
    }

    private OrderPayment payment(Order order, EcommercePaymentMethod method) {
        return new OrderPayment(UUID.randomUUID(), method, null, null, PaymentStatus.PENDENTE, order.getTotalAmount(), 3,
                null, null, null, null, null, null, null, null, null, null);
    }

    private static String charge(String orderStatus, String chargeStatus, String transaction) {
        return "{\"id\":\"or_1\",\"amount\":7600,\"status\":\"" + orderStatus + "\",\"charges\":[{\"id\":\"ch_1\",\"status\":\""
                + chargeStatus + "\",\"last_transaction\":" + transaction + "}]}";
    }

    private void givenCardAccepted() {
        given("POST /customers", ok("{\"id\":\"cus_1\"}"));
        given("POST /customers/cus_1/cards", ok("{\"id\":\"card_1\"}"));
    }

    private List<Received> calls(String route) {
        return received.stream().filter(r -> r.route().equals(route)).toList();
    }

    @Test
    @DisplayName("PIX: valores em centavos, dados do cliente e chave de idempotência; volta copia e cola, or_ e ch_")
    void pix() {
        pagarme.put("pixExpirationMinutes", 45);
        given("POST /orders", ok(charge("pending", "pending", "{\"qr_code\":\"000201pix\",\"qr_code_url\":\"https://x/qr.png\"}")));
        Order order = order(null);
        OrderPayment payment = payment(order, EcommercePaymentMethod.PIX);

        PaymentTransactionResult result = adapter(false).charge(order, payment, null);

        assertThat(result.status()).isEqualTo(PaymentStatus.PENDENTE);
        assertThat(result.gatewayTransactionId()).isEqualTo("or_1");
        assertThat(result.gatewayChargeId()).isEqualTo("ch_1");
        assertThat(result.pixCopiaCola()).isEqualTo("000201pix");
        Received sent = received.getFirst();
        assertThat(sent.authorization()).isEqualTo("Basic c2tfdGVzdF9hYmM6"); // "sk_test_abc:" (senha vazia)
        assertThat(sent.idempotencyKey()).isEqualTo(payment.getId().toString());
        JsonNode body = sent.body();
        assertThat(body.at("/items/0/amount").asInt()).isEqualTo(3005);
        assertThat(body.at("/items/0/quantity").asInt()).isEqualTo(2);
        assertThat(body.at("/shipping/amount").asInt()).isEqualTo(1590);
        assertThat(body.at("/code").asString()).isEqualTo("PED-20261228-1234-" + payment.getId().toString().substring(0, 8));
        assertThat(body.at("/customer/document").asString()).isEqualTo("12345678909");
        assertThat(body.at("/customer/type").asString()).isEqualTo("individual");
        assertThat(body.at("/customer/phones/mobile_phone/area_code").asString()).isEqualTo("44");
        assertThat(body.at("/customer/phones/mobile_phone/number").asString()).isEqualTo("999998888");
        assertThat(body.at("/customer/address/line_1").asString()).isEqualTo("10, Rua das Flores, Centro");
        assertThat(body.at("/payments/0/pix/expires_in").asInt()).isEqualTo(2700);
    }

    @Test
    @DisplayName("Com desconto, o que o Pagar.me soma continua igual ao total do pedido")
    void discountKeepsTotal() {
        given("POST /orders", ok(charge("pending", "pending", "{}")));
        Order order = order(new BigDecimal("10.00"));
        adapter(false).charge(order, payment(order, EcommercePaymentMethod.PIX), null);

        JsonNode body = received.getFirst().body();
        assertThat(body.path("items").size()).isEqualTo(1);
        assertThat(body.at("/items/0/amount").asInt()).isEqualTo(6600);
        assertThat(body.path("shipping").isMissingNode()).isTrue();
    }

    @Test
    @DisplayName("Boleto: linha digitável, PDF e vencimento")
    void boleto() {
        given("POST /orders", ok(charge("pending", "pending",
                "{\"line\":\"34191.79\",\"pdf\":\"https://x/b.pdf\",\"due_at\":\"2027-01-05T23:59:59Z\"}")));
        pagarme.put("boletoDueDays", 5);
        Order order = order(null);

        PaymentTransactionResult result = adapter(false).charge(order, payment(order, EcommercePaymentMethod.BOLETO), null);

        assertThat(result.boletoBarcode()).isEqualTo("34191.79");
        assertThat(result.boletoUrl()).isEqualTo("https://x/b.pdf");
        assertThat(result.boletoDueDate()).isEqualTo(LocalDate.of(2027, 1, 5));
        assertThat(received.getFirst().body().at("/payments/0/boleto/due_at").asString())
                .isEqualTo(LocalDate.now().plusDays(5) + "T23:59:59Z");
    }

    @Test
    @DisplayName("Cartão: o token vira cartão do cliente e o pedido usa só os ids; aprovado volta PAGO")
    void approvedCard() {
        givenCardAccepted();
        given("POST /orders", ok(charge("paid", "paid", "{\"card\":{\"brand\":\"Visa\",\"last_four_digits\":\"0010\"}}")));
        pagarme.put("statementDescriptor", "LIVRARIA EDUÉM LTDA");
        Order order = order(null);

        PaymentTransactionResult result = adapter(false).charge(order, payment(order, EcommercePaymentMethod.CREDIT_CARD), "token_abc");

        assertThat(result.status()).isEqualTo(PaymentStatus.PAGO);
        assertThat(result.cardBrand()).isEqualTo("Visa");
        assertThat(result.cardLastFour()).isEqualTo("0010");
        assertThat(calls("POST /customers/cus_1/cards").getFirst().body().path("token").asString()).isEqualTo("token_abc");
        JsonNode body = calls("POST /orders").getFirst().body();
        assertThat(body.path("customer_id").asString()).isEqualTo("cus_1");
        assertThat(body.at("/payments/0/credit_card/card_id").asString()).isEqualTo("card_1");
        assertThat(body.at("/payments/0/credit_card/installments").asInt()).isEqualTo(3);
        assertThat(body.at("/payments/0/credit_card/statement_descriptor").asString()).isEqualTo("LIVRARIA EDUE");
    }

    @Test
    @DisplayName("Cartão recusado pela operadora volta RECUSADO; valor diferente do pedido nunca vira PAGO")
    void refusedCardAndWrongAmount() {
        givenCardAccepted();
        given("POST /orders", ok(charge("failed", "failed", "{\"acquirer_message\":\"Saldo insuficiente\"}")),
                ok(charge("paid", "paid", "{}").replace("7600", "100")));
        Order order = order(null);
        PagarmeGatewayAdapter adapter = adapter(false);

        PaymentTransactionResult refused = adapter.charge(order, payment(order, EcommercePaymentMethod.CREDIT_CARD), "token_abc");
        assertThat(refused.status()).isEqualTo(PaymentStatus.RECUSADO);
        assertThat(refused.errorMessage()).contains("nada foi cobrado");

        PaymentTransactionResult wrong = adapter.charge(order, payment(order, EcommercePaymentMethod.CREDIT_CARD), "token_abc");
        assertThat(wrong.status()).isEqualTo(PaymentStatus.PENDENTE);
    }

    @Test
    @DisplayName("Dados inválidos (422) e chave recusada (401) não repetem a chamada e não expõem o motivo técnico")
    void definitiveErrors() {
        given("POST /orders", new Response(422, "{\"message\":\"The request is invalid.\",\"errors\":{\"order.customer.document\":[\"invalid\"]}}"),
                new Response(401, "{\"message\":\"Authorization has been denied for this request.\"}"));
        Order order = order(null);
        PagarmeGatewayAdapter adapter = adapter(false);

        PaymentTransactionResult invalid = adapter.charge(order, payment(order, EcommercePaymentMethod.PIX), null);
        assertThat(invalid.status()).isEqualTo(PaymentStatus.RECUSADO);
        assertThat(invalid.errorMessage()).contains("CPF/CNPJ");
        assertThat(calls("POST /orders")).hasSize(1);

        PaymentTransactionResult denied = adapter.charge(order, payment(order, EcommercePaymentMethod.PIX), null);
        assertThat(denied.errorMessage()).contains("indisponível").doesNotContain("Authorization");
        assertThat(calls("POST /orders")).hasSize(2);
    }

    @Test
    @DisplayName("Timeout depois de o Pagar.me criar o pedido: acha pelo código e não cobra de novo")
    void timeoutAfterCreation() {
        Order order = order(null);
        OrderPayment payment = payment(order, EcommercePaymentMethod.PIX);
        given("POST /orders", TIMEOUT);
        given("GET /orders", ok("{\"data\":[{\"id\":\"or_1\",\"code\":\"" + PagarmeGatewayAdapter.code(order, payment) + "\"}]}"));
        given("GET /orders/or_1", ok(charge("pending", "pending", "{\"qr_code\":\"000201pix\"}")));

        PaymentTransactionResult result = adapter(false).charge(order, payment, null);

        assertThat(result.gatewayTransactionId()).isEqualTo("or_1");
        assertThat(result.pixCopiaCola()).isEqualTo("000201pix");
        assertThat(calls("POST /orders")).hasSize(1);
    }

    @Test
    @DisplayName("Sem resposta nas duas tentativas: mesma chave de idempotência e resultado não confirmado")
    void timeoutTwice() {
        given("POST /orders", TIMEOUT);
        given("GET /orders", ok("{\"data\":[]}"));
        Order order = order(null);

        PaymentTransactionResult result = adapter(false).charge(order, payment(order, EcommercePaymentMethod.PIX), null);

        assertThat(result.isUnconfirmed()).isTrue();
        assertThat(calls("POST /orders")).hasSize(2).extracting(Received::idempotencyKey).doesNotContainNull().containsOnly(
                calls("POST /orders").getFirst().idempotencyKey());
    }

    @Test
    @DisplayName("Erro 500 passageiro é repetido; persistente e sem pedido criado vira recusa sem cobrança")
    void serverErrors() {
        given("GET /orders", ok("{\"data\":[]}"));
        given("POST /orders", new Response(500, "<html>"), ok(charge("pending", "pending", "{}")));
        Order order = order(null);
        PagarmeGatewayAdapter adapter = adapter(false);
        assertThat(adapter.charge(order, payment(order, EcommercePaymentMethod.PIX), null).gatewayTransactionId()).isEqualTo("or_1");

        given("POST /orders", new Response(500, "{}"));
        assertThat(adapter.charge(order, payment(order, EcommercePaymentMethod.PIX), null).status()).isEqualTo(PaymentStatus.RECUSADO);
    }

    @Test
    @DisplayName("Cancelar: pago é estornado, repetido não estorna de novo e recusa do Pagar.me aparece")
    void cancelCharge() {
        given("GET /charges/ch_1", ok("{\"status\":\"paid\",\"paid_amount\":7600}"));
        given("DELETE /charges/ch_1", ok("{\"status\":\"canceled\",\"paid_amount\":7600}"));
        PagarmeGatewayAdapter adapter = adapter(false);
        assertThat(adapter.cancelCharge(tenantId, "ch_1")).isEqualTo(ChargeCancellation.ESTORNADA);

        given("GET /charges/ch_1", ok("{\"status\":\"canceled\",\"paid_amount\":7600}"));
        assertThat(adapter.cancelCharge(tenantId, "ch_1")).isEqualTo(ChargeCancellation.ESTORNADA);
        assertThat(calls("DELETE /charges/ch_1")).hasSize(1);

        given("GET /charges/ch_1", ok("{\"status\":\"pending\"}"));
        given("DELETE /charges/ch_1", ok("{\"status\":\"canceled\"}"));
        assertThat(adapter.cancelCharge(tenantId, "ch_1")).isEqualTo(ChargeCancellation.CANCELADA);

        given("GET /charges/ch_1", ok("{\"status\":\"paid\"}"));
        given("DELETE /charges/ch_1", new Response(412, "{\"message\":\"Saldo insuficiente\"}"));
        assertThatThrownBy(() -> adapter.cancelCharge(tenantId, "ch_1"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Saldo insuficiente");
    }

    @Test
    @DisplayName("Sem chave: simula se for permitido; proibido, recusa. Com chave ou gateway desativado, nunca simula")
    void modes() {
        assertThat(adapter(true).mode(tenantId)).isEqualTo(PaymentMode.SANDBOX);
        pagarme.put("apiKey", "sk_real");
        assertThat(adapter(true).mode(tenantId)).isEqualTo(PaymentMode.PRODUCAO);
        pagarme.remove("apiKey");
        assertThat(adapter(true).mode(tenantId)).isEqualTo(PaymentMode.SIMULADO);
        assertThat(adapter(false).mode(tenantId)).isEqualTo(PaymentMode.INDISPONIVEL);

        Order order = order(null);
        OrderPayment card = payment(order, EcommercePaymentMethod.CREDIT_CARD);
        assertThat(adapter(true).charge(order, card, "tok_visa").gatewayTransactionId()).startsWith("sim_");
        assertThat(adapter(false).charge(order, card, "tok_visa").status()).isEqualTo(PaymentStatus.RECUSADO);
        assertThatThrownBy(() -> adapter(false).validate(order, card, "tok_visa")).isInstanceOf(BusinessException.class);
        pagarme.put("enabled", false);
        assertThat(adapter(true).mode(tenantId)).isEqualTo(PaymentMode.INDISPONIVEL);
        assertThat(received).isEmpty();
    }

    @Test
    @DisplayName("Validação antes de gravar o pedido: número de cartão, token falso, telefone e forma desativada")
    void validation() {
        Order order = order(null);
        OrderPayment card = payment(order, EcommercePaymentMethod.CREDIT_CARD);
        PagarmeGatewayAdapter adapter = adapter(false);
        adapter.validate(order, card, "token_abc");

        assertThatThrownBy(() -> adapter.validate(order, card, "4000 0000 0000 0010"))
                .isInstanceOf(BusinessException.class).hasMessageNotContaining("4000");
        assertThatThrownBy(() -> adapter.validate(order, card, "tok_visa_1234")).isInstanceOf(BusinessException.class);

        Order withoutPhone = Order.create(tenantId, "PED-1", null, "Maria", "m@email.com", "12345678909", null, null, null, null,
                null, null, order.getShippingAddress(), order.getItems(), null);
        assertThatThrownBy(() -> adapter.validate(withoutPhone, payment(withoutPhone, EcommercePaymentMethod.PIX), null))
                .hasMessageContaining("telefone");
        adapter.validate(withoutPhone, payment(withoutPhone, EcommercePaymentMethod.BOLETO), null);

        pagarme.put("creditCardEnabled", false);
        assertThatThrownBy(() -> adapter.validate(order, card, "token_abc")).hasMessageContaining("forma de pagamento");
        assertThat(received).isEmpty();
    }
}
