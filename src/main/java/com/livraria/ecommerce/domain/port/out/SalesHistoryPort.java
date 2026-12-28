package com.livraria.ecommerce.domain.port.out;

import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory;

import java.time.LocalDate;
import java.util.UUID;

public interface SalesHistoryPort {

    /** @param today dia usado para separar boleto vencido de pendente */
    SalesHistory.Result search(UUID tenantId, SalesHistory.Scope scope, SalesHistory.Filter filter, PageSlice slice,
                               LocalDate today);
}
