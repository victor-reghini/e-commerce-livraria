package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.application.service.BudgetMailService;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudgetItem;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderItem;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.CorporateBudgetUseCase;
import com.livraria.ecommerce.domain.port.in.TenantUseCase;
import com.livraria.ecommerce.domain.port.out.EmailSenderPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BudgetMailServiceTest {

    private final CorporateBudgetUseCase budgets = mock(CorporateBudgetUseCase.class);
    private final TenantUseCase tenants = mock(TenantUseCase.class);
    private final EmailSenderPort email = mock(EmailSenderPort.class);
    private final BudgetMailService service = new BudgetMailService(budgets, tenants, email, mock(AuditUseCase.class),
            "", "https://loja.example.com/,http://localhost:3000");

    private final UUID tenantId = UUID.randomUUID();
    private CorporateBudget budget;

    @BeforeEach
    void setUp() {
        Tenant tenant = mock(Tenant.class);
        when(tenant.getName()).thenReturn("Livraria X");
        when(tenants.getTenantById(tenantId)).thenReturn(tenant);
        budget = CorporateBudget.create(tenantId, "ORC-1", null, "Escola", null, "11222333000181", null, "Ana",
                "ana@escola.com", null, 30, BigDecimal.ZERO, BigDecimal.ZERO, List.of(new CorporateBudgetItem(UUID.randomUUID(),
                        UUID.randomUUID(), "SKU-1", "Livro", 2, new BigDecimal("50.00"), BigDecimal.ZERO, new BigDecimal("100.00"))), null);
        when(budgets.getBudget(tenantId, budget.getId())).thenReturn(budget);
        when(budgets.issueApprovalToken(tenantId, budget.getId())).thenReturn("TOKEN");
    }

    @Test
    @DisplayName("E-mail que não saiu: não é marcado como enviado e o texto com o link volta para copiar")
    void unsentMailIsReportedAsUnsent() {
        when(email.send(any(), any(), any(), any())).thenReturn(new EmailSenderPort.Result(false, "Sem configuração."));

        CorporateBudgetDto.EmailResponse response = service.sendMirror(tenantId, budget.getId());

        assertThat(response.sent()).isFalse();
        assertThat(response.message()).contains("NÃO foi enviado").contains("Sem configuração.");
        assertThat(response.link()).isEqualTo("https://loja.example.com/orcamento?loja=" + tenantId + "#TOKEN");
        assertThat(response.body()).contains(response.link()).contains("R$ 100,00");
        verify(budgets, never()).markMirrorSent(any(), any());
    }

    @Test
    @DisplayName("Orçamento já aprovado: segue só o espelho, sem link")
    void answeredBudgetGoesWithoutLink() {
        budget.approve(false);
        when(email.send(any(), any(), any(), any())).thenReturn(new EmailSenderPort.Result(true, null));

        CorporateBudgetDto.EmailResponse response = service.sendMirror(tenantId, budget.getId());

        assertThat(response.sent()).isTrue();
        assertThat(response.link()).isNull();
        verify(budgets).markMirrorSent(tenantId, budget.getId());
        verify(budgets, never()).issueApprovalToken(any(), any());
    }

    @Test
    @DisplayName("Boleto por e-mail só para venda a prazo em aberto")
    void boletoOnlyForOpenTermSale() {
        when(email.send(any(), any(), any(), any())).thenReturn(new EmailSenderPort.Result(true, null));
        Order order = Order.create(tenantId, "PED-FAT-1", null, "Escola", "ana@escola.com", "11222333000181", null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, null, null, null, List.of(mockItem()), null);
        assertThat(service.sendBoleto(tenantId, order)).isNull();

        order.addPayment(new OrderPayment(null, EcommercePaymentMethod.FATURAMENTO_A_PRAZO, null, "tx", null,
                new BigDecimal("100.00"), 1, null, null, "34191000", null, LocalDate.of(2027, 1, 5), null, null, null, null, null));
        assertThat(service.sendBoleto(tenantId, order).body())
                .contains("Vencimento: 05/01/2027").contains("34191000").doesNotContain("null");

        order.markAsPaid("tx");
        assertThat(service.sendBoleto(tenantId, order)).isNull();
    }

    private static OrderItem mockItem() {
        return new OrderItem(UUID.randomUUID(), UUID.randomUUID(), "SKU-1", "Livro", 2, new BigDecimal("50.00"),
                BigDecimal.ZERO, new BigDecimal("100.00"), "49019900", "5102");
    }
}
