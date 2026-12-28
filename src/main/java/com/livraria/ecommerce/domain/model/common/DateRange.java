package com.livraria.ecommerce.domain.model.common;

import com.livraria.ecommerce.domain.exception.BusinessException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Período de uma lista, em dias inteiros no horário de Brasília.
 *
 * @param from primeiro dia; nulo = desde o início
 * @param to   último dia, incluído; nulo = até agora
 */
public record DateRange(LocalDate from, LocalDate to) {

    private static final ZoneId STORE_ZONE = ZoneId.of("America/Sao_Paulo");
    // Limites que cabem no TIMESTAMP do PostgreSQL
    private static final Instant BEGINNING = Instant.EPOCH;
    private static final Instant FAR_FUTURE = Instant.parse("9999-01-01T00:00:00Z");

    public DateRange {
        if (from != null && to != null && to.isBefore(from)) {
            throw new BusinessException("O fim do período não pode ser antes do início.");
        }
    }

    public Instant start() {
        return from == null ? BEGINNING : from.atStartOfDay(STORE_ZONE).toInstant();
    }

    /** Primeiro instante fora do período. */
    public Instant endExclusive() {
        return to == null ? FAR_FUTURE : to.plusDays(1).atStartOfDay(STORE_ZONE).toInstant();
    }
}
