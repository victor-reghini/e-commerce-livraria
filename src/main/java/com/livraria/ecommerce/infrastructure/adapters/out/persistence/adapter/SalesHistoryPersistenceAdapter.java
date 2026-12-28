package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.common.Totals;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory;
import com.livraria.ecommerce.domain.port.out.SalesHistoryPort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Junta pedidos, orçamentos e vendas do PDV no banco. Só assim a página, os filtros e os totais valem para o histórico
 * inteiro: juntar na tela exigiria baixar todas as vendas.
 */
@Component
public class SalesHistoryPersistenceAdapter implements SalesHistoryPort {

    private static final String ORDERS = """
            SELECT 'PEDIDO' AS kind, o.id, o.created_at, o.total_amount AS total,
                   CASE WHEN b.id IS NOT NULL OR o.order_number LIKE 'PED-FAT-%' OR o.status = 'FATURADO_A_PRAZO' OR p.term_sale
                        THEN 'REPRESENTANTE_COMERCIAL' ELSE 'ONLINE' END AS channel,
                   CASE WHEN o.status IN ('ENTREGUE', 'ENVIADO', 'CANCELADO') THEN o.status ELSE 'AGUARDANDO_ENVIO' END AS shipping,
                   CASE WHEN o.status = 'CANCELADO' THEN 'CANCELADO'
                        WHEN o.status = 'PAGO' OR o.paid_at IS NOT NULL OR p.paid THEN 'PAGO'
                        WHEN p.due_date < :today THEN 'VENCIDO'
                        ELSE 'PENDENTE' END AS payment,
                   p.due_date, b.id AS budget_id, NULL AS company_name, NULL AS company_code,
                   NULL::uuid AS event_id, NULL AS event_name,
                   concat_ws(' ', o.order_number, b.budget_number, o.customer_name, o.customer_email,
                             o.tracking_code, o.shipping_service,
                             CASE o.order_type WHEN 'DOACAO' THEN 'Doação' WHEN 'CONSIGNADA' THEN 'Venda consignada' END) AS search,
                   regexp_replace(o.customer_document, '[^0-9]', '', 'g') AS document
            FROM orders o
            LEFT JOIN (SELECT order_id, bool_or(status = 'PAGO') AS paid,
                              bool_or(payment_method = 'FATURAMENTO_A_PRAZO') AS term_sale,
                              (array_agg(boleto_due_date ORDER BY (status = 'PENDENTE') DESC, created_at, id))[1] AS due_date
                       FROM order_payments WHERE tenant_id = :tenantId GROUP BY order_id) p ON p.order_id = o.id
            LEFT JOIN (SELECT DISTINCT ON (invoiced_order_id) invoiced_order_id, id, budget_number
                       FROM corporate_budgets WHERE tenant_id = :tenantId AND invoiced_order_id IS NOT NULL
                       ORDER BY invoiced_order_id, created_at, id) b ON b.invoiced_order_id = o.id
            WHERE o.tenant_id = :tenantId AND o.created_at >= :start AND o.created_at < :end
            """;

    /** O orçamento faturado já aparece como pedido. */
    private static final String BUDGETS = """
            SELECT 'ORCAMENTO', b.id, b.created_at, b.total_amount, 'REPRESENTANTE_COMERCIAL',
                   CASE b.status WHEN 'AGUARDANDO_APROVACAO' THEN 'AGUARDANDO_APROVACAO' WHEN 'APROVADO' THEN 'APROVADO_A_FATURAR'
                                 WHEN 'REJEITADO' THEN 'CANCELADO' WHEN 'CANCELADO' THEN 'CANCELADO' ELSE 'ORCAMENTO' END,
                   CASE WHEN b.status IN ('REJEITADO', 'CANCELADO') THEN 'CANCELADO' ELSE 'AGUARDANDO_FATURAMENTO' END,
                   b.due_date, b.id, NULL, NULL, NULL::uuid, NULL,
                   concat_ws(' ', b.budget_number, b.corporate_name, b.contact_name, b.contact_email,
                             CASE WHEN b.sale_type = 'CONSIGNADA' THEN 'Orçamento de venda consignada'
                                  ELSE 'Orçamento de venda a prazo' END),
                   regexp_replace(b.cnpj, '[^0-9]', '', 'g')
            FROM corporate_budgets b
            WHERE b.tenant_id = :tenantId AND b.invoiced_order_id IS NULL AND b.created_at >= :start AND b.created_at < :end
            """;

    private static final String POS_SALES = """
            SELECT 'VENDA_PDV', s.id, s.created_at, s.total,
                   CASE WHEN e.id IS NULL THEN 'BALCAO' ELSE 'EVENTO_FEIRA' END,
                   CASE WHEN s.status = 'CANCELADA' THEN 'CANCELADO' WHEN e.id IS NULL THEN 'RETIRADO_BALCAO' ELSE 'ENTREGUE_EVENTO' END,
                   CASE WHEN s.status = 'CANCELADA' THEN 'CANCELADO' ELSE 'PAGO' END,
                   NULL::date, NULL::uuid, c.name, c.code, e.id, e.name,
                   concat_ws(' ', s.sale_number, COALESCE(s.customer_name, 'Consumidor Balcão'), c.name, c.code, e.name),
                   regexp_replace(s.customer_cpf_cnpj, '[^0-9]', '', 'g')
            FROM pos_sales s
            JOIN companies c ON c.id = s.company_id
            LEFT JOIN fair_events e ON e.tenant_id = s.tenant_id AND e.company_id = s.company_id
            WHERE s.tenant_id = :tenantId AND s.created_at >= :start AND s.created_at < :end
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public SalesHistoryPersistenceAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public SalesHistory.Result search(UUID tenantId, SalesHistory.Scope scope, SalesHistory.Filter filter, PageSlice slice,
                                      LocalDate today) {
        String text = filter.text() == null ? "" : filter.text().trim();
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("today", today)
                .addValue("start", filter.period().start().atOffset(ZoneOffset.UTC))
                .addValue("end", filter.period().endExclusive().atOffset(ZoneOffset.UTC))
                .addValue("companyIds", scope.companyIds())
                .addValue("text", LikePattern.contains(text))
                .addValue("document", LikePattern.document(text))
                .addValue("size", slice.size())
                .addValue("offset", slice.offset());
        String history = "WITH history AS (" + sources(scope) + ") ";

        List<SalesHistory.Group> groups = jdbc.query(history + """
                SELECT channel, shipping, payment, count(*) AS quantity, COALESCE(sum(total), 0) AS amount,
                       count(*) FILTER (WHERE search ILIKE :text OR document LIKE :document) AS matches
                FROM history GROUP BY channel, shipping, payment
                """, params, (rs, i) -> new SalesHistory.Group(
                SalesHistory.Channel.valueOf(rs.getString("channel")),
                SalesHistory.Shipping.valueOf(rs.getString("shipping")),
                SalesHistory.Payment.valueOf(rs.getString("payment")),
                new Totals(rs.getLong("quantity"), rs.getBigDecimal("amount")),
                rs.getLong("matches")));

        List<SalesHistory.Row> rows = jdbc.query(history + "SELECT * FROM history WHERE " + conditions(filter, text, params)
                + " ORDER BY created_at DESC, id DESC LIMIT :size OFFSET :offset", params, (rs, i) -> new SalesHistory.Row(
                SalesHistory.Kind.valueOf(rs.getString("kind")),
                rs.getObject("id", UUID.class),
                SalesHistory.Channel.valueOf(rs.getString("channel")),
                SalesHistory.Shipping.valueOf(rs.getString("shipping")),
                SalesHistory.Payment.valueOf(rs.getString("payment")),
                rs.getObject("due_date", LocalDate.class),
                rs.getObject("budget_id", UUID.class),
                rs.getString("company_name"),
                rs.getString("company_code"),
                rs.getObject("event_id", UUID.class),
                rs.getString("event_name")));
        return new SalesHistory.Result(rows, groups);
    }

    private static String sources(SalesHistory.Scope scope) {
        boolean restricted = scope.companyIds() != null;
        List<String> sources = new ArrayList<>(List.of(ORDERS));
        if (scope.budgets()) {
            sources.add(BUDGETS + (!restricted ? "" : scope.includeUnassigned()
                    ? " AND (b.company_id IN (:companyIds) OR b.company_id IS NULL)" : " AND b.company_id IN (:companyIds)"));
        }
        if (scope.counterSales() || scope.eventSales()) {
            sources.add(POS_SALES
                    + (restricted ? " AND s.company_id IN (:companyIds)" : "")
                    + (scope.counterSales() ? "" : " AND e.id IS NOT NULL")
                    + (scope.eventSales() ? "" : " AND e.id IS NULL"));
        }
        return String.join(" UNION ALL ", sources);
    }

    private static String conditions(SalesHistory.Filter filter, String text, MapSqlParameterSource params) {
        List<String> conditions = new ArrayList<>(List.of("TRUE"));
        if (filter.channel() != null) {
            conditions.add("channel = :channel");
            params.addValue("channel", filter.channel().name());
        }
        if (filter.shipping() != null) {
            conditions.add("shipping = :shipping");
            params.addValue("shipping", filter.shipping().name());
        }
        if (filter.payment() != null) {
            conditions.add("payment = :payment");
            params.addValue("payment", filter.payment().name());
        }
        if (!text.isEmpty()) {
            conditions.add("(search ILIKE :text OR document LIKE :document)");
        }
        return String.join(" AND ", conditions);
    }
}
