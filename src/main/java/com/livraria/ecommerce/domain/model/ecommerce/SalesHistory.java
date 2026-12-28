package com.livraria.ecommerce.domain.model.ecommerce;

import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.Totals;
import com.livraria.ecommerce.domain.model.fiscal.FiscalInvoice;
import com.livraria.ecommerce.domain.model.pos.PosSale;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Vendas de todos os canais em uma lista só: pedidos da loja, orçamentos, balcão e eventos. */
public final class SalesHistory {

    private SalesHistory() {}

    public enum Kind { PEDIDO, ORCAMENTO, VENDA_PDV }

    public enum Channel { ONLINE, BALCAO, EVENTO_FEIRA, REPRESENTANTE_COMERCIAL }

    public enum Shipping {
        ORCAMENTO, AGUARDANDO_APROVACAO, APROVADO_A_FATURAR, AGUARDANDO_ENVIO, ENVIADO, ENTREGUE, RETIRADO_BALCAO,
        ENTREGUE_EVENTO, CANCELADO
    }

    public enum Payment { AGUARDANDO_FATURAMENTO, PENDENTE, VENCIDO, PAGO, CANCELADO }

    public record Filter(DateRange period, Channel channel, Shipping shipping, Payment payment, String text) {}

    /**
     * O que o usuário pode ver.
     *
     * @param companyIds        filiais do usuário; nulo = todas
     * @param includeUnassigned orçamentos antigos, sem filial, que contam como da matriz
     */
    public record Scope(boolean budgets, boolean counterSales, boolean eventSales, Collection<UUID> companyIds,
                        boolean includeUnassigned) {}

    /**
     * Uma linha da lista. O registro completo é carregado depois, só para a página.
     *
     * @param dueDate  vencimento usado para decidir se o pagamento está vencido
     * @param budgetId orçamento que deu origem ao pedido
     */
    public record Row(Kind kind, UUID id, Channel channel, Shipping shipping, Payment payment, LocalDate dueDate,
                      UUID budgetId, String companyName, String companyCode, UUID eventId, String eventName) {}

    /**
     * Totais de uma combinação de canal, envio e pagamento.
     *
     * @param totals  de todo o período
     * @param matches quantos também atendem ao texto buscado
     */
    public record Group(Channel channel, Shipping shipping, Payment payment, Totals totals, long matches) {}

    public record Result(List<Row> rows, List<Group> groups) {}

    /** Linha com o registro completo do seu tipo; os outros ficam nulos. A nota é a ativa do pedido. */
    public record Entry(Row row, Order order, CorporateBudget budget, PosSale sale, FiscalInvoice invoice) {}

    /** Totais do período inteiro, sem os filtros de canal, situação e texto. */
    public record Summary(long total, Map<Channel, Long> channelCounts, long pendingShipping, long pendingPayments,
                          BigDecimal paidRevenue) {}

    public record View(List<Entry> entries, long totalItems, Summary summary) {}
}
