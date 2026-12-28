package com.livraria.ecommerce.infrastructure.adapters.out.payment;

import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.ecommerce.ChargeCancellation;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentMode;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentTransactionResult;
import com.livraria.ecommerce.domain.port.out.PagarmeGatewayPort;
import com.livraria.ecommerce.domain.port.out.TenantRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.payment.PagarmeClient.Reply;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Cobrança pela API v5 do Pagar.me (https://docs.pagar.me). Sem chave secreta na loja, usa o {@link PagarmeSimulator}
 * se {@code APP_PAYMENTS_SIMULATED} permitir; senão a loja não cobra.
 */
@Component
public class PagarmeGatewayAdapter implements PagarmeGatewayPort {

    private static final Logger log = LoggerFactory.getLogger(PagarmeGatewayAdapter.class);

    private static final String UNAVAILABLE =
            "O pagamento online está indisponível no momento e nada foi cobrado. Tente mais tarde ou fale com a loja.";
    private static final Set<String> CHARGE_PAID = Set.of("paid", "overpaid");
    private static final Set<String> CHARGE_ENDED = Set.of("failed", "canceled");

    private final TenantRepositoryPort tenantRepository;
    private final PagarmeClient client;
    private final boolean simulationAllowed;
    private final long retryPauseMillis;

    public PagarmeGatewayAdapter(TenantRepositoryPort tenantRepository, PagarmeClient client,
                                 @Value("${app.payments.simulated:true}") boolean simulationAllowed,
                                 @Value("${app.payments.pagarme.retry-pause-ms:1500}") long retryPauseMillis) {
        this.tenantRepository = tenantRepository;
        this.client = client;
        this.simulationAllowed = simulationAllowed;
        this.retryPauseMillis = retryPauseMillis;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warnAboutSimulation() {
        if (simulationAllowed) {
            log.warn("PAGAMENTO SIMULADO LIGADO (APP_PAYMENTS_SIMULATED=true): nas lojas sem chave do Pagar.me, todo cartão "
                    + "é aprovado e nada é cobrado. Antes de vender de verdade, cadastre a chave em Admin > Pagamentos e use "
                    + "APP_PAYMENTS_SIMULATED=false.");
        }
    }

    // --- Modo e validação (sem HTTP) ---

    @Override
    public PaymentMode mode(UUID tenantId) {
        return mode(settings(tenantId));
    }

    private PaymentMode mode(PagarmeSettings settings) {
        if (!settings.isOn("enabled")) {
            return PaymentMode.INDISPONIVEL;
        }
        if (!settings.hasSecretKey()) {
            return simulationAllowed ? PaymentMode.SIMULADO : PaymentMode.INDISPONIVEL;
        }
        return settings.isTestKey() ? PaymentMode.SANDBOX : PaymentMode.PRODUCAO;
    }

    // Um erro ao ler a configuração precisa subir: tratá-lo como "sem chave" aprovaria pagamento de mentira
    private PagarmeSettings settings(UUID tenantId) {
        return tenantRepository.findById(tenantId)
                .map(tenant -> tenant.getSettings())
                .map(settings -> settings.get("pagarme") instanceof Map<?, ?> map ? map : null)
                .map(PagarmeSettings::new)
                .orElseGet(() -> new PagarmeSettings(Map.of()));
    }

    @Override
    public void validate(Order order, OrderPayment payment, String cardToken) {
        PagarmeSettings settings = settings(order.getTenantId());
        PaymentMode mode = mode(settings);
        if (mode == PaymentMode.INDISPONIVEL) {
            log.error("Loja {} sem pagamento online: gateway desativado ou sem chave do Pagar.me (Admin > Pagamentos)", order.getTenantId());
            throw new BusinessException(UNAVAILABLE);
        }
        EcommercePaymentMethod method = payment.getPaymentMethod();
        if ((method == EcommercePaymentMethod.PIX && !settings.isOn("pixEnabled"))
                || (method == EcommercePaymentMethod.CREDIT_CARD && !settings.isOn("creditCardEnabled"))
                || (method == EcommercePaymentMethod.BOLETO && !settings.isOn("boletoEnabled"))) {
            throw new BusinessException("A loja não está aceitando esta forma de pagamento. Escolha outra.");
        }
        if (method == EcommercePaymentMethod.CREDIT_CARD && payment.getInstallments() > settings.number("maxInstallments", 12)) {
            throw new BusinessException("A loja parcela em até " + settings.number("maxInstallments", 12) + "x.");
        }
        // Só o navegador e o Pagar.me podem conhecer o número do cartão. O valor recebido não vai para a mensagem nem para o log.
        if (cardToken != null && cardToken.replaceAll("[ -]", "").matches("\\d{12,19}")) {
            throw new BusinessException("Nunca envie o número do cartão: envie só o token gerado pelo Pagar.me.");
        }
        if (mode == PaymentMode.SIMULADO) {
            return;
        }
        if (method == EcommercePaymentMethod.CREDIT_CARD && (cardToken == null || !cardToken.startsWith("token_"))) {
            throw new BusinessException("Não foi possível ler os dados do cartão. Atualize a página e tente de novo.");
        }
        int documentLength = order.getCustomerDocument().length();
        if (documentLength != 11 && documentLength != 14) {
            throw new BusinessException("CPF ou CNPJ inválido. Confira os números digitados.");
        }
        if ((method == EcommercePaymentMethod.PIX || method == EcommercePaymentMethod.CREDIT_CARD) && phone(order) == null) {
            throw new BusinessException("Informe um telefone com DDD para pagar com PIX ou cartão.");
        }
        if (order.getShippingAddress() == null) {
            throw new BusinessException("O pedido não tem endereço, exigido pelo Pagar.me para cobrar.");
        }
    }

    // --- Cobrança ---

    @Override
    public PaymentTransactionResult charge(Order order, OrderPayment payment, String cardToken) {
        PagarmeSettings settings = settings(order.getTenantId());
        PaymentMode mode = mode(settings);
        if (mode == PaymentMode.INDISPONIVEL) {
            return failed(payment, UNAVAILABLE);
        }
        LocalDate boletoDueDate = payment.getBoletoDueDate() != null ? payment.getBoletoDueDate()
                : LocalDate.now().plusDays(settings.number("boletoDueDays", 3));
        if (mode == PaymentMode.SIMULADO) {
            log.warn("PAGAMENTO SIMULADO: pedido {} ({}, R$ {}). Nada foi cobrado.",
                    order.getOrderNumber(), payment.getPaymentMethod(), payment.getAmount());
            return PagarmeSimulator.charge(payment, order.getCustomerName(), cardToken, boletoDueDate);
        }

        Map<String, Object> body = orderBody(order, payment);
        switch (payment.getPaymentMethod()) {
            case PIX -> body.put("payments", List.of(Map.of("payment_method", "pix",
                    "pix", Map.of("expires_in", settings.number("pixExpirationMinutes", 30) * 60))));
            case CREDIT_CARD -> {
                CardOnFile card = registerCard(settings, order, cardToken);
                if (card.error() != null) {
                    return failed(payment, card.error());
                }
                body.remove("customer");
                body.put("customer_id", card.customerId());
                body.put("payments", List.of(Map.of("payment_method", "credit_card",
                        "credit_card", cardBody(settings, payment, card.cardId()))));
            }
            default -> body.put("payments", List.of(Map.of("payment_method", "boleto",
                    "boleto", boletoBody(settings, boletoDueDate))));
        }
        return createOrder(settings, order, payment, body);
    }

    /** Cria o pedido no Pagar.me. Falha sem resposta é conferida pelo código antes de repetir com a mesma chave. */
    private PaymentTransactionResult createOrder(PagarmeSettings settings, Order order, OrderPayment payment, Map<String, Object> body) {
        boolean mayExist = false;
        for (int attempt = 1; attempt <= 2; attempt++) {
            Reply reply = client.post(settings.secretKey(), "/orders", body, payment.getId().toString());
            if (reply.ok()) {
                return toResult(reply.body(), payment);
            }
            if (!reply.retryable()) {
                return failed(payment, describeRefusal(reply));
            }
            mayExist |= reply.mayStillBeProcessing();
            pause();
            if (reply.status() != Reply.NOT_SENT) {
                try {
                    Optional<PaymentTransactionResult> found = findByCode(settings, order, payment);
                    if (found.isPresent()) {
                        return found.get();
                    }
                } catch (BusinessException e) {
                    mayExist = true; // sem conseguir consultar, não dá para afirmar que não cobrou
                }
            }
        }
        if (mayExist) {
            log.error("Pagar.me não confirmou a cobrança do pedido {}; ela será conferida automaticamente", order.getOrderNumber());
            return PaymentTransactionResult.unconfirmed(payment.getPaymentMethod(), payment.getAmount());
        }
        return failed(payment, UNAVAILABLE);
    }

    private record CardOnFile(String customerId, String cardId, String error) {}

    /**
     * Troca o token do navegador por um cartão no Pagar.me. É o caminho que serve para os dois tipos de conta: usar o
     * token direto no pedido só funciona em conta Gateway. Aqui ainda não há cobrança, então toda falha é definitiva.
     */
    private CardOnFile registerCard(PagarmeSettings settings, Order order, String cardToken) {
        Reply customer = client.post(settings.secretKey(), "/customers", customerBody(order), null);
        if (!customer.ok()) {
            return new CardOnFile(null, null, describeRefusal(customer));
        }
        String customerId = customer.body().path("id").asString("");
        Reply card = client.post(settings.secretKey(), "/customers/" + encode(customerId) + "/cards",
                Map.of("token", cardToken, "billing_address", addressBody(order)), null);
        if (!card.ok()) {
            boolean refusedCard = !card.retryable() && card.status() != 401 && card.status() != 403;
            return new CardOnFile(null, null, refusedCard
                    ? "O cartão não foi aceito e nada foi cobrado. Confira os dados ou use outro cartão."
                    : describeRefusal(card));
        }
        return new CardOnFile(customerId, card.body().path("id").asString(""), null);
    }

    private PaymentTransactionResult failed(OrderPayment payment, String message) {
        return PaymentTransactionResult.failed(payment.getPaymentMethod(), payment.getAmount(), message);
    }

    /** Mensagem para o comprador; o detalhe técnico já foi para o log. */
    private String describeRefusal(Reply reply) {
        if (reply.status() == 401 || reply.status() == 403) {
            log.error("Pagar.me recusou a chave da loja ou o endereço do servidor (HTTP {}). Confira Admin > Pagamentos.", reply.status());
            return UNAVAILABLE;
        }
        if (reply.retryable()) {
            return UNAVAILABLE;
        }
        String errors = String.join(" ", reply.errors()).toLowerCase(Locale.ROOT);
        List<String> fields = new ArrayList<>();
        Map.of("document", "CPF/CNPJ", "phone", "telefone", "address", "endereço", "zip_code", "CEP", "email", "e-mail")
                .forEach((field, label) -> {
                    if (errors.contains(field)) {
                        fields.add(label);
                    }
                });
        return fields.isEmpty()
                ? "O Pagar.me não aceitou os dados do pedido e nada foi cobrado. Confira os dados ou escolha outra forma de pagamento."
                : "O Pagar.me não aceitou os dados do pedido e nada foi cobrado. Confira: "
                        + String.join(", ", fields.stream().sorted().toList()) + ".";
    }

    // --- Consulta ---

    @Override
    public Optional<PaymentTransactionResult> find(Order order, OrderPayment payment) {
        PagarmeSettings settings = settings(order.getTenantId());
        return switch (mode(settings)) {
            case SIMULADO -> Optional.empty();
            case INDISPONIVEL -> throw new BusinessException("Loja sem acesso ao Pagar.me para conferir o pagamento.");
            default -> findByCode(settings, order, payment);
        };
    }

    private Optional<PaymentTransactionResult> findByCode(PagarmeSettings settings, Order order, OrderPayment payment) {
        String code = code(order, payment);
        Reply reply = client.get(settings.secretKey(), "/orders?code=" + encode(code));
        if (!reply.ok()) {
            throw new BusinessException("O Pagar.me não respondeu à consulta do pagamento.");
        }
        for (JsonNode found : reply.body().path("data")) {
            if (code.equals(found.path("code").asString(""))) {
                Reply full = client.get(settings.secretKey(), "/orders/" + encode(found.path("id").asString("")));
                if (!full.ok()) {
                    throw new BusinessException("O Pagar.me não respondeu à consulta do pagamento.");
                }
                return Optional.of(toResult(full.body(), payment));
            }
        }
        return Optional.empty();
    }

    private PaymentTransactionResult toResult(JsonNode order, OrderPayment payment) {
        JsonNode charges = order.path("charges");
        JsonNode charge = charges.path(Math.max(0, charges.size() - 1)); // a última tentativa é a que vale
        JsonNode transaction = charge.path("last_transaction");
        String orderId = order.path("id").asString("");
        String chargeId = charge.path("id").asString("");
        String status = charge.path("status").asString(order.path("status").asString(""));
        if (orderId.isBlank()) {
            log.error("Resposta do Pagar.me sem o id do pedido");
            return PaymentTransactionResult.unconfirmed(payment.getPaymentMethod(), payment.getAmount());
        }
        log.info("Pagar.me: pedido {}, cobrança {}, situação {}", orderId, chargeId, status);

        PaymentTransactionResult result;
        if (CHARGE_ENDED.contains(status)) {
            result = refusal(payment, transaction);
            result = new PaymentTransactionResult(orderId, result.status(), result.method(), result.amount(),
                    payment.getInstallments(), null, null, null, null, null, null, null, result.errorMessage(), null);
        } else {
            result = switch (payment.getPaymentMethod()) {
                case PIX -> PaymentTransactionResult.pix(orderId, payment.getAmount(),
                        text(transaction, "qr_code_url"), text(transaction, "qr_code"));
                case CREDIT_CARD -> PaymentTransactionResult.creditCard(orderId, PaymentStatus.PENDENTE, payment.getAmount(),
                        payment.getInstallments(), text(transaction.path("card"), "brand"), text(transaction.path("card"), "last_four_digits"));
                default -> PaymentTransactionResult.boleto(orderId, payment.getAmount(), text(transaction, "line"),
                        text(transaction, "pdf") != null ? text(transaction, "pdf") : text(transaction, "url"), dueDate(transaction, payment));
            };
            if (CHARGE_PAID.contains(status)) {
                if (order.path("amount").asLong(-1) == cents(payment.getAmount())) {
                    result = result.asPaid();
                } else {
                    log.error("Pagar.me informou valor diferente do pedido {}: esperado {} centavos, recebido {}. NÃO foi marcado como pago.",
                            orderId, cents(payment.getAmount()), order.path("amount"));
                }
            }
        }
        return result.withCharge(chargeId.isBlank() ? null : chargeId);
    }

    private PaymentTransactionResult refusal(OrderPayment payment, JsonNode transaction) {
        transaction.path("gateway_response").path("errors").forEach(error ->
                log.warn("Pagar.me não gerou a cobrança: {}", error.path("message").asString("")));
        if (payment.getPaymentMethod() == EcommercePaymentMethod.CREDIT_CARD) {
            log.info("Cartão recusado: {} {}", transaction.path("acquirer_return_code").asString(""),
                    transaction.path("acquirer_message").asString(""));
            return failed(payment, "O cartão não foi aprovado e nada foi cobrado. Confira os dados, fale com o banco ou use outra forma de pagamento.");
        }
        return failed(payment, "O Pagar.me não conseguiu gerar a cobrança. Tente de novo ou escolha outra forma de pagamento.");
    }

    private static LocalDate dueDate(JsonNode transaction, OrderPayment payment) {
        String dueAt = transaction.path("due_at").asString("");
        return dueAt.length() >= 10 ? LocalDate.parse(dueAt.substring(0, 10)) : payment.getBoletoDueDate();
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asString("");
        return value.isBlank() ? null : value;
    }

    // --- Cancelamento e estorno ---

    @Override
    public ChargeCancellation cancelCharge(UUID tenantId, String chargeId) {
        PagarmeSettings settings = settings(tenantId);
        if (!settings.hasSecretKey()) {
            throw new BusinessException("A loja está sem a chave do Pagar.me (Admin > Pagamentos), necessária para cancelar a cobrança.");
        }
        String path = "/charges/" + encode(chargeId);
        Reply before = client.get(settings.secretKey(), path);
        if (!before.ok()) {
            throw new BusinessException("O Pagar.me não respondeu à consulta da cobrança. Tente de novo em instantes.");
        }
        Optional<ChargeCancellation> alreadyDone = cancellation(before.body());
        if (alreadyDone.isPresent()) {
            return alreadyDone.get();
        }
        Reply reply = client.delete(settings.secretKey(), path, "cancel-" + chargeId);
        if (reply.ok()) {
            return cancellation(reply.body()).orElse(ChargeCancellation.EM_PROCESSAMENTO);
        }
        // Pode ter sido feito mesmo sem resposta; e, se já estava cancelada, o Pagar.me responde com erro
        Reply after = client.get(settings.secretKey(), path);
        return Optional.of(after).filter(Reply::ok).flatMap(r -> cancellation(r.body()))
                .orElseThrow(() -> new BusinessException(reply.retryable()
                        ? "O Pagar.me não confirmou o cancelamento da cobrança. Tente de novo em instantes."
                        : "O Pagar.me não aceitou cancelar a cobrança: " + String.join("; ", reply.errors())));
    }

    /** Vazio enquanto a cobrança continua de pé. */
    private static Optional<ChargeCancellation> cancellation(JsonNode charge) {
        if (!CHARGE_ENDED.contains(charge.path("status").asString(""))) {
            return Optional.empty();
        }
        boolean wasPaid = charge.path("paid_amount").asLong(0) > 0 || text(charge, "paid_at") != null;
        return Optional.of(wasPaid ? ChargeCancellation.ESTORNADA : ChargeCancellation.CANCELADA);
    }

    // --- Corpo das requisições ---

    /** Número do pedido mais o começo do id do pagamento: legível no painel do Pagar.me e único por cobrança. */
    static String code(Order order, OrderPayment payment) {
        return order.getOrderNumber() + "-" + payment.getId().toString().substring(0, 8);
    }

    private static Map<String, Object> orderBody(Order order, OrderPayment payment) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code(order, payment));
        body.put("customer", customerBody(order));
        long shipping = cents(order.getShippingAmount());
        List<Map<String, Object>> items = order.getItems().stream().map(item -> item(item.getSkuCode(),
                item.getProductTitle(), item.getQuantity(), cents(item.getUnitPrice()))).toList();
        long itemsTotal = items.stream().mapToLong(i -> (long) i.get("amount") * (int) i.get("quantity")).sum();
        boolean hasFreeItem = items.stream().anyMatch(i -> (long) i.get("amount") <= 0);
        // O total cobrado é a soma dos itens mais o frete. Com desconto ou brinde a soma não fecha: vai um item só.
        if (hasFreeItem || itemsTotal + shipping != cents(payment.getAmount())) {
            shipping = 0;
            items = List.of(item(order.getOrderNumber(), "Pedido " + order.getOrderNumber(), 1, cents(payment.getAmount())));
        }
        body.put("items", items);
        if (shipping > 0) {
            Map<String, Object> delivery = new LinkedHashMap<>();
            delivery.put("amount", shipping);
            delivery.put("description", "Frete");
            delivery.put("recipient_name", limit(order.getCustomerName(), 64));
            delivery.put("address", addressBody(order));
            body.put("shipping", delivery);
        }
        body.put("metadata", Map.of("order_id", order.getId().toString()));
        return body;
    }

    private static Map<String, Object> item(String code, String description, int quantity, long amount) {
        return Map.of("code", limit(code, 52), "description", limit(description, 256), "quantity", quantity, "amount", amount);
    }

    private static Map<String, Object> customerBody(Order order) {
        boolean company = order.getCustomerDocument().length() == 14;
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("name", limit(order.getCustomerName(), 64));
        customer.put("email", order.getCustomerEmail());
        customer.put("document", order.getCustomerDocument());
        customer.put("document_type", company ? "CNPJ" : "CPF");
        customer.put("type", company ? "company" : "individual");
        customer.put("address", addressBody(order));
        String phone = phone(order);
        if (phone != null) {
            customer.put("phones", Map.of("mobile_phone", Map.of(
                    "country_code", "55", "area_code", phone.substring(0, 2), "number", phone.substring(2))));
        }
        return customer;
    }

    private static Map<String, Object> addressBody(Order order) {
        var address = order.getShippingAddress();
        Map<String, Object> body = new LinkedHashMap<>();
        // Formato pedido pelo Pagar.me: número, rua, bairro
        body.put("line_1", limit(String.join(", ", address.number() == null || address.number().isBlank() ? "S/N" : address.number(),
                String.valueOf(address.street()), String.valueOf(address.neighborhood())), 256));
        if (address.complement() != null && !address.complement().isBlank()) {
            body.put("line_2", limit(address.complement(), 128));
        }
        body.put("zip_code", String.valueOf(address.zipCode()));
        body.put("city", String.valueOf(address.city()));
        body.put("state", String.valueOf(address.state()));
        body.put("country", "BR");
        return body;
    }

    private static Map<String, Object> cardBody(PagarmeSettings settings, OrderPayment payment, String cardId) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("operation_type", "auth_and_capture");
        card.put("installments", payment.getInstallments());
        card.put("card_id", cardId);
        String descriptor = Normalizer.normalize(settings.text("statementDescriptor"), Normalizer.Form.NFD)
                .replaceAll("[^A-Za-z0-9 ]", "").trim();
        if (!descriptor.isEmpty()) {
            card.put("statement_descriptor", limit(descriptor, 13)); // limite das contas PSP
        }
        return card;
    }

    private static Map<String, Object> boletoBody(PagarmeSettings settings, LocalDate dueDate) {
        Map<String, Object> boleto = new LinkedHashMap<>();
        boleto.put("due_at", dueDate + "T23:59:59Z");
        if (!settings.text("boletoInstructions").isEmpty()) {
            boleto.put("instructions", limit(settings.text("boletoInstructions"), 256));
        }
        return boleto;
    }

    /** DDD e número, só dígitos; null se não for um telefone brasileiro completo. */
    private static String phone(Order order) {
        String digits = order.getCustomerPhone() == null ? "" : order.getCustomerPhone().replaceAll("\\D", "");
        if (digits.length() > 11 && digits.startsWith("55")) {
            digits = digits.substring(2);
        }
        return digits.length() == 10 || digits.length() == 11 ? digits : null;
    }

    private static long cents(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }

    private static String limit(String text, int max) {
        String value = text == null ? "" : text;
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private void pause() {
        try {
            Thread.sleep(retryPauseMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
