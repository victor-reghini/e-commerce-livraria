package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.dto.stock.FairEventDto;
import com.livraria.ecommerce.application.service.FairEventDayService;
import com.livraria.ecommerce.application.service.FairEventService;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.company.Company;
import com.livraria.ecommerce.domain.model.company.TaxRegime;
import com.livraria.ecommerce.domain.model.stock.FairEventStatus;
import com.livraria.ecommerce.domain.model.stock.StockMovement;
import com.livraria.ecommerce.domain.port.in.CompanyUseCase;
import com.livraria.ecommerce.domain.port.in.PosUseCase;
import com.livraria.ecommerce.domain.port.out.PosSaleRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockMovementRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockTransferRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CompanyJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventDeviationJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.StockItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCompanyRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventDeviationRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventFinancialEntryRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FairEventServiceTest {

    @Mock private SpringDataFairEventRepository eventRepository;
    @Mock private SpringDataFairEventProductRepository eventProductRepository;
    @Mock private SpringDataFairEventDeviationRepository deviationRepository;
    @Mock private SpringDataFairEventFinancialEntryRepository financialRepository;
    @Mock private SpringDataCompanyRepository companyRepository;
    @Mock private SpringDataSkuRepository skuRepository;
    @Mock private SpringDataProductRepository productRepository;
    @Mock private SpringDataStockItemRepository stockItemRepository;
    @Mock private StockRepositoryPort stockRepository;
    @Mock private StockMovementRepositoryPort movementRepository;
    @Mock private StockTransferRepositoryPort transferRepository;
    @Mock private PosSaleRepositoryPort saleRepository;
    @Mock private CompanyUseCase companyUseCase;
    @Mock private PosUseCase posUseCase;
    @Mock private FairEventDayService dayService;

    @InjectMocks
    private FairEventService fairEventService;

    private final UUID tenantId = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final UUID userId = UUID.randomUUID();
    private final UUID originCompanyId = UUID.randomUUID();
    private final UUID eventCompanyId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();
    private final UUID productId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Deve validar estoque disponível antes de criar unidade do evento")
    void shouldRejectCreateEventBeforeCreatingCompanyWhenStockIsInsufficient() {
        SkuJpaEntity sku = SkuJpaEntity.builder()
                .id(skuId).tenantId(tenantId).productId(productId)
                .skuCode("SKU-100").price(new BigDecimal("50.00"))
                .costPrice(new BigDecimal("20.00")).weightGrams(300).active(true)
                .build();

        when(companyRepository.existsByCodeIgnoreCaseAndTenantId("EVT-USP", tenantId)).thenReturn(false);
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(sku));
        when(stockRepository.getAvailableStock(tenantId, originCompanyId, skuId)).thenReturn(2);

        FairEventDto.CreateFairEventRequest req = new FairEventDto.CreateFairEventRequest(
                "EVT-USP", "Festa USP", "Stand 1",
                LocalDate.now(), LocalDate.now().plusDays(3), null, originCompanyId,
                List.of(new FairEventDto.EventProductItemInput(skuId, 11, new BigDecimal("40.00")))
        );

        BusinessException ex = assertThrows(BusinessException.class, () -> fairEventService.createEvent(req, userId));
        assertTrue(ex.getMessage().contains("Estoque disponível insuficiente"));
        verify(companyUseCase, never()).createCompany(any());
        verify(eventRepository, never()).save(any());
    }

    @Test
    @DisplayName("Deve atualizar status entre Preparação, Ativo e Fechamento e bloquear Finalizado direto")
    void shouldTransitionStatusesAndBlockDirectFinalize() {
        UUID eventId = UUID.randomUUID();
        FairEventJpaEntity ev = FairEventJpaEntity.builder()
                .id(eventId).tenantId(tenantId).companyId(eventCompanyId)
                .originCompanyId(originCompanyId).name("Bienal").status("PREPARACAO")
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();
        CompanyJpaEntity comp = CompanyJpaEntity.builder()
                .id(eventCompanyId).tenantId(tenantId).code("EVT-BIENAL").name("Bienal")
                .taxRegime(TaxRegime.SIMPLES_NACIONAL).active(true).headquarters(false)
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();

        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(ev));
        when(companyRepository.findById(eventCompanyId)).thenReturn(Optional.of(comp));
        when(companyRepository.findById(originCompanyId)).thenReturn(Optional.empty());
        when(eventProductRepository.findAllByEventId(eventId)).thenReturn(Collections.emptyList());
        when(deviationRepository.findAllByEventIdOrderByCreatedAtDesc(eventId)).thenReturn(Collections.emptyList());
        when(financialRepository.findAllByEventIdOrderByCreatedAtAsc(eventId)).thenReturn(Collections.emptyList());
        when(saleRepository.findAllByCompanyId(tenantId, eventCompanyId)).thenReturn(Collections.emptyList());
        when(stockItemRepository.findAllByTenantIdAndCompanyId(eq(tenantId), any())).thenReturn(Collections.emptyList());

        assertThrows(BusinessException.class, () -> fairEventService.updateStatus(eventId, FairEventStatus.FINALIZADO));

        FairEventDto.FairEventDetailResponse detail = fairEventService.updateStatus(eventId, FairEventStatus.ATIVO);
        assertEquals(FairEventStatus.ATIVO, detail.status());
    }

    @Test
    @DisplayName("Deve editar preço e acrescentar estoque de produto no evento")
    void shouldUpdateProductPriceAndAddStock() {
        UUID eventId = UUID.randomUUID();
        FairEventJpaEntity ev = FairEventJpaEntity.builder()
                .id(eventId).tenantId(tenantId).companyId(eventCompanyId)
                .originCompanyId(originCompanyId).name("Feira").status("ATIVO")
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();
        FairEventProductJpaEntity fp = FairEventProductJpaEntity.builder()
                .id(UUID.randomUUID()).tenantId(tenantId).eventId(eventId).skuId(skuId)
                .initialQuantity(5).returnedQuantity(0).eventPrice(new BigDecimal("40.00"))
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();
        SkuJpaEntity sku = SkuJpaEntity.builder()
                .id(skuId).tenantId(tenantId).productId(productId)
                .skuCode("SKU-100").price(new BigDecimal("50.00"))
                .costPrice(new BigDecimal("20.00")).weightGrams(300).active(true)
                .build();
        ProductJpaEntity prod = ProductJpaEntity.builder().id(productId).tenantId(tenantId).title("Livro Teste").build();
        CompanyJpaEntity comp = CompanyJpaEntity.builder()
                .id(eventCompanyId).tenantId(tenantId).code("EVT-FEIRA").name("Feira")
                .taxRegime(TaxRegime.SIMPLES_NACIONAL).active(true).headquarters(false)
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();

        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(ev));
        when(eventProductRepository.findByEventIdAndSkuId(eventId, skuId)).thenReturn(Optional.of(fp));
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(sku));
        when(stockRepository.getAvailableStock(tenantId, originCompanyId, skuId)).thenReturn(20);
        when(stockRepository.getPhysicalStock(tenantId, originCompanyId, skuId)).thenReturn(20);
        when(stockRepository.getPhysicalStock(tenantId, eventCompanyId, skuId)).thenReturn(5);
        when(companyRepository.findById(eventCompanyId)).thenReturn(Optional.of(comp));
        when(companyRepository.findById(originCompanyId)).thenReturn(Optional.empty());
        when(eventProductRepository.findAllByEventId(eventId)).thenReturn(List.of(fp));
        when(skuRepository.findAllByIdIn(anyList())).thenReturn(List.of(sku));
        when(productRepository.findById(productId)).thenReturn(Optional.of(prod));
        when(deviationRepository.findAllByEventIdOrderByCreatedAtDesc(eventId)).thenReturn(Collections.emptyList());
        when(financialRepository.findAllByEventIdOrderByCreatedAtAsc(eventId)).thenReturn(Collections.emptyList());
        when(saleRepository.findAllByCompanyId(tenantId, eventCompanyId)).thenReturn(Collections.emptyList());
        when(stockItemRepository.findAllByTenantIdAndCompanyId(eq(tenantId), any())).thenReturn(Collections.emptyList());

        FairEventDto.FairEventDetailResponse res = fairEventService.updateProduct(
                eventId, skuId, new FairEventDto.UpdateEventProductRequest(new BigDecimal("35.00"), 3, originCompanyId), userId
        );

        assertEquals(new BigDecimal("35.00"), fp.getEventPrice());
        assertEquals(8, fp.getInitialQuantity());
        verify(stockRepository).setStockQuantity(tenantId, originCompanyId, skuId, 17);
        verify(stockRepository).setStockQuantity(tenantId, eventCompanyId, skuId, 8);
        verify(movementRepository, times(2)).save(any(StockMovement.class));
        assertEquals(1, res.products().size());
    }

    @Test
    @DisplayName("Deve finalizar evento devolvendo saldo restante ao estoque principal e inativando unidade")
    void shouldFinalizeEventReturningRemainingStockAndDeactivatingCompany() {
        UUID eventId = UUID.randomUUID();
        FairEventJpaEntity ev = FairEventJpaEntity.builder()
                .id(eventId).tenantId(tenantId).companyId(eventCompanyId)
                .originCompanyId(originCompanyId).name("Feira Encerrada").status("FECHAMENTO")
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();
        FairEventProductJpaEntity fp = FairEventProductJpaEntity.builder()
                .id(UUID.randomUUID()).tenantId(tenantId).eventId(eventId).skuId(skuId)
                .initialQuantity(10).returnedQuantity(0).eventPrice(new BigDecimal("45.00"))
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();
        StockItemJpaEntity eventStockItem = StockItemJpaEntity.builder()
                .id(UUID.randomUUID()).tenantId(tenantId).companyId(eventCompanyId)
                .skuId(skuId).quantity(4).reservedQuantity(0).minThreshold(0)
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();
        CompanyJpaEntity comp = CompanyJpaEntity.builder()
                .id(eventCompanyId).tenantId(tenantId).code("EVT-END").name("Feira Encerrada")
                .taxRegime(TaxRegime.SIMPLES_NACIONAL).active(true).headquarters(false)
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();

        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(ev));
        when(stockItemRepository.findAllByTenantIdAndCompanyId(tenantId, eventCompanyId)).thenReturn(List.of(eventStockItem));
        when(stockItemRepository.findAllByTenantIdAndCompanyId(tenantId, originCompanyId)).thenReturn(Collections.emptyList());
        when(stockRepository.getPhysicalStock(tenantId, eventCompanyId, skuId)).thenReturn(4);
        when(stockRepository.getPhysicalStock(tenantId, originCompanyId, skuId)).thenReturn(12);
        when(eventProductRepository.findAllByEventId(eventId)).thenReturn(List.of(fp));
        when(financialRepository.findAllByEventIdOrderByCreatedAtAsc(eventId)).thenReturn(Collections.emptyList());
        when(saleRepository.findAllByCompanyId(tenantId, eventCompanyId)).thenReturn(Collections.emptyList());
        when(companyRepository.findById(eventCompanyId)).thenReturn(Optional.of(comp));
        when(companyRepository.findById(originCompanyId)).thenReturn(Optional.empty());
        when(skuRepository.findAllByIdIn(anyList())).thenReturn(Collections.emptyList());
        when(deviationRepository.findAllByEventIdOrderByCreatedAtDesc(eventId)).thenReturn(Collections.emptyList());

        FairEventDto.FairEventDetailResponse res = fairEventService.finalizeEvent(
                eventId, new FairEventDto.FinalizeFairEventRequest(originCompanyId), userId
        );

        assertEquals(FairEventStatus.FINALIZADO, res.status());
        assertEquals(4, fp.getReturnedQuantity());
        verify(stockRepository).setStockQuantity(tenantId, eventCompanyId, skuId, 0);
        verify(stockRepository).setStockQuantity(tenantId, originCompanyId, skuId, 16);
        verify(companyUseCase).toggleCompanyStatus(eventCompanyId, false);
    }

    @Test
    @DisplayName("Extravio desconta do saldo físico: o que está reservado continua na conta")
    void deviationKeepsReservedStock() {
        UUID eventId = UUID.randomUUID();
        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(FairEventJpaEntity.builder()
                .id(eventId).tenantId(tenantId).companyId(eventCompanyId).name("Feira").status("ATIVO").build()));
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(SkuJpaEntity.builder().id(skuId).skuCode("SKU-100").build()));
        when(stockRepository.getAvailableStock(tenantId, eventCompanyId, skuId)).thenReturn(7);
        when(stockRepository.getPhysicalStock(tenantId, eventCompanyId, skuId)).thenReturn(10);
        when(movementRepository.save(any())).thenThrow(new IllegalStateException("fim do trecho testado"));

        assertThrows(IllegalStateException.class, () -> fairEventService.addDeviation(
                eventId, new FairEventDto.CreateDeviationRequest(skuId, 2, "Sumiu"), userId));

        InOrder order = inOrder(eventRepository, stockRepository);
        order.verify(eventRepository).lockForChange(tenantId, eventId);
        order.verify(eventRepository).findByTenantIdAndId(tenantId, eventId);
        order.verify(stockRepository).lockStock(tenantId, List.of(eventCompanyId), List.of(skuId));
        order.verify(stockRepository).setStockQuantity(tenantId, eventCompanyId, skuId, 8);
    }

    private record EventChange(String name, boolean writesEventRow, BiConsumer<FairEventService, UUID> call) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<EventChange> eventChanges() {
        UUID any = UUID.randomUUID();
        FairEventDto.UpsertFinancialEntryRequest entry =
                new FairEventDto.UpsertFinancialEntryRequest("EXPENSE", null, "Taxa", BigDecimal.TEN, null);
        return Stream.of(
                new EventChange("updateEvent", true, (s, id) -> s.updateEvent(id, new FairEventDto.UpdateFairEventRequest("Feira", null, null, null, null))),
                new EventChange("updateStatus", true, (s, id) -> s.updateStatus(id, FairEventStatus.FECHAMENTO)),
                new EventChange("addProducts", false, (s, id) -> s.addProducts(id, new FairEventDto.AddEventProductsRequest(any, List.of()), any)),
                new EventChange("updateProduct", false, (s, id) -> s.updateProduct(id, any, new FairEventDto.UpdateEventProductRequest(null, 3, any), any)),
                new EventChange("removeProduct", false, (s, id) -> s.removeProduct(id, any, any)),
                new EventChange("addDeviation", false, (s, id) -> s.addDeviation(id, new FairEventDto.CreateDeviationRequest(any, 2, "Sumiu"), any)),
                new EventChange("deleteDeviation", false, (s, id) -> s.deleteDeviation(id, any, any)),
                new EventChange("createSale", false, (s, id) -> s.createSale(id, new FairEventDto.CreateEventSaleRequest(null, null, null, List.of(), List.of()), any)),
                new EventChange("updateSale", false, (s, id) -> s.updateSale(id, any, new FairEventDto.UpdateEventSaleRequest(null, null, null, List.of(), List.of()), any)),
                new EventChange("cancelSale", false, (s, id) -> s.cancelSale(id, any, null, any)),
                new EventChange("createFinancialEntry", false, (s, id) -> s.createFinancialEntry(id, entry)),
                new EventChange("updateFinancialEntry", false, (s, id) -> s.updateFinancialEntry(id, any, entry)),
                new EventChange("deleteFinancialEntry", false, (s, id) -> s.deleteFinancialEntry(id, any)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("eventChanges")
    @DisplayName("Alteração que esperou a finalização responde evento finalizado e não grava nada")
    void changeAfterFinalizationIsRejected(EventChange change) {
        UUID eventId = UUID.randomUUID();
        FairEventJpaEntity ev = activeEvent(eventId);
        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(ev));
        // Quem grava a linha do evento precisa da trava exclusiva desde o início; os outros não podem segurar as vendas
        when(change.writesEventRow() ? eventRepository.lockForClosing(tenantId, eventId) : eventRepository.lockForChange(tenantId, eventId))
                .thenAnswer(i -> {
                    ev.setStatus("FINALIZADO"); // a finalização terminou enquanto esta chamada esperava
                    return Optional.of(eventId);
                });

        BusinessException ex = assertThrows(BusinessException.class, () -> change.call().accept(fairEventService, eventId));

        assertTrue(ex.getMessage().contains("já foi finalizado"));
        verify(eventRepository, never()).save(any());
        verifyNoInteractions(stockRepository, movementRepository, deviationRepository, eventProductRepository,
                financialRepository, companyRepository, posUseCase);
    }

    @Test
    @DisplayName("Editar e cancelar venda reservam a venda antes do evento")
    void saleIsLockedBeforeEvent() {
        UUID eventId = UUID.randomUUID();
        UUID saleId = UUID.randomUUID();
        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(activeEvent(eventId)));

        assertThrows(EntityNotFoundException.class, () -> fairEventService.updateSale(eventId, saleId,
                new FairEventDto.UpdateEventSaleRequest(null, null, null, List.of(), List.of()), userId));
        assertThrows(EntityNotFoundException.class, () -> fairEventService.cancelSale(eventId, saleId, null, userId));

        InOrder order = inOrder(saleRepository, eventRepository);
        for (int i = 0; i < 2; i++) {
            order.verify(saleRepository).lock(tenantId, saleId);
            order.verify(eventRepository).lockForChange(tenantId, eventId);
            order.verify(eventRepository).findByTenantIdAndId(tenantId, eventId);
            order.verify(saleRepository).findById(saleId);
        }
    }

    @Test
    @DisplayName("Produto já vendido não sai do evento")
    void soldProductIsNotRemoved() {
        UUID eventId = UUID.randomUUID();
        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(FairEventJpaEntity.builder()
                .id(eventId).tenantId(tenantId).companyId(eventCompanyId).name("Feira").status("ATIVO").build()));
        when(eventProductRepository.findByEventIdAndSkuId(eventId, skuId)).thenReturn(Optional.of(new FairEventProductJpaEntity()));
        when(saleRepository.existsNotCancelledWithSku(tenantId, eventCompanyId, skuId)).thenReturn(true);

        assertThrows(BusinessException.class, () -> fairEventService.removeProduct(eventId, skuId, userId));
        verifyNoInteractions(stockRepository);
    }

    @Test
    @DisplayName("Estornar extravio reserva o evento, depois o registro e só então o estoque")
    void deleteDeviationLocksEventThenDeviationThenStock() {
        UUID eventId = UUID.randomUUID();
        FairEventDeviationJpaEntity dev = deviation(eventId);
        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(activeEvent(eventId)));
        when(companyRepository.findById(eventCompanyId)).thenReturn(Optional.of(CompanyJpaEntity.builder()
                .id(eventCompanyId).tenantId(tenantId).code("EVT-FEIRA").name("Feira").build()));
        when(deviationRepository.findByIdAndEventId(dev.getId(), eventId)).thenReturn(Optional.of(dev));
        when(stockRepository.getPhysicalStock(tenantId, eventCompanyId, skuId)).thenReturn(8);

        fairEventService.deleteDeviation(eventId, dev.getId(), userId);

        InOrder order = inOrder(eventRepository, deviationRepository, stockRepository);
        order.verify(eventRepository).lockForChange(tenantId, eventId);
        order.verify(eventRepository).findByTenantIdAndId(tenantId, eventId);
        order.verify(deviationRepository).lock(tenantId, dev.getId());
        order.verify(deviationRepository).findByIdAndEventId(dev.getId(), eventId);
        order.verify(stockRepository).lockStock(tenantId, List.of(eventCompanyId), List.of(skuId));
        order.verify(stockRepository).setStockQuantity(tenantId, eventCompanyId, skuId, 10);
        order.verify(deviationRepository).delete(dev);
    }

    @Test
    @DisplayName("Estorno repetido: o extravio apagado durante a espera responde não encontrado e não mexe no estoque")
    void repeatedDeleteDeviationAnswersNotFound() {
        UUID eventId = UUID.randomUUID();
        FairEventDeviationJpaEntity dev = deviation(eventId);
        AtomicReference<FairEventDeviationJpaEntity> row = new AtomicReference<>(dev);
        when(eventRepository.findByTenantIdAndId(tenantId, eventId)).thenReturn(Optional.of(activeEvent(eventId)));
        when(deviationRepository.findByIdAndEventId(dev.getId(), eventId)).thenAnswer(i -> Optional.ofNullable(row.get()));
        when(deviationRepository.lock(tenantId, dev.getId())).thenAnswer(i -> {
            row.set(null); // a outra chamada terminou enquanto esta esperava
            return Optional.empty();
        });

        EntityNotFoundException ex = assertThrows(EntityNotFoundException.class,
                () -> fairEventService.deleteDeviation(eventId, dev.getId(), userId));

        assertTrue(ex.getMessage().contains("Registro de extravio não encontrado"));
        verifyNoInteractions(stockRepository, movementRepository);
        verify(deviationRepository, never()).delete(any());
    }

    private FairEventJpaEntity activeEvent(UUID eventId) {
        return FairEventJpaEntity.builder()
                .id(eventId).tenantId(tenantId).companyId(eventCompanyId).name("Feira").status("ATIVO").build();
    }

    private FairEventDeviationJpaEntity deviation(UUID eventId) {
        return FairEventDeviationJpaEntity.builder()
                .id(UUID.randomUUID()).tenantId(tenantId).eventId(eventId).skuId(skuId)
                .quantity(2).description("Sumiu").createdAt(Instant.now()).build();
    }
}
