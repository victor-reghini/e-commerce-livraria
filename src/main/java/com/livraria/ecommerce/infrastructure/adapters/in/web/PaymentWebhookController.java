package com.livraria.ecommerce.infrastructure.adapters.in.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.livraria.ecommerce.domain.port.in.EcommerceUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.security.PagarmeWebhookAuthenticator;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/webhooks")
@Tag(name = "Webhooks", description = "Recepção assíncrona de webhooks de pagamento (Pagar.me V5) com idempotência estrita")
public class PaymentWebhookController {

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookController.class);

    private final EcommerceUseCase ecommerceUseCase;
    private final ObjectMapper objectMapper;
    private final PagarmeWebhookAuthenticator authenticator;

    public PaymentWebhookController(EcommerceUseCase ecommerceUseCase, ObjectMapper objectMapper,
                                    PagarmeWebhookAuthenticator authenticator) {
        this.ecommerceUseCase = ecommerceUseCase;
        this.objectMapper = objectMapper;
        this.authenticator = authenticator;
    }

    private UUID getTenantId(String headerTenantId) {
        if (headerTenantId != null && !headerTenantId.isBlank()) {
            return UUID.fromString(headerTenantId);
        }
        return TenantContext.getTenantId()
                .orElse(UUID.fromString("00000000-0000-0000-0000-000000000001"));
    }

    @PostMapping({"/pagarme", "/pagarme/{storeId}"})
    @Operation(summary = "Endpoint assíncrono para eventos do Pagar.me V5 com garantia de idempotência",
            description = "Exige prova do segredo de webhook da loja: HMAC do corpo em X-Hub-Signature "
                    + "(sha256=... ou sha1=...) ou Basic Auth com o segredo como senha. Sem isso responde 401. "
                    + "O Pagar.me não envia X-Tenant-ID: a loja vai no endereço (/pagarme/{storeId}).")
    public ResponseEntity<Map<String, Object>> handlePagarmeWebhook(
            @PathVariable(required = false) UUID storeId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestHeader(value = "X-Hub-Signature", required = false) String signature,
            @Parameter(hidden = true) @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody String rawPayload) {
        UUID tenantId = storeId != null ? storeId : getTenantId(tenantIdHeader);
        // O Pagar.me não envia X-Tenant-ID; sem isto o isolamento por loja (RLS) esconderia os pedidos.
        TenantContext.setTenantId(tenantId);

        // Antes de qualquer leitura do conteúdo: o endpoint é público e confirma pagamentos.
        if (!authenticator.isAuthentic(tenantId, signature, authorization, rawPayload)) {
            return error(HttpStatus.UNAUTHORIZED, "Credencial do webhook ausente ou inválida");
        }

        String eventId;
        String eventType;
        try {
            JsonNode json = objectMapper.readTree(rawPayload);
            eventId = json.path("id").asString("");
            eventType = json.path("type").asString("");
        } catch (JacksonException e) {
            return error(HttpStatus.BAD_REQUEST, "Corpo do webhook em formato inválido");
        }
        // Sem o id do evento não há idempotência; sem o tipo não dá para saber se é um pagamento.
        if (eventId.isBlank() || eventType.isBlank()) {
            return error(HttpStatus.BAD_REQUEST, "Webhook sem 'id' ou 'type'");
        }

        try {
            log.info("Processando webhook Pagar.me V5: eventId={}, eventType={}", eventId, eventType);
            ecommerceUseCase.processPagarmeWebhook(tenantId, eventId, eventType, rawPayload);
            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "eventId", eventId,
                    "processed", true
            ));
        } catch (Exception e) {
            log.error("Erro ao processar webhook Pagar.me: {}", e.getMessage(), e);
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "Falha ao processar o webhook");
        }
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("status", "error", "message", message));
    }
}
