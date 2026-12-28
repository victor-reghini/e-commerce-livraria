package com.livraria.ecommerce.domain.model.common;

import java.math.BigDecimal;

/** Quantidade e soma dos registros de um grupo (ex.: notas autorizadas no período). */
public record Totals(long count, BigDecimal amount) {

    public static final Totals ZERO = new Totals(0, BigDecimal.ZERO);

    public Totals plus(Totals other) {
        return new Totals(count + other.count, amount.add(other.amount));
    }
}
