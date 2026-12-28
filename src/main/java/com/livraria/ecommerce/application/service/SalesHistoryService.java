package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.domain.model.catalog.Promotion;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.company.Company;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory.Channel;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory.Kind;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory.Payment;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory.Shipping;
import com.livraria.ecommerce.domain.model.fiscal.FiscalInvoice;
import com.livraria.ecommerce.domain.model.pos.PosSale;
import com.livraria.ecommerce.domain.port.in.SalesHistoryUseCase;
import com.livraria.ecommerce.domain.port.out.CompanyRepositoryPort;
import com.livraria.ecommerce.domain.port.out.CorporateBudgetRepositoryPort;
import com.livraria.ecommerce.domain.port.out.FiscalRepositoryPort;
import com.livraria.ecommerce.domain.port.out.OrderRepositoryPort;
import com.livraria.ecommerce.domain.port.out.PosSaleRepositoryPort;
import com.livraria.ecommerce.domain.port.out.SalesHistoryPort;
import com.livraria.ecommerce.infrastructure.security.BranchAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class SalesHistoryService implements SalesHistoryUseCase {

    private static final Set<Shipping> PENDING_SHIPPING =
            EnumSet.of(Shipping.AGUARDANDO_ENVIO, Shipping.AGUARDANDO_APROVACAO, Shipping.APROVADO_A_FATURAR);
    private static final Set<Payment> PENDING_PAYMENT = EnumSet.of(Payment.PENDENTE, Payment.VENCIDO);

    private final SalesHistoryPort historyRepository;
    private final OrderRepositoryPort orderRepository;
    private final CorporateBudgetRepositoryPort budgetRepository;
    private final PosSaleRepositoryPort saleRepository;
    private final FiscalRepositoryPort fiscalRepository;
    private final CompanyRepositoryPort companyRepository;

    public SalesHistoryService(SalesHistoryPort historyRepository, OrderRepositoryPort orderRepository,
                               CorporateBudgetRepositoryPort budgetRepository, PosSaleRepositoryPort saleRepository,
                               FiscalRepositoryPort fiscalRepository, CompanyRepositoryPort companyRepository) {
        this.historyRepository = historyRepository;
        this.orderRepository = orderRepository;
        this.budgetRepository = budgetRepository;
        this.saleRepository = saleRepository;
        this.fiscalRepository = fiscalRepository;
        this.companyRepository = companyRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public SalesHistory.View search(UUID tenantId, Access access, SalesHistory.Filter filter, PageSlice slice) {
        SalesHistory.Result result = historyRepository.search(tenantId, scopeOf(tenantId, access), filter, slice, Promotion.today());
        List<SalesHistory.Row> rows = result.rows();

        List<UUID> orderIds = idsOf(rows, Kind.PEDIDO);
        Map<UUID, Order> orders = byId(orderRepository.findAllByIds(tenantId, orderIds), Order::getId);
        Map<UUID, PosSale> sales = byId(saleRepository.findAllByIds(tenantId, idsOf(rows, Kind.VENDA_PDV)), PosSale::getId);
        Map<UUID, CorporateBudget> budgets = !access.budgets() ? Map.of()
                : byId(budgetRepository.findAllByIds(tenantId, rows.stream().map(SalesHistory.Row::budgetId)
                        .filter(Objects::nonNull).toList()), CorporateBudget::getId);
        Map<UUID, FiscalInvoice> invoices = !access.invoices() ? Map.of()
                : byId(fiscalRepository.findActiveByOrderIds(tenantId, orderIds).stream()
                        .filter(invoice -> BranchAccess.allows(invoice.getCompanyId())).toList(), FiscalInvoice::getOrderId);

        List<SalesHistory.Entry> entries = rows.stream().map(row -> new SalesHistory.Entry(row,
                row.kind() == Kind.PEDIDO ? orders.get(row.id()) : null,
                row.budgetId() != null ? budgets.get(row.budgetId()) : null,
                row.kind() == Kind.VENDA_PDV ? sales.get(row.id()) : null,
                invoices.get(row.id()))).toList();
        return new SalesHistory.View(entries, matching(result.groups(), filter), summarize(result.groups()));
    }

    private SalesHistory.Scope scopeOf(UUID tenantId, Access access) {
        Collection<UUID> companyIds = BranchAccess.restrictedCompanyIds();
        return new SalesHistory.Scope(access.budgets(), access.counterSales(), access.eventSales(), companyIds,
                companyIds != null && headquartersId(tenantId).map(companyIds::contains).orElse(false));
    }

    private Optional<UUID> headquartersId(UUID tenantId) {
        List<Company> companies = companyRepository.findAllByTenantId(tenantId);
        return companies.stream().filter(Company::isHeadquarters).findFirst()
                .or(() -> companies.stream().findFirst())
                .map(Company::getId);
    }

    private static long matching(List<SalesHistory.Group> groups, SalesHistory.Filter filter) {
        return groups.stream()
                .filter(g -> filter.channel() == null || g.channel() == filter.channel())
                .filter(g -> filter.shipping() == null || g.shipping() == filter.shipping())
                .filter(g -> filter.payment() == null || g.payment() == filter.payment())
                .mapToLong(SalesHistory.Group::matches).sum();
    }

    private static SalesHistory.Summary summarize(List<SalesHistory.Group> groups) {
        long total = 0;
        long pendingShipping = 0;
        long pendingPayments = 0;
        BigDecimal paidRevenue = BigDecimal.ZERO;
        Map<Channel, Long> channelCounts = new EnumMap<>(Channel.class);
        for (Channel channel : Channel.values()) {
            channelCounts.put(channel, 0L);
        }
        for (SalesHistory.Group group : groups) {
            long count = group.totals().count();
            total += count;
            channelCounts.merge(group.channel(), count, Long::sum);
            if (PENDING_SHIPPING.contains(group.shipping())) {
                pendingShipping += count;
            }
            if (PENDING_PAYMENT.contains(group.payment())) {
                pendingPayments += count;
            }
            if (group.payment() == Payment.PAGO) {
                paidRevenue = paidRevenue.add(group.totals().amount());
            }
        }
        return new SalesHistory.Summary(total, channelCounts, pendingShipping, pendingPayments, paidRevenue);
    }

    private static List<UUID> idsOf(List<SalesHistory.Row> rows, Kind kind) {
        return rows.stream().filter(r -> r.kind() == kind).map(SalesHistory.Row::id).toList();
    }

    private static <T> Map<UUID, T> byId(List<T> items, Function<T, UUID> id) {
        return items.stream().collect(Collectors.toMap(id, Function.identity(), (older, newer) -> newer));
    }
}
