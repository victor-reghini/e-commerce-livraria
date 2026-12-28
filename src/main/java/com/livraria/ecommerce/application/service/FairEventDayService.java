package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.ClosingResponse;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.CloseDayRequest;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.DayDetailResponse;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.DayStatus;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.DaySummary;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.DaysOverviewResponse;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.ItemCount;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.ItemLine;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.PaymentCount;
import com.livraria.ecommerce.application.dto.stock.FairEventDayDto.PaymentLine;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.pos.NetPayments;
import com.livraria.ecommerce.domain.model.pos.PaymentMethod;
import com.livraria.ecommerce.domain.model.pos.SaleStatus;
import com.livraria.ecommerce.domain.model.stock.FairEventStatus;
import com.livraria.ecommerce.domain.model.user.User;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.out.UserRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.BundleItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventDayClosingJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataBundleItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventDayClosingRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPosSaleRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPosSaleRepository.ItemRow;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPosSaleRepository.PaymentRow;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPosSaleRepository.SaleRow;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockMovementRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockMovementRepository.SkuQuantity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.security.BranchAccess;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Fechamento do dia em eventos. Quem fecha um dia toma a trava exclusiva do evento; quem inclui, edita ou cancela
 * venda toma a compartilhada ({@link #requireDayOpen}). Assim nenhuma venda entra no meio de um fechamento e duas
 * pessoas não fecham o mesmo dia.
 */
@Service
@Transactional
public class FairEventDayService {

    /** "Dia" do evento é o dia de Brasília, qualquer que seja o fuso do servidor. */
    static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");

    private static final UUID DEFAULT_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Instant BEGINNING = Instant.EPOCH;
    private static final Instant END = Instant.parse("9999-01-01T00:00:00Z");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm").withZone(ZONE);
    /** Dias sem venda só aparecem na lista até esta idade; dias com venda ou fechamento aparecem sempre. */
    private static final int MAX_EMPTY_DAYS = 60;

    private final SpringDataFairEventRepository eventRepository;
    private final SpringDataFairEventDayClosingRepository closingRepository;
    private final SpringDataFairEventProductRepository eventProductRepository;
    private final SpringDataPosSaleRepository saleRepository;
    private final SpringDataStockMovementRepository movementRepository;
    private final SpringDataBundleItemRepository bundleItemRepository;
    private final SpringDataSkuRepository skuRepository;
    private final SpringDataProductRepository productRepository;
    private final UserRepositoryPort userRepository;
    private final AuditUseCase auditUseCase;
    private final ObjectMapper objectMapper;

    public FairEventDayService(SpringDataFairEventRepository eventRepository,
                               SpringDataFairEventDayClosingRepository closingRepository,
                               SpringDataFairEventProductRepository eventProductRepository,
                               SpringDataPosSaleRepository saleRepository,
                               SpringDataStockMovementRepository movementRepository,
                               SpringDataBundleItemRepository bundleItemRepository,
                               SpringDataSkuRepository skuRepository,
                               SpringDataProductRepository productRepository,
                               UserRepositoryPort userRepository,
                               AuditUseCase auditUseCase,
                               ObjectMapper objectMapper) {
        this.eventRepository = eventRepository;
        this.closingRepository = closingRepository;
        this.eventProductRepository = eventProductRepository;
        this.saleRepository = saleRepository;
        this.movementRepository = movementRepository;
        this.bundleItemRepository = bundleItemRepository;
        this.skuRepository = skuRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.auditUseCase = auditUseCase;
        this.objectMapper = objectMapper;
    }

    /**
     * Impede mexer em venda de um dia já conferido ou de um evento finalizado e devolve a hora a ser gravada numa venda
     * nova, lida só depois da trava, para que a venda não caia num dia fechado enquanto ela esperava. Filial que não é
     * evento passa direto.
     *
     * @param saleTime hora da venda existente; nulo para venda nova, que em evento finalizado só é barrada pela falta de saldo
     */
    // Sem marcar a transação: na sincronização offline, uma venda recusada não pode derrubar as outras do lote
    @Transactional(noRollbackFor = BusinessException.class)
    public Instant requireDayOpen(UUID tenantId, UUID companyId, Instant saleTime) {
        UUID eventId = eventRepository.lockForSale(tenantId, companyId).orElse(null);
        if (eventId != null && saleTime != null
                && eventRepository.existsByIdAndStatus(eventId, FairEventStatus.FINALIZADO.name())) {
            throw new BusinessException(FairEventService.EVENT_FINISHED);
        }
        Instant time = saleTime != null ? saleTime : Instant.now();
        LocalDate day = dayOf(time);
        if (eventId != null && closingRepository.existsByEventIdAndClosingDateAndReopenedAtIsNull(eventId, day)) {
            throw new BusinessException("O dia " + DAY.format(day) + " deste evento já foi conferido e fechado. "
                    + "Para incluir, editar ou cancelar vendas desse dia, peça a um gerente para reabri-lo.");
        }
        return time;
    }

    @Transactional(readOnly = true)
    public DaysOverviewResponse listDays(UUID eventId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = requireEvent(tenantId, eventId);

        List<SaleRow> sales = saleRepository.findSaleRows(tenantId, ev.getCompanyId(), BEGINNING, END);
        Map<LocalDate, List<SaleRow>> salesByDay = sales.stream()
                .filter(s -> !isCancelled(s))
                .collect(Collectors.groupingBy(s -> dayOf(s.getCreatedAt())));
        Map<LocalDate, List<FairEventDayClosingJpaEntity>> closingsByDay = closingRepository
                .findAllByEventIdOrderByClosedAtDesc(eventId).stream()
                .collect(Collectors.groupingBy(FairEventDayClosingJpaEntity::getClosingDate));

        TreeMap<LocalDate, DaySummary> days = new TreeMap<>(Comparator.reverseOrder());
        List<PaymentLine> closedLines = new ArrayList<>();
        List<LocalDate> pendingDays = new ArrayList<>();
        BigDecimal pendingTotal = zero();

        Set<LocalDate> dates = periodDays(ev);
        dates.addAll(salesByDay.keySet());
        dates.addAll(closingsByDay.keySet());
        for (LocalDate date : dates) {
            List<FairEventDayClosingJpaEntity> closings = closingsByDay.getOrDefault(date, List.of());
            FairEventDayClosingJpaEntity active = closings.stream()
                    .filter(c -> c.getReopenedAt() == null).findFirst().orElse(null);
            int timesReopened = closings.size() - (active != null ? 1 : 0);
            if (active != null) {
                closedLines.addAll(readPayments(active));
                days.put(date, new DaySummary(date, DayStatus.valueOf(active.getStatus()), active.getSalesCount(),
                        active.getExpectedTotal(), active.getCountedTotal(), active.getDifferenceTotal(),
                        active.getItemsWithDifference(), active.getClosedByName(), active.getClosedAt(), timesReopened));
                continue;
            }
            List<SaleRow> daySales = salesByDay.getOrDefault(date, List.of());
            BigDecimal total = daySales.stream().map(SaleRow::getTotal).reduce(zero(), BigDecimal::add);
            if (!daySales.isEmpty()) {
                pendingDays.add(date);
                pendingTotal = pendingTotal.add(total);
            }
            days.put(date, new DaySummary(date, DayStatus.ABERTO, daySales.size(), total, null, null, 0,
                    null, null, timesReopened));
        }
        Collections.sort(pendingDays);
        return new DaysOverviewResponse(List.copyOf(days.values()), sumByMethod(closedLines), pendingTotal, pendingDays);
    }

    @Transactional(readOnly = true)
    public DayDetailResponse getDay(UUID eventId, LocalDate date) {
        UUID tenantId = getTenantId();
        return dayDetail(tenantId, requireEvent(tenantId, eventId), date);
    }

    public DayDetailResponse closeDay(UUID eventId, LocalDate date, CloseDayRequest request, UUID userId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);
        if (date.isAfter(dayOf(Instant.now()))) {
            throw new BusinessException("Não é possível fechar um dia que ainda não chegou.");
        }
        closingRepository.findByEventIdAndClosingDateAndReopenedAtIsNull(eventId, date).ifPresent(c -> {
            throw new BusinessException("O dia " + DAY.format(date) + " já foi fechado por " + c.getClosedByName()
                    + " em " + TIME.format(c.getClosedAt()) + ".");
        });

        DayDetailResponse expected = liveDay(tenantId, ev, date, List.of());
        if (!expected.revision().equals(request.revision())) {
            throw new BusinessException("As vendas ou o estoque deste dia mudaram desde que a tela foi aberta. "
                    + "Atualize e confira os valores antes de fechar.");
        }

        List<PaymentLine> payments = countPayments(expected.payments(), request.payments());
        List<ItemLine> items = countItems(expected.items(), request.items() != null ? request.items() : List.of());
        BigDecimal countedTotal = payments.stream().map(PaymentLine::counted).reduce(zero(), BigDecimal::add);
        int itemsWithDifference = (int) items.stream()
                .filter(i -> i.difference() != null && i.difference() != 0).count();
        // Sobra numa forma e falta em outra se anulam no total, mas continuam sendo diferença
        boolean hasDifference = itemsWithDifference > 0
                || payments.stream().anyMatch(p -> p.difference().signum() != 0);
        String justification = trimToNull(request.justification());
        if (hasDifference && justification == null) {
            throw new BusinessException("Há diferença na conferência. Escreva a justificativa para fechar o dia.");
        }

        FairEventDayClosingJpaEntity closing = FairEventDayClosingJpaEntity.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .eventId(eventId)
                .closingDate(date)
                .status((hasDifference ? DayStatus.FECHADO_COM_DIFERENCA : DayStatus.FECHADO).name())
                .salesCount(expected.salesCount())
                .cancelledCount(expected.cancelledCount())
                .expectedTotal(expected.expectedTotal())
                .countedTotal(countedTotal)
                .differenceTotal(countedTotal.subtract(expected.expectedTotal()))
                .itemsWithDifference(itemsWithDifference)
                .paymentsJson(objectMapper.writeValueAsString(payments))
                .itemsJson(objectMapper.writeValueAsString(items))
                .justification(justification)
                .notes(trimToNull(request.notes()))
                .closedBy(userId)
                .closedByName(userName(userId))
                .closedAt(Instant.now())
                .build();
        closingRepository.saveAndFlush(closing);
        audit("EVENT_DAY_CLOSED", closing, ev, Map.of(
                "status", closing.getStatus(),
                "expectedTotal", closing.getExpectedTotal(),
                "countedTotal", countedTotal,
                "difference", closing.getDifferenceTotal(),
                "itemsWithDifference", itemsWithDifference,
                "justification", justification != null ? justification : ""));
        return dayDetail(tenantId, ev, date);
    }

    public DayDetailResponse reopenDay(UUID eventId, LocalDate date, String reason, UUID userId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);
        FairEventDayClosingJpaEntity closing = closingRepository
                .findByEventIdAndClosingDateAndReopenedAtIsNull(eventId, date)
                .orElseThrow(() -> new BusinessException("O dia " + DAY.format(date) + " não está fechado."));

        closing.setReopenedBy(userId);
        closing.setReopenedByName(userName(userId));
        closing.setReopenedAt(Instant.now());
        closing.setReopenReason(reason.trim());
        closingRepository.saveAndFlush(closing);
        audit("EVENT_DAY_REOPENED", closing, ev, Map.of("reason", closing.getReopenReason()));
        return dayDetail(tenantId, ev, date);
    }

    // --- Cálculo ---

    private DayDetailResponse dayDetail(UUID tenantId, FairEventJpaEntity ev, LocalDate date) {
        List<ClosingResponse> closings = closingRepository
                .findAllByEventIdAndClosingDateOrderByClosedAtDesc(ev.getId(), date).stream()
                .map(this::toResponse).toList();
        return closings.stream().filter(c -> c.reopenedAt() == null).findFirst()
                .map(c -> new DayDetailResponse(date, c.status(), c.salesCount(), c.cancelledCount(),
                        c.expectedTotal(), c.payments(), c.items(), null, closings))
                .orElseGet(() -> liveDay(tenantId, ev, date, closings));
    }

    private DayDetailResponse liveDay(UUID tenantId, FairEventJpaEntity ev, LocalDate date, List<ClosingResponse> closings) {
        Instant from = date.atStartOfDay(ZONE).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(ZONE).toInstant();
        List<SaleRow> sales = saleRepository.findSaleRows(tenantId, ev.getCompanyId(), from, to);
        List<SaleRow> valid = sales.stream().filter(s -> !isCancelled(s)).toList();
        BigDecimal total = valid.stream().map(SaleRow::getTotal).reduce(zero(), BigDecimal::add);
        List<PaymentLine> payments = expectedPayments(valid,
                saleRepository.findPaymentRows(tenantId, ev.getCompanyId(), from, to));
        List<ItemLine> items = expectedItems(tenantId, ev, from, to);

        String revision = UUID.nameUUIDFromBytes(
                (valid.size() + "|" + sales.size() + "|" + payments + items).getBytes(StandardCharsets.UTF_8)).toString();
        return new DayDetailResponse(date, DayStatus.ABERTO, valid.size(), sales.size() - valid.size(), total,
                payments, items, revision, closings);
    }

    private List<PaymentLine> expectedPayments(List<SaleRow> sales, List<PaymentRow> rows) {
        Map<UUID, Map<PaymentMethod, BigDecimal>> paidBySale = new HashMap<>();
        for (PaymentRow row : rows) {
            paidBySale.computeIfAbsent(row.getSaleId(), k -> new EnumMap<>(PaymentMethod.class))
                    .merge(PaymentMethod.valueOf(row.getPaymentMethod()), row.getAmount(), BigDecimal::add);
        }
        Map<PaymentMethod, BigDecimal> totals = new EnumMap<>(PaymentMethod.class);
        Map<PaymentMethod, Integer> counts = new EnumMap<>(PaymentMethod.class);
        for (SaleRow sale : sales) {
            NetPayments.of(sale.getTotal(), paidBySale.getOrDefault(sale.getId(), Map.of())).forEach((method, amount) -> {
                totals.merge(method, amount, BigDecimal::add);
                if (amount.signum() > 0) { // doação é lançada com pagamento de R$ 0,00
                    counts.merge(method, 1, Integer::sum);
                }
            });
        }
        return Arrays.stream(PaymentMethod.values())
                .map(m -> new PaymentLine(m, m.getLabel(), counts.getOrDefault(m, 0),
                        zero().add(totals.getOrDefault(m, BigDecimal.ZERO)), null, null))
                .toList();
    }

    private List<ItemLine> expectedItems(UUID tenantId, FairEventJpaEntity ev, Instant from, Instant to) {
        UUID companyId = ev.getCompanyId();
        Map<UUID, Integer> sold = new HashMap<>();
        Map<UUID, Integer> donated = new HashMap<>();
        Map<UUID, BigDecimal> amounts = new HashMap<>();
        for (ItemRow row : saleRepository.findSoldItemRows(tenantId, companyId, from, to)) {
            (row.getUnitPrice().signum() > 0 ? sold : donated).merge(row.getSkuId(), row.getQuantity(), Integer::sum);
            amounts.merge(row.getSkuId(), row.getSubtotal(), BigDecimal::add);
        }
        Map<UUID, Integer> stockOut = bySku(movementRepository.stockOutBySales(tenantId, companyId, from, to));
        Map<UUID, Integer> stock = bySku(movementRepository.stockAt(tenantId, companyId, to));
        Set<UUID> kits = bundleItemRepository.findAllByTenantId(tenantId).stream()
                .map(BundleItemJpaEntity::getBundleSkuId).collect(Collectors.toSet());

        Set<UUID> skuIds = new HashSet<>(amounts.keySet());
        stockOut.forEach((id, qty) -> { if (qty != 0) skuIds.add(id); });
        stock.forEach((id, qty) -> { if (qty != 0) skuIds.add(id); });
        eventProductRepository.findAllByEventId(ev.getId()).stream()
                .map(FairEventProductJpaEntity::getSkuId).filter(id -> !kits.contains(id)).forEach(skuIds::add);

        Map<UUID, SkuJpaEntity> skus = skuRepository.findAllById(skuIds).stream()
                .collect(Collectors.toMap(SkuJpaEntity::getId, s -> s));
        Map<UUID, String> titles = productRepository
                .findAllById(skus.values().stream().map(SkuJpaEntity::getProductId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(ProductJpaEntity::getId, ProductJpaEntity::getTitle));

        return skuIds.stream().map(id -> {
            SkuJpaEntity sku = skus.get(id);
            String code = sku != null ? sku.getSkuCode() : id.toString();
            return new ItemLine(id, code, sku != null ? titles.getOrDefault(sku.getProductId(), code) : code,
                    sold.getOrDefault(id, 0), donated.getOrDefault(id, 0), zero().add(amounts.getOrDefault(id, BigDecimal.ZERO)),
                    stockOut.getOrDefault(id, 0), kits.contains(id) ? null : stock.getOrDefault(id, 0), null, null);
        }).sorted(Comparator.comparing(ItemLine::title, String.CASE_INSENSITIVE_ORDER).thenComparing(ItemLine::skuCode)).toList();
    }

    private List<PaymentLine> countPayments(List<PaymentLine> expected, List<PaymentCount> counts) {
        Map<PaymentMethod, BigDecimal> counted = new EnumMap<>(PaymentMethod.class);
        counts.forEach(c -> counted.put(c.paymentMethod(), c.countedValue()));
        return expected.stream().map(line -> {
            BigDecimal value = counted.get(line.paymentMethod());
            if (value == null && line.expected().signum() != 0) {
                throw new BusinessException("Informe o valor contado em " + line.label() + ".");
            }
            value = value != null ? value.setScale(2) : zero();
            return new PaymentLine(line.paymentMethod(), line.label(), line.salesCount(), line.expected(), value,
                    value.subtract(line.expected()));
        }).toList();
    }

    private List<ItemLine> countItems(List<ItemLine> expected, List<ItemCount> counts) {
        Map<UUID, Integer> counted = new HashMap<>();
        counts.forEach(c -> counted.put(c.skuId(), c.countedQuantity()));
        List<ItemLine> lines = expected.stream().map(line -> {
            Integer quantity = line.expectedStock() != null ? counted.remove(line.skuId()) : null;
            return new ItemLine(line.skuId(), line.skuCode(), line.title(), line.soldQuantity(), line.donatedQuantity(),
                    line.salesAmount(), line.stockOut(), line.expectedStock(), quantity,
                    quantity != null ? quantity - line.expectedStock() : null);
        }).toList();
        if (!counted.isEmpty()) {
            throw new BusinessException("A contagem inclui item que não faz parte do estoque do evento, ou um kit (conte os livros do kit).");
        }
        return lines;
    }

    private List<PaymentLine> sumByMethod(List<PaymentLine> lines) {
        return Arrays.stream(PaymentMethod.values()).map(m -> {
            List<PaymentLine> same = lines.stream().filter(l -> l.paymentMethod() == m).toList();
            return new PaymentLine(m, m.getLabel(), same.stream().mapToInt(PaymentLine::salesCount).sum(),
                    sum(same.stream().map(PaymentLine::expected).toList()),
                    sum(same.stream().map(PaymentLine::counted).toList()),
                    sum(same.stream().map(PaymentLine::difference).toList()));
        }).toList();
    }

    // --- Apoio ---

    private Set<LocalDate> periodDays(FairEventJpaEntity ev) {
        LocalDate last = ev.getFinishedAt() != null ? dayOf(ev.getFinishedAt()) : dayOf(Instant.now());
        if (ev.getEndDate() != null && ev.getEndDate().isBefore(last)) {
            last = ev.getEndDate();
        }
        LocalDate first = last.minusDays(MAX_EMPTY_DAYS);
        if (ev.getStartDate() == null) {
            first = last;
        } else if (ev.getStartDate().isAfter(first)) {
            first = ev.getStartDate();
        }
        Set<LocalDate> days = new HashSet<>();
        for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
            days.add(d);
        }
        return days;
    }

    private FairEventJpaEntity requireEvent(UUID tenantId, UUID eventId) {
        FairEventJpaEntity ev = eventRepository.findByTenantIdAndId(tenantId, eventId)
                .orElseThrow(() -> new EntityNotFoundException("Evento não encontrado", eventId));
        BranchAccess.require(ev.getCompanyId());
        return ev;
    }

    /** Trava antes de carregar: o evento e os fechamentos lidos em seguida já refletem quem terminou antes. */
    private FairEventJpaEntity lockEditableEvent(UUID tenantId, UUID eventId) {
        eventRepository.lockForClosing(tenantId, eventId);
        FairEventJpaEntity ev = requireEvent(tenantId, eventId);
        if (FairEventStatus.FINALIZADO.name().equals(ev.getStatus())) {
            throw new BusinessException("Este evento já foi finalizado; as conferências diárias estão disponíveis só para consulta.");
        }
        return ev;
    }

    private ClosingResponse toResponse(FairEventDayClosingJpaEntity c) {
        return new ClosingResponse(c.getId(), c.getClosingDate(), DayStatus.valueOf(c.getStatus()), c.getSalesCount(),
                c.getCancelledCount(), c.getExpectedTotal(), c.getCountedTotal(), c.getDifferenceTotal(),
                c.getItemsWithDifference(), readPayments(c),
                objectMapper.readValue(c.getItemsJson(), new TypeReference<List<ItemLine>>() {}),
                c.getJustification(), c.getNotes(), c.getClosedByName(), c.getClosedAt(),
                c.getReopenedByName(), c.getReopenedAt(), c.getReopenReason());
    }

    private List<PaymentLine> readPayments(FairEventDayClosingJpaEntity c) {
        return objectMapper.readValue(c.getPaymentsJson(), new TypeReference<List<PaymentLine>>() {});
    }

    private void audit(String action, FairEventDayClosingJpaEntity closing, FairEventJpaEntity ev, Map<String, Object> details) {
        Map<String, Object> all = new HashMap<>(details);
        all.put("eventId", ev.getId().toString());
        all.put("eventName", ev.getName());
        all.put("day", closing.getClosingDate().toString());
        auditUseCase.recordEvent(action, "FAIR_EVENT_DAY", closing.getId().toString(), all);
    }

    private String userName(UUID userId) {
        return userRepository.findById(userId).map(User::getName).orElse("Usuário " + userId);
    }

    private static UUID getTenantId() {
        return TenantContext.getTenantId().orElse(DEFAULT_TENANT_ID);
    }

    static LocalDate dayOf(Instant instant) {
        return LocalDate.ofInstant(instant, ZONE);
    }

    private static boolean isCancelled(SaleRow sale) {
        return SaleStatus.CANCELADA.name().equals(sale.getStatus());
    }

    private static Map<UUID, Integer> bySku(List<SkuQuantity> rows) {
        return rows.stream().collect(Collectors.toMap(SkuQuantity::getSkuId, r -> Math.toIntExact(r.getQuantity())));
    }

    private static BigDecimal sum(Collection<BigDecimal> values) {
        return values.stream().reduce(zero(), BigDecimal::add);
    }

    private static BigDecimal zero() {
        return new BigDecimal("0.00");
    }

    private static String trimToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }
}
