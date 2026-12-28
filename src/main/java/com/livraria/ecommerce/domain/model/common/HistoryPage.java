package com.livraria.ecommerce.domain.model.common;

import java.util.List;
import java.util.Map;

/**
 * Página de um histórico, com os totais calculados no banco.
 *
 * @param totalItems registros que atendem a todos os filtros, em todas as páginas
 * @param totals     totais por situação de todo o período, sem os demais filtros
 */
public record HistoryPage<T, S>(List<T> items, long totalItems, Map<S, Totals> totals) {}
