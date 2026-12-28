package com.livraria.ecommerce.domain.port.in;

import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory;

import java.util.UUID;

public interface SalesHistoryUseCase {

    /**
     * Vendas de todos os canais, da mais nova para a mais antiga.
     *
     * @param access o que o usuário pode ver além dos pedidos da loja
     */
    SalesHistory.View search(UUID tenantId, Access access, SalesHistory.Filter filter, PageSlice slice);

    record Access(boolean budgets, boolean counterSales, boolean eventSales, boolean invoices) {}
}
