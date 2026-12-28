package com.livraria.ecommerce.domain.model.ecommerce;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Boleto de venda a prazo ainda não quitado, que ativa a trava de inadimplência do cliente. */
public record OpenInvoice(UUID orderId, String orderNumber, BigDecimal amount, LocalDate dueDate) {

    public boolean overdue() {
        return dueDate != null && dueDate.isBefore(LocalDate.now());
    }
}
