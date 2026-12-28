package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.application.service.BudgetMailService;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.OrderType;
import com.livraria.ecommerce.domain.port.in.CorporateBudgetUseCase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StoreBudgetControllerTest {

    private final CorporateBudgetUseCase budgets = mock(CorporateBudgetUseCase.class);
    private final StoreBudgetController controller = new StoreBudgetController(budgets, mock(BudgetMailService.class));
    private final UUID tenantId = UUID.randomUUID();
    private final UUID budgetId = UUID.randomUUID();

    private void approved(OrderType type) {
        CorporateBudget budget = mock(CorporateBudget.class);
        when(budget.getId()).thenReturn(budgetId);
        when(budget.getSaleType()).thenReturn(type);
        when(budgets.approveByBuyer(tenantId, "token", "Ana")).thenReturn(budget);
    }

    private int approve() {
        return controller.approve(tenantId.toString(), new CorporateBudgetDto.BuyerDecisionRequest("token", " Ana ", null))
                .getStatusCode().value();
    }

    @Test
    @DisplayName("Consignada aprovada vira pedido; falta de estoque não desfaz a aprovação do comprador")
    void consignedSaleBecomesOrder() {
        approved(OrderType.CONSIGNADA);
        when(budgets.invoiceBudget(tenantId, budgetId)).thenThrow(new BusinessException("Estoque insuficiente"));

        assertThat(approve()).isEqualTo(200);
        verify(budgets).invoiceBudget(tenantId, budgetId);
    }

    @Test
    @DisplayName("Venda a prazo aprovada espera a equipe escolher o vencimento e faturar")
    void termSaleWaitsForStaff() {
        approved(OrderType.VENDA_A_PRAZO);

        assertThat(approve()).isEqualTo(200);
        verify(budgets, never()).invoiceBudget(any(), any());
    }
}
