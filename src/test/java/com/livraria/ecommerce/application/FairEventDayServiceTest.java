package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.dto.stock.FairEventDayDto;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.CloseDayRequest;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.DayDetailResponse;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.DayStatus;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.ItemCount;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.PaymentCount;
import com.livraria.ecommerce.application.service.FairEventDayService;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.pos.PaymentMethod;
import com.livraria.ecommerce.domain.model.user.UserRole;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.out.UserRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventDayClosingJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataBundleItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventDayClosingRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPosSaleRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockMovementRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.security.BranchAccessDeniedException;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FairEventDayServiceTest {

    @Mock private SpringDataFairEventRepository eventRepository;
    @Mock private SpringDataFairEventDayClosingRepository closingRepository;
    @Mock private SpringDataFairEventProductRepository eventProductRepository;
    @Mock private SpringDataPosSaleRepository saleRepository;
    @Mock private SpringDataStockMovementRepository movementRepository;
    @Mock private SpringDataBundleItemRepository bundleItemRepository;
    @Mock private SpringDataSkuRepository skuRepository;
    @Mock private SpringDataProductRepository productRepository;
    @Mock private UserRepositoryPort userRepository;
    @Mock private AuditUseCase auditUseCase;

    private FairEventDayService service;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();
    private final LocalDate day = LocalDate.of(2026, 10, 5);
    // 05/10/2026 no Brasil (UTC-3) vai das 03:00Z do dia 5 às 03:00Z do dia 6
    private final Instant dayStart = Instant.parse("2026-10-05T03:00:00Z");
    private final Instant dayEnd = Instant.parse("2026-10-06T03:00:00Z");
    private FairEventJpaEntity event;

    record Sale(UUID id, String status, BigDecimal total, Instant createdAt) implements SpringDataPosSaleRepository.SaleRow {
        public UUID getId() { return id; }
        public String getStatus() { return status; }
        public BigDecimal getTotal() { return total; }
        public Instant getCreatedAt() { return createdAt; }
    }

    record Payment(UUID saleId, String method, BigDecimal amount) implements SpringDataPosSaleRepository.PaymentRow {
        public UUID getSaleId() { return saleId; }
        public String getPaymentMethod() { return method; }
        public BigDecimal getAmount() { return amount; }
    }

    record Qty(UUID skuId, long quantity) implements SpringDataStockMovementRepository.SkuQuantity {
        public UUID getSkuId() { return skuId; }
        public long getQuantity() { return quantity; }
    }

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(tenantId);
        service = new FairEventDayService(eventRepository, closingRepository, eventProductRepository, saleRepository,
                movementRepository, bundleItemRepository, skuRepository, productRepository, userRepository, auditUseCase,
                JsonMapper.builder().build());
        event = FairEventJpaEntity.builder().id(eventId).tenantId(tenantId).companyId(companyId).name("Bienal")
                .status("ATIVO").startDate(day.minusDays(1)).endDate(day.plusDays(1)).build();
        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(event));
        when(eventRepository.lockForSale(tenantId, companyId)).thenReturn(Optional.of(eventId));

        // Dia com uma venda de R$ 80 (R$ 50 no PIX e nota de R$ 50, troco de R$ 20) e uma cancelada; 7 livros restantes
        Sale sale = new Sale(UUID.randomUUID(), "CONCLUIDA", new BigDecimal("80.00"), dayStart);
        Sale cancelled = new Sale(UUID.randomUUID(), "CANCELADA", new BigDecimal("999.00"), dayStart);
        when(saleRepository.findSaleRows(tenantId, companyId, dayStart, dayEnd)).thenReturn(List.of(sale, cancelled));
        when(saleRepository.findPaymentRows(tenantId, companyId, dayStart, dayEnd)).thenReturn(List.of(
                new Payment(sale.id(), "DINHEIRO", new BigDecimal("50.00")),
                new Payment(sale.id(), "PIX", new BigDecimal("50.00")),
                new Payment(cancelled.id(), "PIX", new BigDecimal("999.00"))));
        when(movementRepository.stockAt(tenantId, companyId, dayEnd)).thenReturn(List.of(new Qty(skuId, 7)));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    private CloseDayRequest request(String pix, String cash, Integer stock, String justification) {
        return new CloseDayRequest(service.getDay(eventId, day).revision(),
                List.of(new PaymentCount(PaymentMethod.PIX, new BigDecimal(pix)),
                        new PaymentCount(PaymentMethod.DINHEIRO, new BigDecimal(cash))),
                stock != null ? List.of(new ItemCount(skuId, stock)) : null, justification, null);
    }

    private FairEventDayClosingJpaEntity savedClosing() {
        ArgumentCaptor<FairEventDayClosingJpaEntity> saved = ArgumentCaptor.forClass(FairEventDayClosingJpaEntity.class);
        verify(closingRepository).saveAndFlush(saved.capture());
        return saved.getValue();
    }

    @Test
    void usaODiaDeBrasiliaEDescontaTrocoECanceladas() {
        DayDetailResponse detail = service.getDay(eventId, day);

        assertEquals(new BigDecimal("80.00"), detail.expectedTotal());
        assertEquals(1, detail.salesCount());
        assertEquals(1, detail.cancelledCount());
        assertEquals(new BigDecimal("30.00"), line(detail, PaymentMethod.DINHEIRO).expected());
        assertEquals(new BigDecimal("50.00"), line(detail, PaymentMethod.PIX).expected());
        assertEquals(7, detail.items().get(0).expectedStock());
    }

    @Test
    void doacaoNaoContaComoVendaNaFormaDePagamento() {
        Sale donation = new Sale(UUID.randomUUID(), "CONCLUIDA", BigDecimal.ZERO, dayStart);
        when(saleRepository.findSaleRows(tenantId, companyId, dayStart, dayEnd)).thenReturn(List.of(donation));
        when(saleRepository.findPaymentRows(tenantId, companyId, dayStart, dayEnd)).thenReturn(List.of(
                new Payment(donation.id(), "DINHEIRO", BigDecimal.ZERO)));

        DayDetailResponse detail = service.getDay(eventId, day);
        assertEquals(1, detail.salesCount());
        assertEquals(0, line(detail, PaymentMethod.DINHEIRO).salesCount());
    }

    private static FairEventDayDto.PaymentLine line(DayDetailResponse d, PaymentMethod m) {
        return d.payments().stream().filter(p -> p.paymentMethod() == m).findFirst().orElseThrow();
    }

    @Test
    void fechaSemDiferenca() {
        CloseDayRequest request = request("50.00", "30.00", 7, null);
        service.closeDay(eventId, day, request, userId);

        assertEquals("FECHADO", savedClosing().getStatus());
        verify(auditUseCase).recordEvent(eq("EVENT_DAY_CLOSED"), eq("FAIR_EVENT_DAY"), any(), any());
        InOrder order = inOrder(eventRepository, closingRepository);
        order.verify(eventRepository).lockForClosing(tenantId, eventId);
        order.verify(closingRepository).findByEventIdAndClosingDateAndReopenedAtIsNull(eventId, day);
    }

    @Test
    void diferencaQueSeAnulaNoTotalExigeJustificativa() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.closeDay(eventId, day, request("40.00", "40.00", null, "  "), userId));
        assertTrue(ex.getMessage().contains("justificativa"));
        verify(closingRepository, never()).saveAndFlush(any());

        service.closeDay(eventId, day, request("40.00", "40.00", null, "Lançado na forma errada"), userId);
        FairEventDayClosingJpaEntity saved = savedClosing();
        assertEquals("FECHADO_COM_DIFERENCA", saved.getStatus());
        assertEquals(0, saved.getDifferenceTotal().signum());
    }

    @Test
    void diferencaSoNoEstoqueTambemExigeJustificativa() {
        assertThrows(BusinessException.class,
                () -> service.closeDay(eventId, day, request("50.00", "30.00", 6, null), userId));
        service.closeDay(eventId, day, request("50.00", "30.00", 6, "Um livro sumiu"), userId);
        assertEquals(1, savedClosing().getItemsWithDifference());
    }

    @Test
    void recusaValorFaltandoTelaDesatualizadaDiaFuturoEDiaJaFechado() {
        String revision = service.getDay(eventId, day).revision();
        assertTrue(assertThrows(BusinessException.class, () -> service.closeDay(eventId, day,
                new CloseDayRequest(revision, List.of(), null, null, null), userId)).getMessage().contains("Informe o valor contado"));
        assertTrue(assertThrows(BusinessException.class, () -> service.closeDay(eventId, day,
                new CloseDayRequest("outra", List.of(), null, null, null), userId)).getMessage().contains("mudaram"));
        assertThrows(BusinessException.class, () -> service.closeDay(eventId, LocalDate.of(2999, 1, 1),
                new CloseDayRequest(revision, List.of(), null, null, null), userId));

        when(closingRepository.findByEventIdAndClosingDateAndReopenedAtIsNull(eventId, day)).thenReturn(Optional.of(
                FairEventDayClosingJpaEntity.builder().closedByName("Ana").closedAt(dayEnd).build()));
        assertTrue(assertThrows(BusinessException.class, () -> service.closeDay(eventId, day,
                new CloseDayRequest(revision, List.of(), null, null, null), userId)).getMessage().contains("já foi fechado por Ana"));
    }

    @Test
    void vendaDeDiaFechadoEhRecusadaPeloDiaDeBrasilia() {
        when(closingRepository.existsByEventIdAndClosingDateAndReopenedAtIsNull(eventId, day)).thenReturn(true);

        // 23h30 do dia 5 em Brasília já é dia 6 em UTC
        assertThrows(BusinessException.class,
                () -> service.requireDayOpen(tenantId, companyId, Instant.parse("2026-10-06T02:30:00Z")));
        assertDoesNotThrow(() -> service.requireDayOpen(tenantId, companyId, dayEnd));
        assertNotNull(service.requireDayOpen(tenantId, companyId, null));
    }

    @Test
    void vendaDeEventoFinalizadoNaoMudaEOStatusEhLidoDepoisDaTrava() {
        when(eventRepository.lockForSale(tenantId, companyId)).thenAnswer(i -> {
            // a finalização terminou enquanto o cancelamento esperava a trava
            when(eventRepository.existsByIdAndStatus(eventId, "FINALIZADO")).thenReturn(true);
            return Optional.of(eventId);
        });

        BusinessException ex = assertThrows(BusinessException.class, () -> service.requireDayOpen(tenantId, companyId, dayStart));

        assertTrue(ex.getMessage().contains("já foi finalizado"));
        assertNotNull(service.requireDayOpen(tenantId, companyId, null)); // venda nova: quem barra é a falta de saldo
    }

    @Test
    void balcaoDaLojaNaoTemTrava() {
        when(eventRepository.lockForSale(tenantId, companyId)).thenReturn(Optional.empty());
        service.requireDayOpen(tenantId, companyId, dayStart);
        verifyNoInteractions(closingRepository);
    }

    @Test
    void reaberturaGuardaQuemEPorQueNaAuditoria() {
        assertThrows(BusinessException.class, () -> service.reopenDay(eventId, day, "Engano", userId));

        FairEventDayClosingJpaEntity closing = FairEventDayClosingJpaEntity.builder().id(UUID.randomUUID())
                .eventId(eventId).closingDate(day).status("FECHADO").build();
        when(closingRepository.findByEventIdAndClosingDateAndReopenedAtIsNull(eventId, day)).thenReturn(Optional.of(closing));
        service.reopenDay(eventId, day, " Faltou uma venda ", userId);

        assertEquals("Faltou uma venda", closing.getReopenReason());
        assertEquals(userId, closing.getReopenedBy());
        assertNotNull(closing.getReopenedAt());
        verify(auditUseCase).recordEvent(eq("EVENT_DAY_REOPENED"), eq("FAIR_EVENT_DAY"), eq(closing.getId().toString()), any());
    }

    @Test
    void eventoFinalizadoSoPermiteConsulta() {
        event.setStatus("FINALIZADO");
        CloseDayRequest request = request("50.00", "30.00", null, null);
        assertThrows(BusinessException.class, () -> service.closeDay(eventId, day, request, userId));
        assertThrows(BusinessException.class, () -> service.reopenDay(eventId, day, "x", userId));
    }

    @Test
    void quemEhDeOutraFilialNaoAcessa() {
        UserPrincipal other = new UserPrincipal(userId, tenantId, "Caixa", "c@x.com", UserRole.ATTENDANT,
                Set.of("PDV_SELL"), Set.of(UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(other, null, other.getAuthorities()));
        assertThrows(BranchAccessDeniedException.class, () -> service.listDays(eventId));
        assertThrows(BranchAccessDeniedException.class, () -> service.getDay(eventId, day));
        assertThrows(BranchAccessDeniedException.class, () -> service.reopenDay(eventId, day, "x", userId));
    }

    @Test
    void listaApontaDiasComVendaAindaNaoConferidos() {
        when(saleRepository.findSaleRows(eq(tenantId), eq(companyId), eq(Instant.EPOCH), any())).thenReturn(List.of(
                new Sale(UUID.randomUUID(), "CONCLUIDA", new BigDecimal("10.00"), dayStart.minusSeconds(1)),
                new Sale(UUID.randomUUID(), "CONCLUIDA", new BigDecimal("80.00"), dayStart)));
        when(closingRepository.findAllByEventIdOrderByClosedAtDesc(eventId)).thenReturn(List.of(
                FairEventDayClosingJpaEntity.builder().closingDate(day).status("FECHADO").salesCount(1)
                        .expectedTotal(new BigDecimal("80.00")).countedTotal(new BigDecimal("80.00"))
                        .differenceTotal(new BigDecimal("0.00")).paymentsJson("""
                                [{"paymentMethod":"PIX","label":"PIX","salesCount":1,"expected":80.00,"counted":80.00,"difference":0.00}]""")
                        .itemsJson("[]").build()));

        FairEventDayDto.DaysOverviewResponse overview = service.listDays(eventId);

        assertEquals(List.of(day.minusDays(1)), overview.pendingDays());
        assertEquals(new BigDecimal("10.00"), overview.pendingTotal());
        assertEquals(DayStatus.FECHADO, overview.days().stream().filter(d -> d.date().equals(day)).findFirst().orElseThrow().status());
        assertEquals(new BigDecimal("80.00"), overview.closedTotals().stream()
                .filter(p -> p.paymentMethod() == PaymentMethod.PIX).findFirst().orElseThrow().counted());
    }
}
