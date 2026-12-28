package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.service.TenantService;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.in.TenantUseCase.UpdateTenantCommand;
import com.livraria.ecommerce.domain.port.out.TenantRepositoryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TenantPagarmeSettingsTest {

    private final Tenant tenant = Tenant.create("loja", "Loja", null, null, "l@l.com", null, Map.of());
    private final TenantRepositoryPort repository = mock(TenantRepositoryPort.class);
    private final TenantService service = new TenantService(repository);

    @BeforeEach
    void setUp() {
        when(repository.findById(tenant.getId())).thenReturn(Optional.of(tenant));
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private Map<?, ?> save(Map<String, Object> pagarme) {
        Tenant saved = service.updateCurrentTenant(tenant.getId(),
                new UpdateTenantCommand(null, null, null, null, null, Map.of("pagarme", pagarme)));
        return (Map<?, ?>) saved.getSettings().get("pagarme");
    }

    @Test
    @DisplayName("Chave em branco mantém a guardada; só o pedido explícito apaga")
    void secretKeyIsKeptUntilExplicitlyRemoved() {
        save(Map.of("apiKey", "sk_test_1", "environment", "sandbox"));
        assertThat(save(Map.of("apiKey", "", "environment", "sandbox")).get("apiKey")).isEqualTo("sk_test_1");

        Map<?, ?> removed = save(Map.of("apiKey", "", "removeApiKey", true, "environment", "sandbox"));
        assertThat(removed.containsKey("apiKey")).isFalse();
        assertThat(removed.containsKey("removeApiKey")).isFalse();
    }

    @Test
    @DisplayName("Chaves trocadas ou de ambientes diferentes são recusadas ao salvar")
    void inconsistentKeysAreRefused() {
        for (Map<String, Object> wrong : java.util.List.<Map<String, Object>>of(
                Map.of("apiKey", "pk_test_1"),
                Map.of("publicKey", "sk_test_1"),
                Map.of("apiKey", "sk_test_1", "publicKey", "pk_1"),
                Map.of("apiKey", "sk_test_1", "environment", "production"),
                Map.of("apiKey", "sk_1", "environment", "sandbox"))) {
            assertThatThrownBy(() -> save(wrong)).as(wrong.toString()).isInstanceOf(BusinessException.class);
        }
        assertThat(save(Map.of("apiKey", "sk_1", "publicKey", "pk_1", "environment", "production")).get("apiKey")).isEqualTo("sk_1");
    }
}
