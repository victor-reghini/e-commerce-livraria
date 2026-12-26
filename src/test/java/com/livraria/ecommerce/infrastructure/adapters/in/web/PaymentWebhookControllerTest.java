package com.livraria.ecommerce.infrastructure.adapters.in.web;

import tools.jackson.databind.ObjectMapper;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.in.EcommerceUseCase;
import com.livraria.ecommerce.domain.port.out.TenantRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.security.PagarmeWebhookAuthenticator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("Testes de Integração Web - PaymentWebhookController (Webhooks Pagar.me V5)")
class PaymentWebhookControllerTest {

    private static final String SECRET = "segredo-da-loja";
    private static final String PAYLOAD = """
            {"id": "hook_123456789", "type": "order.paid", "data": {"id": "or_abc", "status": "paid", "customer": "José"}}""";

    @Mock
    private EcommerceUseCase ecommerceUseCase;
    @Mock
    private TenantRepositoryPort tenantRepository;

    private MockMvc mockMvc;
    private final UUID tenantId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        configureSettings(Map.of("pagarme", Map.of("webhookSecret", SECRET)));
        mockMvc = MockMvcBuilders.standaloneSetup(new PaymentWebhookController(
                ecommerceUseCase, new ObjectMapper(), new PagarmeWebhookAuthenticator(tenantRepository))).build();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Falha interna responde 500 (o Pagar.me reenvia) sem vazar detalhes do erro")
    void shouldNotLeakInternalErrors() throws Exception {
        doThrow(new IllegalStateException("detalhe interno")).when(ecommerceUseCase)
                .processPagarmeWebhook(any(), any(), any(), any());
        send(PAYLOAD, "Authorization", basic("pagarme:" + SECRET))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Falha ao processar o webhook"));
    }

    @Test
    @DisplayName("Assinatura HMAC válida (sha256 e sha1) processa o evento")
    void shouldAcceptValidSignature() throws Exception {
        send(PAYLOAD, "X-Hub-Signature", "sha256=" + hmac("HmacSHA256", SECRET, PAYLOAD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.eventId").value("hook_123456789"))
                .andExpect(jsonPath("$.processed").value(true));
        verify(ecommerceUseCase).processPagarmeWebhook(tenantId, "hook_123456789", "order.paid", PAYLOAD);

        send(PAYLOAD, "X-Hub-Signature", "sha1=" + hmac("HmacSHA1", SECRET, PAYLOAD)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("Basic Auth com o segredo como senha processa o evento")
    void shouldAcceptBasicAuth() throws Exception {
        send(PAYLOAD, "Authorization", basic("pagarme:" + SECRET)).andExpect(status().isOk());
        verify(ecommerceUseCase).processPagarmeWebhook(tenantId, "hook_123456789", "order.paid", PAYLOAD);
    }

    @Test
    @DisplayName("Sem credencial, com credencial errada ou corpo adulterado responde 401 e não processa")
    void shouldRejectUnauthenticated() throws Exception {
        String signature = "sha256=" + hmac("HmacSHA256", SECRET, PAYLOAD);

        send(PAYLOAD, "X-Nada", "x").andExpect(status().isUnauthorized());
        send(PAYLOAD.replace("or_abc", "or_outro"), "X-Hub-Signature", signature).andExpect(status().isUnauthorized());
        send(PAYLOAD, "X-Hub-Signature", "sha256=" + hmac("HmacSHA256", "outro", PAYLOAD)).andExpect(status().isUnauthorized());
        send(PAYLOAD, "X-Hub-Signature", signature.substring("sha256=".length())).andExpect(status().isUnauthorized());
        send(PAYLOAD, "X-Hub-Signature", "md5=abc").andExpect(status().isUnauthorized());
        send(PAYLOAD, "Authorization", basic("pagarme:errada")).andExpect(status().isUnauthorized());
        send(PAYLOAD, "Authorization", basic(SECRET)).andExpect(status().isUnauthorized());
        send(PAYLOAD, "Authorization", "Basic %%%").andExpect(status().isUnauthorized());
        send(PAYLOAD, "Authorization", "Bearer " + SECRET).andExpect(status().isUnauthorized());

        verifyNoInteractions(ecommerceUseCase);
    }

    @Test
    @DisplayName("Loja sem segredo configurado (ou inexistente) recusa tudo, inclusive segredo vazio")
    void shouldFailClosedWithoutSecret() throws Exception {
        for (Map<String, Object> settings : new Map[]{Map.of(), Map.of("pagarme", Map.of()), Map.of("pagarme", Map.of("webhookSecret", "  "))}) {
            configureSettings(settings);
            send(PAYLOAD, "Authorization", basic("pagarme:")).andExpect(status().isUnauthorized());
        }
        lenient().when(tenantRepository.findById(tenantId)).thenReturn(Optional.empty());
        send(PAYLOAD, "Authorization", basic("pagarme:")).andExpect(status().isUnauthorized());

        verifyNoInteractions(ecommerceUseCase);
    }

    @Test
    @DisplayName("Evento autenticado sem id/type ou com JSON inválido responde 400 e não processa")
    void shouldRejectMalformedEvent() throws Exception {
        for (String body : new String[]{"{x", "[1]", "{\"type\":\"order.paid\"}", "{\"id\":\"hook_1\"}", "{\"id\":null,\"type\":null}"}) {
            send(body, "Authorization", basic("pagarme:" + SECRET)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(ecommerceUseCase);
    }

    private ResultActions send(String body, String header, String value) throws Exception {
        return mockMvc.perform(post("/api/v1/webhooks/pagarme")
                .header("X-Tenant-ID", tenantId.toString())
                .header(header, value)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(StandardCharsets.UTF_8)));
    }

    private void configureSettings(Map<String, Object> settings) {
        Tenant tenant = mock(Tenant.class);
        lenient().when(tenant.getSettings()).thenReturn(settings);
        lenient().when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(tenant));
    }

    private static String basic(String credentials) {
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    private static String hmac(String algorithm, String secret, String body) throws Exception {
        Mac mac = Mac.getInstance(algorithm);
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), algorithm));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }
}
