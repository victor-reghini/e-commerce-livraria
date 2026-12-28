package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.service.SalesHistoryService;
import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.common.Totals;
import com.livraria.ecommerce.domain.model.company.Company;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory.Channel;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory.Kind;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory.Payment;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory.Shipping;
import com.livraria.ecommerce.domain.model.fiscal.FiscalInvoice;
import com.livraria.ecommerce.domain.model.user.UserRole;
import com.livraria.ecommerce.domain.port.in.SalesHistoryUseCase.Access;
import com.livraria.ecommerce.domain.port.out.CompanyRepositoryPort;
import com.livraria.ecommerce.domain.port.out.CorporateBudgetRepositoryPort;
import com.livraria.ecommerce.domain.port.out.FiscalRepositoryPort;
import com.livraria.ecommerce.domain.port.out.OrderRepositoryPort;
import com.livraria.ecommerce.domain.port.out.PosSaleRepositoryPort;
import com.livraria.ecommerce.domain.port.out.SalesHistoryPort;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SalesHistoryServiceTest {

    private static final Access ALL = new Access(true, true, true, true);
    private static final PageSlice SLICE = new PageSlice(0, 20);

    @Mock private SalesHistoryPort historyRepository;
    @Mock private OrderRepositoryPort orderRepository;
    @Mock private CorporateBudgetRepositoryPort budgetRepository;
    @Mock private PosSaleRepositoryPort saleRepository;
    @Mock private FiscalRepositoryPort fiscalRepository;
    @Mock private CompanyRepositoryPort companyRepository;
    @InjectMocks private SalesHistoryService service;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID branchId = UUID.randomUUID();

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Resumo soma o período inteiro; o total da lista respeita os filtros")
    void summarizesWholePeriod() {
        returning(List.of(),
                group(Channel.ONLINE, Shipping.AGUARDANDO_ENVIO, Payment.PAGO, 3, "30.00", 2),
                group(Channel.ONLINE, Shipping.AGUARDANDO_ENVIO, Payment.VENCIDO, 4, "40.00", 1),
                group(Channel.BALCAO, Shipping.RETIRADO_BALCAO, Payment.PAGO, 500, "5000.00", 5),
                group(Channel.REPRESENTANTE_COMERCIAL, Shipping.APROVADO_A_FATURAR, Payment.AGUARDANDO_FATURAMENTO, 2, "20.00", 0));

        SalesHistory.View view = service.search(tenantId, ALL, filter(Channel.ONLINE), SLICE);

        assertThat(view.totalItems()).isEqualTo(3);
        assertThat(view.summary().total()).isEqualTo(509);
        assertThat(view.summary().channelCounts()).containsEntry(Channel.ONLINE, 7L).containsEntry(Channel.BALCAO, 500L)
                .containsEntry(Channel.EVENTO_FEIRA, 0L);
        assertThat(view.summary().pendingShipping()).isEqualTo(9);
        assertThat(view.summary().pendingPayments()).isEqualTo(4);
        assertThat(view.summary().paidRevenue()).isEqualByComparingTo("5030.00");
    }

    @Test
    @DisplayName("Sem permissão de orçamento e fiscal, a lista não busca orçamentos nem notas")
    void skipsWhatUserCannotSee() {
        UUID orderId = UUID.randomUUID();
        returning(List.of(row(orderId, UUID.randomUUID())));
        orderExists(orderId);

        SalesHistory.View view = service.search(tenantId, new Access(false, true, true, false), filter(null), SLICE);

        assertThat(view.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.order().getId()).isEqualTo(orderId);
            assertThat(entry.budget()).isNull();
            assertThat(entry.invoice()).isNull();
        });
        verifyNoInteractions(budgetRepository, fiscalRepository);
    }

    @Test
    @DisplayName("Usuário limitado consulta só as suas filiais e não vê nota de outra")
    void restrictsToUserBranches() {
        UserPrincipal manager = new UserPrincipal(UUID.randomUUID(), tenantId, "Gerente", "g@x.com", UserRole.STORE_MANAGER,
                Set.of(), Set.of(branchId));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(manager, null, manager.getAuthorities()));
        Company headquarters = mock(Company.class);
        when(headquarters.isHeadquarters()).thenReturn(true);
        when(headquarters.getId()).thenReturn(UUID.randomUUID());
        when(companyRepository.findAllByTenantId(tenantId)).thenReturn(List.of(headquarters));
        UUID own = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        returning(List.of(row(own, null), row(other, null)));
        orderExists(own, other);
        when(fiscalRepository.findActiveByOrderIds(tenantId, List.of(own, other)))
                .thenReturn(List.of(invoice(own, branchId), invoice(other, UUID.randomUUID())));

        SalesHistory.View view = service.search(tenantId, ALL, filter(null), SLICE);

        ArgumentCaptor<SalesHistory.Scope> scope = ArgumentCaptor.forClass(SalesHistory.Scope.class);
        verify(historyRepository).search(eq(tenantId), scope.capture(), any(), any(), any());
        assertThat(scope.getValue().companyIds()).containsExactly(branchId);
        assertThat(scope.getValue().includeUnassigned()).isFalse();
        assertThat(view.entries().get(0).invoice()).isNotNull();
        assertThat(view.entries().get(1).invoice()).isNull();
    }

    private void returning(List<SalesHistory.Row> rows, SalesHistory.Group... groups) {
        when(historyRepository.search(eq(tenantId), any(), any(), eq(SLICE), any()))
                .thenReturn(new SalesHistory.Result(rows, List.of(groups)));
    }

    private void orderExists(UUID... ids) {
        List<Order> orders = Arrays.stream(ids).map(id -> {
            Order order = mock(Order.class);
            when(order.getId()).thenReturn(id);
            return order;
        }).toList();
        when(orderRepository.findAllByIds(tenantId, List.of(ids))).thenReturn(orders);
    }

    private FiscalInvoice invoice(UUID orderId, UUID companyId) {
        return FiscalInvoice.createForOrder(tenantId, companyId, orderId, 1, 1L, "chave", BigDecimal.TEN, BigDecimal.ZERO, "VENDA");
    }

    private static SalesHistory.Row row(UUID orderId, UUID budgetId) {
        return new SalesHistory.Row(Kind.PEDIDO, orderId, Channel.ONLINE, Shipping.AGUARDANDO_ENVIO, Payment.PAGO, null,
                budgetId, null, null, null, null);
    }

    private static SalesHistory.Filter filter(Channel channel) {
        return new SalesHistory.Filter(new DateRange(null, null), channel, null, null, null);
    }

    private static SalesHistory.Group group(Channel channel, Shipping shipping, Payment payment, long count, String amount,
                                            long matches) {
        return new SalesHistory.Group(channel, shipping, payment, new Totals(count, new BigDecimal(amount)), matches);
    }
}
