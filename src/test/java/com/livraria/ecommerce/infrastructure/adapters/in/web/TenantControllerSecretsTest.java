package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.service.TenantService;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.in.TenantUseCase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class TenantControllerSecretsTest {

    @Test
    @DisplayName("Nenhuma consulta de tenant devolve chave de API, segredo de webhook ou tokens de frete")
    void tenantEndpointsNeverExposeSecrets() throws Exception {
        UUID id = UUID.randomUUID();
        Tenant tenant = mock(Tenant.class);
        when(tenant.getId()).thenReturn(id);
        when(tenant.getSettings()).thenReturn(Map.of(
                "pagarme", Map.of("apiKey", "sk_SEGREDO", "webhookSecret", "wh_SEGREDO"),
                "shipping", Map.of("correiosAccessCode", "co_SEGREDO", "melhorEnvioToken", "me_SEGREDO")));
        TenantService sanitizer = mock(TenantService.class, CALLS_REAL_METHODS);
        TenantUseCase useCase = mock(TenantUseCase.class);
        when(useCase.sanitizeSettingsForAdmin(any())).thenAnswer(i -> sanitizer.sanitizeSettingsForAdmin(i.getArgument(0)));
        when(useCase.getTenantById(any())).thenReturn(tenant);
        when(useCase.getTenantBySlug(any())).thenReturn(tenant);
        when(useCase.listAllTenants()).thenReturn(List.of(tenant));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TenantController(useCase)).build();

        for (String path : List.of("/api/v1/tenants", "/api/v1/tenants/" + id, "/api/v1/tenants/slug/x", "/api/v1/tenants/current")) {
            String body = mvc.perform(get(path).header("X-Tenant-ID", id)).andReturn().getResponse().getContentAsString();
            assertThat(body).as(path).contains("hasWebhookSecret").doesNotContain("_SEGREDO");
        }
    }

    @Test
    @DisplayName("Todo endpoint de tenants exige permissão explícita")
    void everyEndpointIsGuarded() {
        assertThat(Arrays.stream(TenantController.class.getDeclaredMethods())
                .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
                .filter(m -> !m.isAnnotationPresent(PreAuthorize.class)))
                .isEmpty();
    }
}
