package com.livraria.ecommerce.application.dto;

import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.common.Totals;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

public final class HistoryDto {

    private HistoryDto() {}

    /**
     * Página de um histórico.
     *
     * @param totalItems registros que atendem aos filtros, em todas as páginas
     * @param totals     quantidade e soma por situação de todo o período, sem os demais filtros
     */
    public record Page<T, S>(List<T> items, long totalItems, int page, int size, Map<S, Totals> totals) {

        public static <D, T, S> Page<T, S> of(HistoryPage<D, S> result, PageSlice slice, Function<D, T> toResponse) {
            return new Page<>(result.items().stream().map(toResponse).toList(), result.totalItems(),
                    slice.page(), slice.size(), result.totals());
        }
    }
}
