package com.livraria.ecommerce.infrastructure.security;

import com.livraria.ecommerce.domain.port.out.TenantRepositoryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/**
 * Confirma que um webhook veio mesmo do Pagar.me, usando o {@code webhookSecret} da loja (Admin > Pagamentos).
 *
 * <p>A documentação pública da V5 manda validar a assinatura, mas não especifica o formato. Por isso são aceitas
 * duas provas de posse do segredo: HMAC do corpo em {@code X-Hub-Signature} ou Basic Auth com o segredo como senha.
 * Sem segredo configurado, ou sem prova, a chamada é recusada.
 */
@Component
public class PagarmeWebhookAuthenticator {

    private static final Logger log = LoggerFactory.getLogger(PagarmeWebhookAuthenticator.class);
    private static final String BASIC_PREFIX = "Basic ";

    private final TenantRepositoryPort tenantRepository;

    public PagarmeWebhookAuthenticator(TenantRepositoryPort tenantRepository) {
        this.tenantRepository = tenantRepository;
    }

    public boolean isAuthentic(UUID tenantId, String signature, String authorization, String rawPayload) {
        String secret = loadSecret(tenantId);
        if (secret == null) {
            log.warn("Webhook Pagar.me recusado: loja {} sem segredo de webhook configurado", tenantId);
            return false;
        }
        boolean authentic;
        if (signature != null && !signature.isBlank()) {
            authentic = isValidSignature(signature.trim(), secret, rawPayload);
        } else {
            authentic = isValidBasicAuth(authorization, secret);
        }
        if (!authentic) {
            log.warn("Webhook Pagar.me recusado: credencial ausente ou inválida (loja {})", tenantId);
        }
        return authentic;
    }

    private String loadSecret(UUID tenantId) {
        return tenantRepository.findById(tenantId)
                .map(tenant -> tenant.getSettings())
                .map(settings -> settings.get("pagarme"))
                .map(pagarme -> pagarme instanceof Map<?, ?> map ? map.get("webhookSecret") : null)
                .map(value -> value.toString().trim())
                .filter(value -> !value.isEmpty())
                .orElse(null);
    }

    private boolean isValidSignature(String signature, String secret, String rawPayload) {
        int separator = signature.indexOf('=');
        String algorithm = switch (separator > 0 ? signature.substring(0, separator).toLowerCase() : "") {
            case "sha256" -> "HmacSHA256";
            case "sha1" -> "HmacSHA1";
            default -> null;
        };
        if (algorithm == null) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), algorithm));
            String expected = HexFormat.of().formatHex(mac.doFinal(rawPayload.getBytes(StandardCharsets.UTF_8)));
            return constantTimeEquals(expected, signature.substring(separator + 1).toLowerCase());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Algoritmo HMAC indisponível: " + algorithm, e);
        }
    }

    private boolean isValidBasicAuth(String authorization, String secret) {
        if (authorization == null || !authorization.regionMatches(true, 0, BASIC_PREFIX, 0, BASIC_PREFIX.length())) {
            return false;
        }
        try {
            String credentials = new String(
                    Base64.getDecoder().decode(authorization.substring(BASIC_PREFIX.length()).trim()), StandardCharsets.UTF_8);
            int separator = credentials.indexOf(':');
            return separator >= 0 && constantTimeEquals(secret, credentials.substring(separator + 1));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private boolean constantTimeEquals(String expected, String received) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), received.getBytes(StandardCharsets.UTF_8));
    }
}
