package com.livraria.ecommerce.domain.common;

import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DateRangeTest {

    @Test
    @DisplayName("Período em dias inteiros de Brasília, com o último dia incluído")
    void coversWholeDaysInStoreZone() {
        DateRange range = new DateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));

        assertThat(range.start()).isEqualTo(Instant.parse("2026-12-01T03:00:00Z"));
        assertThat(range.endExclusive()).isEqualTo(Instant.parse("2027-01-01T03:00:00Z"));
    }

    @Test
    @DisplayName("Sem início ou fim, o período fica aberto")
    void openEnded() {
        DateRange range = new DateRange(null, null);

        assertThat(range.start()).isBefore(Instant.parse("2000-01-01T00:00:00Z"));
        assertThat(range.endExclusive()).isAfter(Instant.parse("2100-01-01T00:00:00Z"));
    }

    @Test
    @DisplayName("Período invertido é recusado")
    void rejectsInvertedRange() {
        assertThatThrownBy(() -> new DateRange(LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 1)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("A página pedida respeita os limites")
    void clampsPage() {
        assertThat(new PageSlice(-3, 100_000)).isEqualTo(new PageSlice(0, PageSlice.MAX_SIZE));
        assertThat(new PageSlice(2, 0)).isEqualTo(new PageSlice(2, 1));
        assertThat(new PageSlice(3, 20).offset()).isEqualTo(60);
    }
}
