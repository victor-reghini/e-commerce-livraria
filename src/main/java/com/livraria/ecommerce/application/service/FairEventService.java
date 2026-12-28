package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.application.dto.pos.PosDto;
import com.livraria.ecommerce.application.dto.stock.FairEventDto;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.company.Company;
import com.livraria.ecommerce.domain.model.company.TaxRegime;
import com.livraria.ecommerce.domain.model.pos.NetPayments;
import com.livraria.ecommerce.domain.model.pos.PaymentMethod;
import com.livraria.ecommerce.domain.model.pos.PosSale;
import com.livraria.ecommerce.domain.model.pos.PosSaleItem;
import com.livraria.ecommerce.domain.model.pos.PosSalePayment;
import com.livraria.ecommerce.domain.model.pos.SaleStatus;
import com.livraria.ecommerce.domain.model.stock.FairEventStatus;
import com.livraria.ecommerce.domain.model.stock.MovementType;
import com.livraria.ecommerce.domain.model.stock.StockMovement;
import com.livraria.ecommerce.domain.model.stock.StockTransfer;
import com.livraria.ecommerce.domain.model.stock.StockTransferItem;
import com.livraria.ecommerce.domain.model.stock.TransferStatus;
import com.livraria.ecommerce.domain.model.stock.TransferType;
import com.livraria.ecommerce.domain.port.in.CompanyUseCase;
import com.livraria.ecommerce.domain.port.in.PosUseCase;
import com.livraria.ecommerce.domain.port.out.PosSaleRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockMovementRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockTransferRepositoryPort;
import com.livraria.ecommerce.domain.port.out.UserRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.BundleItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CompanyJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventDeviationJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventFinancialEntryJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.StockItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataBundleItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCompanyRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventDeviationRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventFinancialEntryRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.security.BranchAccess;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Collator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class FairEventService {

    private static final UUID DEFAULT_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final String EVENT_FINISHED = "Este evento já foi finalizado e está bloqueado apenas para leitura e relatório.";
    private static final Collator PT_BR_COLLATOR = Collator.getInstance(new Locale("pt", "BR"));

    static {
        PT_BR_COLLATOR.setStrength(Collator.PRIMARY);
    }

    private final SpringDataFairEventRepository eventRepository;
    private final SpringDataFairEventProductRepository eventProductRepository;
    private final SpringDataFairEventDeviationRepository deviationRepository;
    private final SpringDataFairEventFinancialEntryRepository financialRepository;
    private final SpringDataCompanyRepository companyRepository;
    private final SpringDataSkuRepository skuRepository;
    private final SpringDataProductRepository productRepository;
    private final SpringDataStockItemRepository stockItemRepository;
    private final StockRepositoryPort stockRepository;
    private final StockMovementRepositoryPort movementRepository;
    private final StockTransferRepositoryPort transferRepository;
    private final PosSaleRepositoryPort saleRepository;
    private final CompanyUseCase companyUseCase;
    private final PosUseCase posUseCase;
    private final UserRepositoryPort userRepository;
    private final FairEventDayService dayService;

    @Autowired(required = false)
    private SpringDataBundleItemRepository bundleItemRepository;

    public FairEventService(SpringDataFairEventRepository eventRepository,
                            SpringDataFairEventProductRepository eventProductRepository,
                            SpringDataFairEventDeviationRepository deviationRepository,
                            SpringDataFairEventFinancialEntryRepository financialRepository,
                            SpringDataCompanyRepository companyRepository,
                            SpringDataSkuRepository skuRepository,
                            SpringDataProductRepository productRepository,
                            SpringDataStockItemRepository stockItemRepository,
                            StockRepositoryPort stockRepository,
                            StockMovementRepositoryPort movementRepository,
                            StockTransferRepositoryPort transferRepository,
                            PosSaleRepositoryPort saleRepository,
                            CompanyUseCase companyUseCase,
                            PosUseCase posUseCase,
                            UserRepositoryPort userRepository,
                            FairEventDayService dayService) {
        this.eventRepository = eventRepository;
        this.eventProductRepository = eventProductRepository;
        this.deviationRepository = deviationRepository;
        this.financialRepository = financialRepository;
        this.companyRepository = companyRepository;
        this.skuRepository = skuRepository;
        this.productRepository = productRepository;
        this.stockItemRepository = stockItemRepository;
        this.stockRepository = stockRepository;
        this.movementRepository = movementRepository;
        this.transferRepository = transferRepository;
        this.saleRepository = saleRepository;
        this.companyUseCase = companyUseCase;
        this.posUseCase = posUseCase;
        this.userRepository = userRepository;
        this.dayService = dayService;
    }

    private UUID getTenantId() {
        return TenantContext.getTenantId().orElse(DEFAULT_TENANT_ID);
    }

    public List<FairEventDto.FairEventSummaryResponse> listEvents() {
        UUID tenantId = getTenantId();
        bootstrapLegacyEventCompanies(tenantId);

        List<FairEventJpaEntity> events = eventRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId);
        Map<UUID, CompanyJpaEntity> companiesById = new HashMap<>();
        companyRepository.findAllByTenantId(tenantId).forEach(c -> companiesById.put(c.getId(), c));

        List<FairEventDto.FairEventSummaryResponse> summaries = new ArrayList<>();
        for (FairEventJpaEntity ev : events) {
            CompanyJpaEntity company = companiesById.get(ev.getCompanyId());
            if (company == null || !BranchAccess.allows(ev.getCompanyId())) continue;
            CompanyJpaEntity origin = ev.getOriginCompanyId() != null ? companiesById.get(ev.getOriginCompanyId()) : null;
            summaries.add(buildSummary(tenantId, ev, company, origin));
        }
        return summaries;
    }

    public FairEventDto.FairEventDetailResponse getEventDetail(UUID eventId) {
        UUID tenantId = getTenantId();
        return detailOf(tenantId, requireEvent(tenantId, eventId));
    }

    private FairEventDto.FairEventDetailResponse detailOf(UUID tenantId, FairEventJpaEntity ev) {
        CompanyJpaEntity company = companyRepository.findById(ev.getCompanyId())
                .orElseThrow(() -> new EntityNotFoundException("Unidade de estoque do evento não encontrada", ev.getCompanyId()));
        CompanyJpaEntity origin = ev.getOriginCompanyId() != null
                ? companyRepository.findById(ev.getOriginCompanyId()).orElse(null)
                : null;
        return buildDetail(tenantId, ev, company, origin);
    }

    public FairEventDto.FairEventDetailResponse createEvent(FairEventDto.CreateFairEventRequest request, UUID userId) {
        UUID tenantId = getTenantId();
        String code = request.code().trim().toUpperCase();

        if (companyRepository.existsByCodeIgnoreCaseAndTenantId(code, tenantId)) {
            throw new BusinessException("Já existe um evento ou unidade cadastrada com o código: " + code);
        }

        UUID originCompanyId = resolveOriginCompanyId(tenantId, request.originCompanyId());
        List<FairEventDto.EventProductItemInput> items = request.items() != null ? request.items() : List.of();

        // Pre-validate every SKU & stock before creating the Company or Event (prevents orphan records)
        Map<UUID, SkuJpaEntity> skuById = new HashMap<>();
        Map<UUID, Integer> requestedBySku = new LinkedHashMap<>();
        Map<UUID, BigDecimal> priceBySku = new HashMap<>();
        for (FairEventDto.EventProductItemInput item : items) {
            SkuJpaEntity sku = skuRepository.findById(item.skuId())
                    .orElseThrow(() -> new EntityNotFoundException("SKU não encontrado", item.skuId()));
            skuById.put(sku.getId(), sku);
            requestedBySku.merge(sku.getId(), item.quantity(), Integer::sum);
            BigDecimal eventPrice = (item.eventPrice() != null && item.eventPrice().compareTo(BigDecimal.ZERO) >= 0)
                    ? item.eventPrice()
                    : sku.getPrice();
            priceBySku.put(sku.getId(), eventPrice);
        }

        Map<UUID, Integer> physicalOriginDemand = new LinkedHashMap<>();
        Map<UUID, String> sourceCodeByPhysical = new HashMap<>();
        for (Map.Entry<UUID, Integer> entry : requestedBySku.entrySet()) {
            SkuJpaEntity sourceSku = skuById.get(entry.getKey());
            for (Map.Entry<UUID, Integer> exp : expandBundleStock(entry.getKey(), entry.getValue()).entrySet()) {
                physicalOriginDemand.merge(exp.getKey(), exp.getValue(), Integer::sum);
                sourceCodeByPhysical.putIfAbsent(exp.getKey(), sourceSku.getSkuCode());
            }
        }

        if (!physicalOriginDemand.isEmpty()) {
            if (originCompanyId == null) {
                throw new BusinessException("Selecione o estoque principal de origem para separar os produtos.");
            }
            BranchAccess.require(originCompanyId);
            stockRepository.lockStock(tenantId, List.of(originCompanyId), physicalOriginDemand.keySet());
            for (Map.Entry<UUID, Integer> entry : physicalOriginDemand.entrySet()) {
                int available = stockRepository.getAvailableStock(tenantId, originCompanyId, entry.getKey());
                if (available < entry.getValue()) {
                    String missingSkuCode = sourceCodeByPhysical.getOrDefault(entry.getKey(), entry.getKey().toString());
                    throw new BusinessException("Estoque disponível insuficiente para o SKU '" + missingSkuCode
                            + "'. Disponível: " + available + ", Solicitado: " + entry.getValue());
                }
            }
        }

        String location = request.location() != null ? request.location().trim() : null;
        Company createdCompany = companyUseCase.createCompany(new CompanyUseCase.CreateCompanyCommand(
                tenantId,
                code,
                request.name().trim(),
                (location != null && !location.isBlank()) ? location : request.name().trim(),
                "",
                null,
                null,
                TaxRegime.SIMPLES_NACIONAL,
                false,
                null
        ));

        Instant now = Instant.now();
        FairEventJpaEntity ev = FairEventJpaEntity.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .companyId(createdCompany.getId())
                .originCompanyId(originCompanyId)
                .name(request.name().trim())
                .location(location)
                .startDate(request.startDate())
                .endDate(request.endDate())
                .notes(request.notes() != null ? request.notes().trim() : null)
                .status(FairEventStatus.PREPARACAO.name())
                .createdAt(now)
                .updatedAt(now)
                .build();
        eventRepository.save(ev);

        for (Map.Entry<UUID, Integer> entry : requestedBySku.entrySet()) {
            UUID skuId = entry.getKey();
            int qty = entry.getValue();
            for (Map.Entry<UUID, Integer> exp : expandBundleStock(skuId, qty).entrySet()) {
                movePhysicalStock(tenantId, originCompanyId, createdCompany.getId(), exp.getKey(), exp.getValue(),
                        ev.getId(), "Separação inicial para evento " + ev.getName(), userId);
            }

            eventProductRepository.save(FairEventProductJpaEntity.builder()
                    .id(UUID.randomUUID())
                    .tenantId(tenantId)
                    .eventId(ev.getId())
                    .skuId(skuId)
                    .initialQuantity(qty)
                    .returnedQuantity(0)
                    .eventPrice(priceBySku.get(skuId))
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
        }

        // Quem é limitado a algumas filiais passa a operar o evento que criou
        UserPrincipal creator = BranchAccess.restrictedUser();
        if (creator != null) {
            companyRepository.flush(); // a unidade precisa existir no banco antes do vínculo (JDBC)
            userRepository.addUserCompany(creator.getId(), tenantId, createdCompany.getId());
        }
        return detailOf(tenantId, ev);
    }

    public FairEventDto.FairEventDetailResponse updateEvent(UUID eventId, FairEventDto.UpdateFairEventRequest request) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEventForUpdate(tenantId, eventId);

        ev.setName(request.name().trim());
        ev.setLocation(request.location() != null ? request.location().trim() : null);
        ev.setStartDate(request.startDate());
        ev.setEndDate(request.endDate());
        ev.setNotes(request.notes() != null ? request.notes().trim() : null);
        ev.setUpdatedAt(Instant.now());
        eventRepository.save(ev);

        CompanyJpaEntity company = companyRepository.findById(ev.getCompanyId()).orElse(null);
        if (company != null) {
            company.setName(ev.getName());
            if (ev.getLocation() != null && !ev.getLocation().isBlank()) {
                company.setTradeName(ev.getLocation());
            }
            company.setUpdatedAt(Instant.now());
            companyRepository.save(company);
        }

        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse updateStatus(UUID eventId, FairEventStatus targetStatus) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEventForUpdate(tenantId, eventId);

        if (targetStatus == FairEventStatus.FINALIZADO) {
            throw new BusinessException("Para finalizar o evento em definitivo, utilize a ação de Finalização / Devolução de Estoque.");
        }

        ev.setStatus(targetStatus.name());
        ev.setUpdatedAt(Instant.now());
        eventRepository.save(ev);

        if (targetStatus == FairEventStatus.FECHAMENTO) {
            syncPaymentIncomeEntries(tenantId, ev, false);
        }

        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse addProducts(UUID eventId, FairEventDto.AddEventProductsRequest request, UUID userId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);
        if (FairEventStatus.FECHAMENTO.name().equals(ev.getStatus())) {
            throw new BusinessException("Eventos em fechamento não permitem adicionar novos produtos; retorne para Ativo ou Preparação caso precise repor estoque.");
        }

        UUID originCompanyId = resolveOriginCompanyId(tenantId, request.originCompanyId() != null ? request.originCompanyId() : ev.getOriginCompanyId());
        if (originCompanyId == null) {
            throw new BusinessException("Selecione a unidade de estoque de origem.");
        }
        BranchAccess.require(originCompanyId);

        List<FairEventDto.EventProductItemInput> items = request.items();
        Map<UUID, SkuJpaEntity> skuById = new HashMap<>();
        Map<UUID, Integer> requestedBySku = new LinkedHashMap<>();
        Map<UUID, BigDecimal> priceBySku = new HashMap<>();

        for (FairEventDto.EventProductItemInput item : items) {
            SkuJpaEntity sku = skuRepository.findById(item.skuId())
                    .orElseThrow(() -> new EntityNotFoundException("SKU não encontrado", item.skuId()));
            skuById.put(sku.getId(), sku);
            requestedBySku.merge(sku.getId(), item.quantity(), Integer::sum);
            BigDecimal eventPrice = (item.eventPrice() != null && item.eventPrice().compareTo(BigDecimal.ZERO) >= 0)
                    ? item.eventPrice()
                    : sku.getPrice();
            priceBySku.put(sku.getId(), eventPrice);
        }

        Map<UUID, Integer> physicalAddDemand = new LinkedHashMap<>();
        Map<UUID, String> sourceCodeByPhysical = new HashMap<>();
        for (Map.Entry<UUID, Integer> entry : requestedBySku.entrySet()) {
            SkuJpaEntity sku = skuById.get(entry.getKey());
            for (Map.Entry<UUID, Integer> exp : expandBundleStock(entry.getKey(), entry.getValue()).entrySet()) {
                physicalAddDemand.merge(exp.getKey(), exp.getValue(), Integer::sum);
                sourceCodeByPhysical.putIfAbsent(exp.getKey(), sku.getSkuCode());
            }
        }

        stockRepository.lockStock(tenantId, List.of(originCompanyId, ev.getCompanyId()), physicalAddDemand.keySet());
        for (Map.Entry<UUID, Integer> entry : physicalAddDemand.entrySet()) {
            int available = stockRepository.getAvailableStock(tenantId, originCompanyId, entry.getKey());
            if (available < entry.getValue()) {
                String code = sourceCodeByPhysical.getOrDefault(entry.getKey(), entry.getKey().toString());
                throw new BusinessException("Estoque disponível insuficiente para o SKU '" + code
                        + "'. Disponível: " + available + ", Solicitado: " + entry.getValue());
            }
        }

        Instant now = Instant.now();
        for (Map.Entry<UUID, Integer> entry : requestedBySku.entrySet()) {
            UUID skuId = entry.getKey();
            int qty = entry.getValue();
            for (Map.Entry<UUID, Integer> exp : expandBundleStock(skuId, qty).entrySet()) {
                movePhysicalStock(tenantId, originCompanyId, ev.getCompanyId(), exp.getKey(), exp.getValue(),
                        ev.getId(), "Reposição de estoque para evento " + ev.getName(), userId);
            }

            FairEventProductJpaEntity existing = eventProductRepository.findByEventIdAndSkuId(ev.getId(), skuId).orElse(null);
            if (existing != null) {
                existing.setInitialQuantity(existing.getInitialQuantity() + qty);
                existing.setEventPrice(priceBySku.get(skuId));
                existing.setUpdatedAt(now);
                eventProductRepository.save(existing);
            } else {
                eventProductRepository.save(FairEventProductJpaEntity.builder()
                        .id(UUID.randomUUID())
                        .tenantId(tenantId)
                        .eventId(ev.getId())
                        .skuId(skuId)
                        .initialQuantity(qty)
                        .returnedQuantity(0)
                        .eventPrice(priceBySku.get(skuId))
                        .createdAt(now)
                        .updatedAt(now)
                        .build());
            }
        }

        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse updateProduct(UUID eventId, UUID skuId, FairEventDto.UpdateEventProductRequest request, UUID userId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        FairEventProductJpaEntity fp = eventProductRepository.findByEventIdAndSkuId(ev.getId(), skuId)
                .orElseThrow(() -> new EntityNotFoundException("Produto não alocado neste evento", skuId));
        SkuJpaEntity sku = skuRepository.findById(skuId)
                .orElseThrow(() -> new EntityNotFoundException("SKU não encontrado", skuId));

        if (request.eventPrice() != null) {
            if (request.eventPrice().compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException("O preço do evento não pode ser negativo.");
            }
            fp.setEventPrice(request.eventPrice());
        }

        if (request.stockDelta() != null && request.stockDelta() != 0) {
            UUID originCompanyId = resolveOriginCompanyId(tenantId, request.originCompanyId() != null ? request.originCompanyId() : ev.getOriginCompanyId());
            if (originCompanyId == null) {
                throw new BusinessException("Unidade principal de origem não encontrada para movimentar estoque.");
            }
            int delta = request.stockDelta();
            if (delta > 0) {
                BranchAccess.require(originCompanyId);
                Map<UUID, Integer> expanded = expandBundleStock(skuId, delta);
                stockRepository.lockStock(tenantId, List.of(originCompanyId, ev.getCompanyId()), expanded.keySet());
                for (Map.Entry<UUID, Integer> exp : expanded.entrySet()) {
                    int available = stockRepository.getAvailableStock(tenantId, originCompanyId, exp.getKey());
                    if (available < exp.getValue()) {
                        throw new BusinessException("Estoque disponível insuficiente na origem para o SKU '" + sku.getSkuCode()
                                + "'. Disponível: " + available + ", Solicitado: " + exp.getValue());
                    }
                }
                for (Map.Entry<UUID, Integer> exp : expanded.entrySet()) {
                    movePhysicalStock(tenantId, originCompanyId, ev.getCompanyId(), exp.getKey(), exp.getValue(),
                            ev.getId(), "Ajuste (+) de estoque no evento " + ev.getName(), userId);
                }
                fp.setInitialQuantity(fp.getInitialQuantity() + delta);
            } else {
                int returnQty = Math.abs(delta);
                Map<UUID, Integer> expanded = expandBundleStock(skuId, returnQty);
                stockRepository.lockStock(tenantId, List.of(originCompanyId, ev.getCompanyId()), expanded.keySet());
                for (Map.Entry<UUID, Integer> exp : expanded.entrySet()) {
                    int eventAvailable = stockRepository.getAvailableStock(tenantId, ev.getCompanyId(), exp.getKey());
                    if (eventAvailable < exp.getValue()) {
                        throw new BusinessException("Saldo insuficiente no evento para devolver ao estoque principal. Disponível no evento: "
                                + eventAvailable + ", Solicitado: " + exp.getValue());
                    }
                }
                for (Map.Entry<UUID, Integer> exp : expanded.entrySet()) {
                    movePhysicalStock(tenantId, ev.getCompanyId(), originCompanyId, exp.getKey(), exp.getValue(),
                            ev.getId(), "Devolução parcial (-) do evento " + ev.getName(), userId);
                }
                fp.setInitialQuantity(Math.max(0, fp.getInitialQuantity() - returnQty));
            }
        }

        fp.setUpdatedAt(Instant.now());
        eventProductRepository.save(fp);
        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse removeProduct(UUID eventId, UUID skuId, UUID userId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        FairEventProductJpaEntity fp = eventProductRepository.findByEventIdAndSkuId(ev.getId(), skuId)
                .orElseThrow(() -> new EntityNotFoundException("Produto não alocado neste evento", skuId));

        // Block removal if sales/donations or deviations already exist for this SKU
        List<PosSale> sales = saleRepository.findAllByCompanyId(tenantId, ev.getCompanyId(), 0, 500);
        boolean hasSale = sales.stream()
                .filter(s -> s.getStatus() != SaleStatus.CANCELADA)
                .anyMatch(s -> s.getItems().stream().anyMatch(i -> i.getSkuId().equals(skuId)));
        if (hasSale) {
            throw new BusinessException("Não é possível remover um produto que já possui vendas/doações registradas no evento.");
        }

        boolean hasDeviation = deviationRepository.findAllByEventIdOrderByCreatedAtDesc(ev.getId())
                .stream().anyMatch(d -> d.getSkuId().equals(skuId));
        if (hasDeviation) {
            throw new BusinessException("Remova os extravios registrados deste SKU antes de retirá-lo do evento.");
        }

        UUID originCompanyId = resolveOriginCompanyId(tenantId, ev.getOriginCompanyId());
        stockRepository.lockStock(tenantId,
                originCompanyId == null ? List.of(ev.getCompanyId()) : List.of(ev.getCompanyId(), originCompanyId), List.of(skuId));
        int currentEventStock = stockRepository.getPhysicalStock(tenantId, ev.getCompanyId(), skuId);
        if (currentEventStock > 0) {
            if (originCompanyId == null) {
                throw new BusinessException("Unidade de origem não localizada para estornar o saldo de " + currentEventStock + " un.");
            }
            movePhysicalStock(tenantId, ev.getCompanyId(), originCompanyId, skuId, currentEventStock,
                    ev.getId(), "Remoção do produto do evento " + ev.getName(), userId);
        }

        eventProductRepository.delete(fp);
        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse addDeviation(UUID eventId, FairEventDto.CreateDeviationRequest request, UUID userId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        SkuJpaEntity sku = skuRepository.findById(request.skuId())
                .orElseThrow(() -> new EntityNotFoundException("SKU não encontrado", request.skuId()));

        stockRepository.lockStock(tenantId, List.of(ev.getCompanyId()), List.of(sku.getId()));
        int currentStock = stockRepository.getAvailableStock(tenantId, ev.getCompanyId(), sku.getId());
        if (currentStock < request.quantity()) {
            throw new BusinessException("Saldo insuficiente no evento para registrar extravio de '" + sku.getSkuCode()
                    + "'. Disponível: " + currentStock + ", Solicitado: " + request.quantity());
        }

        int newStock = stockRepository.getPhysicalStock(tenantId, ev.getCompanyId(), sku.getId()) - request.quantity();
        stockRepository.setStockQuantity(tenantId, ev.getCompanyId(), sku.getId(), newStock);
        movementRepository.save(new StockMovement(
                UUID.randomUUID(), tenantId, ev.getCompanyId(), sku.getId(),
                MovementType.SAIDA_AVULSA, -request.quantity(), newStock,
                ev.getId(), "Extravio no evento: " + request.description().trim(), userId, Instant.now()
        ));

        deviationRepository.save(FairEventDeviationJpaEntity.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .eventId(ev.getId())
                .skuId(sku.getId())
                .quantity(request.quantity())
                .description(request.description().trim())
                .createdAt(Instant.now())
                .build());

        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse deleteDeviation(UUID eventId, UUID deviationId, UUID userId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        deviationRepository.lock(tenantId, deviationId); // o segundo clique espera aqui e não encontra mais o extravio
        FairEventDeviationJpaEntity dev = deviationRepository.findByIdAndEventId(deviationId, ev.getId())
                .orElseThrow(() -> new EntityNotFoundException("Registro de extravio não encontrado", deviationId));

        stockRepository.lockStock(tenantId, List.of(ev.getCompanyId()), List.of(dev.getSkuId()));
        int currentStock = stockRepository.getPhysicalStock(tenantId, ev.getCompanyId(), dev.getSkuId());
        int restoredStock = currentStock + dev.getQuantity();
        stockRepository.setStockQuantity(tenantId, ev.getCompanyId(), dev.getSkuId(), restoredStock);
        movementRepository.save(new StockMovement(
                UUID.randomUUID(), tenantId, ev.getCompanyId(), dev.getSkuId(),
                MovementType.ENTRADA_AVULSA, dev.getQuantity(), restoredStock,
                ev.getId(), "Estorno de extravio no evento: " + dev.getDescription(), userId, Instant.now()
        ));

        deviationRepository.delete(dev);
        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse createSale(UUID eventId, FairEventDto.CreateEventSaleRequest request, UUID userId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        if (FairEventStatus.PREPARACAO.name().equals(ev.getStatus())) {
            throw new BusinessException("Inicie o evento (status Ativo) antes de registrar vendas.");
        }

        List<PosDto.SaleItemRequest> posItems = request.items().stream()
                .map(i -> new PosDto.SaleItemRequest(i.skuId(), i.quantity(), i.unitPrice(), i.discount()))
                .toList();
        List<PosDto.SalePaymentRequest> posPayments = request.payments().stream()
                .map(p -> new PosDto.SalePaymentRequest(p.paymentMethod(), p.amount()))
                .toList();

        PosSale createdSale = posUseCase.createSale(new PosDto.CreateSaleRequest(
                ev.getCompanyId(),
                null,
                null,
                request.customerName(),
                request.customerCpfCnpj(),
                request.discount(),
                posItems,
                posPayments
        ), userId);

        // Track SKUs sold via event even if not previously listed in fair_event_products
        Instant now = Instant.now();
        for (PosSaleItem sItem : createdSale.getItems()) {
            if (eventProductRepository.findByEventIdAndSkuId(ev.getId(), sItem.getSkuId()).isEmpty()) {
                eventProductRepository.save(FairEventProductJpaEntity.builder()
                        .id(UUID.randomUUID())
                        .tenantId(tenantId)
                        .eventId(ev.getId())
                        .skuId(sItem.getSkuId())
                        .initialQuantity(sItem.getQuantity())
                        .returnedQuantity(0)
                        .eventPrice(sItem.getUnitPrice())
                        .createdAt(now)
                        .updatedAt(now)
                        .build());
            }
        }

        if (FairEventStatus.FECHAMENTO.name().equals(ev.getStatus())) {
            syncPaymentIncomeEntries(tenantId, ev, false);
        }

        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse updateSale(UUID eventId, UUID saleId, FairEventDto.UpdateEventSaleRequest request, UUID userId) {
        UUID tenantId = getTenantId();
        saleRepository.lock(tenantId, saleId); // a venda vem antes do evento na ordem das travas
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        if (FairEventStatus.PREPARACAO.name().equals(ev.getStatus())) {
            throw new BusinessException("Não é possível editar vendas enquanto o evento está em Preparação.");
        }

        PosSale existing = saleRepository.findById(saleId)
                .orElseThrow(() -> new EntityNotFoundException("Venda não encontrada", saleId));
        if (!existing.getCompanyId().equals(ev.getCompanyId())) {
            throw new BusinessException("Esta venda não pertence a este evento.");
        }
        if (existing.getStatus() == SaleStatus.CANCELADA) {
            throw new BusinessException("Não é possível editar uma venda já cancelada.");
        }
        dayService.requireDayOpen(tenantId, ev.getCompanyId(), existing.getCreatedAt());

        // Compute stock quantity deltas per physical SKU (expanding kits to components)
        Map<UUID, Integer> oldPhysicalBySku = new LinkedHashMap<>();
        for (PosSaleItem item : existing.getItems()) {
            for (Map.Entry<UUID, Integer> exp : expandBundleStock(item.getSkuId(), item.getQuantity()).entrySet()) {
                oldPhysicalBySku.merge(exp.getKey(), exp.getValue(), Integer::sum);
            }
        }

        Map<UUID, Integer> newQtyBySku = new HashMap<>();
        for (FairEventDto.SaleItemInput item : request.items()) {
            newQtyBySku.merge(item.skuId(), item.quantity(), Integer::sum);
        }

        Map<UUID, SkuJpaEntity> skuById = new HashMap<>();
        Map<UUID, Integer> newPhysicalBySku = new LinkedHashMap<>();
        Map<UUID, String> sourceCodeByPhysical = new HashMap<>();
        for (UUID skuId : newQtyBySku.keySet()) {
            SkuJpaEntity sku = skuRepository.findById(skuId)
                    .orElseThrow(() -> new EntityNotFoundException("SKU não encontrado", skuId));
            skuById.put(skuId, sku);

            for (Map.Entry<UUID, Integer> exp : expandBundleStock(skuId, newQtyBySku.get(skuId)).entrySet()) {
                newPhysicalBySku.merge(exp.getKey(), exp.getValue(), Integer::sum);
                sourceCodeByPhysical.putIfAbsent(exp.getKey(), sku.getSkuCode());
            }
        }

        // Turno antes do estoque, na mesma ordem da venda no PDV
        posUseCase.lockShiftOf(existing);
        Set<UUID> changedSkus = new HashSet<>(oldPhysicalBySku.keySet());
        changedSkus.addAll(newPhysicalBySku.keySet());
        stockRepository.lockStock(tenantId, List.of(ev.getCompanyId()), changedSkus);

        for (Map.Entry<UUID, Integer> entry : newPhysicalBySku.entrySet()) {
            int delta = entry.getValue() - oldPhysicalBySku.getOrDefault(entry.getKey(), 0);
            if (delta > 0) {
                int available = stockRepository.getAvailableStock(tenantId, ev.getCompanyId(), entry.getKey());
                if (available < delta) {
                    String code = sourceCodeByPhysical.getOrDefault(entry.getKey(), entry.getKey().toString());
                    throw new BusinessException("Estoque disponível insuficiente no evento para o SKU '" + code
                            + "'. Disponível adicional: " + available + ", Solicitado: " + delta);
                }
            }
        }

        List<PosSaleItem> newItems = new ArrayList<>();
        for (FairEventDto.SaleItemInput itemReq : request.items()) {
            SkuJpaEntity sku = skuById.get(itemReq.skuId());
            String title = productRepository.findById(sku.getProductId())
                    .map(ProductJpaEntity::getTitle).orElse(sku.getSkuCode());
            BigDecimal price = itemReq.unitPrice() != null ? itemReq.unitPrice() : sku.getPrice();
            BigDecimal itemDiscount = itemReq.discount() != null ? itemReq.discount() : BigDecimal.ZERO;
            BigDecimal subtotal = price.multiply(BigDecimal.valueOf(itemReq.quantity())).subtract(itemDiscount).max(BigDecimal.ZERO);

            newItems.add(new PosSaleItem(
                    UUID.randomUUID(), tenantId, existing.getId(),
                    sku.getId(), sku.getSkuCode(), title,
                    itemReq.quantity(), price, itemDiscount, subtotal
            ));
        }

        List<PosSalePayment> newPayments = request.payments().stream()
                .map(p -> new PosSalePayment(UUID.randomUUID(), tenantId, existing.getId(), p.paymentMethod(), p.amount()))
                .toList();

        PosSale updated = new PosSale(
                existing.getId(),
                existing.getTenantId(),
                existing.getCompanyId(),
                existing.getShiftId(),
                existing.getSaleNumber(),
                existing.getClientUuid(),
                request.customerName(),
                request.customerCpfCnpj(),
                BigDecimal.ZERO,
                request.discount(),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                existing.getStatus(),
                existing.getNfceKey(),
                existing.getNfceXml(),
                existing.getNfceStatus(),
                newItems,
                newPayments,
                existing.getCreatedBy(),
                existing.getCreatedAt(),
                Instant.now()
        );
        posUseCase.recordSaleEdit(existing, updated, userId);

        // Apply stock deltas (both additions back and further deductions)
        for (Map.Entry<UUID, Integer> entry : oldPhysicalBySku.entrySet()) {
            UUID skuId = entry.getKey();
            if (!newPhysicalBySku.containsKey(skuId)) {
                int returnQty = entry.getValue();
                int current = stockRepository.getPhysicalStock(tenantId, ev.getCompanyId(), skuId);
                int updatedStock = current + returnQty;
                stockRepository.setStockQuantity(tenantId, ev.getCompanyId(), skuId, updatedStock);
                movementRepository.save(new StockMovement(
                        UUID.randomUUID(), tenantId, ev.getCompanyId(), skuId,
                        MovementType.AJUSTE_AUDITORIA, returnQty, updatedStock,
                        existing.getId(), "Edição da venda " + existing.getSaleNumber() + " (item removido)", userId, Instant.now()
                ));
            }
        }
        for (Map.Entry<UUID, Integer> entry : newPhysicalBySku.entrySet()) {
            UUID skuId = entry.getKey();
            int delta = entry.getValue() - oldPhysicalBySku.getOrDefault(skuId, 0);
            if (delta != 0) {
                int current = stockRepository.getPhysicalStock(tenantId, ev.getCompanyId(), skuId);
                int updatedStock = Math.max(0, current - delta);
                stockRepository.setStockQuantity(tenantId, ev.getCompanyId(), skuId, updatedStock);
                movementRepository.save(new StockMovement(
                        UUID.randomUUID(), tenantId, ev.getCompanyId(), skuId,
                        MovementType.AJUSTE_AUDITORIA, -delta, updatedStock,
                        existing.getId(), "Edição da venda " + existing.getSaleNumber(), userId, Instant.now()
                ));
            }
        }

        saleRepository.save(updated);

        if (FairEventStatus.FECHAMENTO.name().equals(ev.getStatus())) {
            syncPaymentIncomeEntries(tenantId, ev, false);
        }

        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse cancelSale(UUID eventId, UUID saleId, String reason, UUID userId) {
        UUID tenantId = getTenantId();
        saleRepository.lock(tenantId, saleId); // a venda vem antes do evento na ordem das travas
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        PosSale existing = saleRepository.findById(saleId)
                .orElseThrow(() -> new EntityNotFoundException("Venda não encontrada", saleId));
        if (!existing.getCompanyId().equals(ev.getCompanyId())) {
            throw new BusinessException("Esta venda não pertence a este evento.");
        }

        posUseCase.cancelSale(saleId, reason != null && !reason.isBlank() ? reason : "Cancelado na gestão do evento", userId);

        if (FairEventStatus.FECHAMENTO.name().equals(ev.getStatus())) {
            syncPaymentIncomeEntries(tenantId, ev, false);
        }

        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse createFinancialEntry(UUID eventId, FairEventDto.UpsertFinancialEntryRequest request) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        String entryType = normalizeEntryType(request.entryType());
        Instant now = Instant.now();
        financialRepository.save(FairEventFinancialEntryJpaEntity.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .eventId(ev.getId())
                .entryType(entryType)
                .paymentMethod(request.paymentMethod() != null ? request.paymentMethod().trim().toUpperCase() : null)
                .description(request.description().trim())
                .value(request.value())
                .verifiedValue(request.verifiedValue())
                .createdAt(now)
                .updatedAt(now)
                .build());

        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse updateFinancialEntry(UUID eventId, UUID entryId, FairEventDto.UpsertFinancialEntryRequest request) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        FairEventFinancialEntryJpaEntity entry = financialRepository.findByIdAndEventId(entryId, ev.getId())
                .orElseThrow(() -> new EntityNotFoundException("Lançamento financeiro não encontrado", entryId));

        entry.setEntryType(normalizeEntryType(request.entryType()));
        if (request.paymentMethod() != null) {
            entry.setPaymentMethod(request.paymentMethod().trim().toUpperCase());
        }
        entry.setDescription(request.description().trim());
        entry.setValue(request.value());
        entry.setVerifiedValue(request.verifiedValue());
        entry.setUpdatedAt(Instant.now());
        financialRepository.save(entry);

        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse deleteFinancialEntry(UUID eventId, UUID entryId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEvent(tenantId, eventId);

        FairEventFinancialEntryJpaEntity entry = financialRepository.findByIdAndEventId(entryId, ev.getId())
                .orElseThrow(() -> new EntityNotFoundException("Lançamento financeiro não encontrado", entryId));
        financialRepository.delete(entry);
        return getEventDetail(ev.getId());
    }

    public FairEventDto.FairEventDetailResponse finalizeEvent(UUID eventId, FairEventDto.FinalizeFairEventRequest request, UUID userId) {
        UUID tenantId = getTenantId();
        FairEventJpaEntity ev = lockEditableEventForUpdate(tenantId, eventId); // nenhuma venda nem fechamento de dia no meio da finalização

        UUID destCompanyId = resolveOriginCompanyId(
                tenantId,
                (request != null && request.returnDestinationCompanyId() != null)
                        ? request.returnDestinationCompanyId()
                        : ev.getOriginCompanyId()
        );

        List<StockItemJpaEntity> remainingItems = stockItemRepository.findAllByTenantIdAndCompanyId(tenantId, ev.getCompanyId());
        stockRepository.lockStock(tenantId,
                destCompanyId == null ? List.of(ev.getCompanyId()) : List.of(ev.getCompanyId(), destCompanyId),
                remainingItems.stream().map(StockItemJpaEntity::getSkuId).toList());
        Map<UUID, Integer> returnedBySku = new HashMap<>();

        for (StockItemJpaEntity item : remainingItems) {
            int qty = Math.max(0, item.getQuantity());
            if (qty > 0) {
                if (destCompanyId == null || destCompanyId.equals(ev.getCompanyId())) {
                    throw new BusinessException("Selecione o estoque principal de destino para retornar o saldo restante.");
                }
                movePhysicalStock(tenantId, ev.getCompanyId(), destCompanyId, item.getSkuId(), qty,
                        ev.getId(), "Retorno definitivo de encerramento do evento " + ev.getName(), userId);
                returnedBySku.put(item.getSkuId(), qty);
            }
        }

        Instant now = Instant.now();
        Map<UUID, List<BundleItemJpaEntity>> bundleItemsByBundleSku = loadBundleItemsByBundleSku(tenantId);
        List<FairEventProductJpaEntity> eventProducts = eventProductRepository.findAllByEventId(ev.getId());
        for (FairEventProductJpaEntity fp : eventProducts) {
            int returned = returnedBySku.getOrDefault(fp.getSkuId(), 0);
            if (returned <= 0 && bundleItemsByBundleSku.containsKey(fp.getSkuId())) {
                returned = computeVirtualBundleCount(bundleItemsByBundleSku.get(fp.getSkuId()), returnedBySku);
            }
            fp.setReturnedQuantity(returned);
            fp.setUpdatedAt(now);
            eventProductRepository.save(fp);
        }

        // Ensure financial payment-method revenues are persisted if user finalized directly
        syncPaymentIncomeEntries(tenantId, ev, true);

        ev.setStatus(FairEventStatus.FINALIZADO.name());
        ev.setFinishedAt(now);
        ev.setUpdatedAt(now);
        eventRepository.save(ev);

        // Deactivate the event's temporary stock company so it is hidden from active locations
        companyUseCase.toggleCompanyStatus(ev.getCompanyId(), false);

        return getEventDetail(ev.getId());
    }

    // --- Internal Aggregation & Helpers ---

    private void bootstrapLegacyEventCompanies(UUID tenantId) {
        List<CompanyJpaEntity> allCompanies = companyRepository.findAllByTenantId(tenantId);
        UUID defaultOriginId = allCompanies.stream()
                .filter(c -> c.isActive() && c.isHeadquarters())
                .map(CompanyJpaEntity::getId)
                .findFirst()
                .orElse(null);

        for (CompanyJpaEntity company : allCompanies) {
            if (company.isHeadquarters()) continue;
            if (eventRepository.findByTenantIdAndCompanyId(tenantId, company.getId()).isPresent()) continue;

            FairEventStatus initialStatus = company.isActive() ? FairEventStatus.PREPARACAO : FairEventStatus.FINALIZADO;
            Instant now = company.getCreatedAt() != null ? company.getCreatedAt() : Instant.now();

            FairEventJpaEntity ev = FairEventJpaEntity.builder()
                    .id(UUID.randomUUID())
                    .tenantId(tenantId)
                    .companyId(company.getId())
                    .originCompanyId(defaultOriginId)
                    .name(company.getName())
                    .location(company.getTradeName() != null && !Objects.equals(company.getTradeName(), company.getName())
                            ? company.getTradeName() : null)
                    .status(initialStatus.name())
                    .finishedAt(initialStatus == FairEventStatus.FINALIZADO ? Instant.now() : null)
                    .createdAt(now)
                    .updatedAt(Instant.now())
                    .build();
            eventRepository.save(ev);

            // Seed fair_event_products from existing transfers and current stock_items
            Map<UUID, Integer> initialQtyMap = new HashMap<>();
            Map<UUID, BigDecimal> priceMap = new HashMap<>();

            List<StockTransfer> transfers = transferRepository.findAllByCompanyId(tenantId, company.getId());
            transfers.stream()
                    .filter(t -> t.getStatus() != TransferStatus.CANCELADO && t.getDestinationCompanyId().equals(company.getId()))
                    .sorted(Comparator.comparing(StockTransfer::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                    .forEach(t -> {
                        for (StockTransferItem ti : t.getItems()) {
                            int q = ti.getQuantityReceived() > 0 ? ti.getQuantityReceived()
                                    : (ti.getQuantityDispatched() > 0 ? ti.getQuantityDispatched() : ti.getQuantityRequested());
                            initialQtyMap.merge(ti.getSkuId(), q, Integer::sum);
                            if (ti.getUnitPrice() != null) {
                                priceMap.put(ti.getSkuId(), ti.getUnitPrice());
                            }
                        }
                    });

            stockItemRepository.findAllByTenantIdAndCompanyId(tenantId, company.getId()).forEach(si -> {
                if (!initialQtyMap.containsKey(si.getSkuId()) && si.getQuantity() > 0) {
                    initialQtyMap.put(si.getSkuId(), si.getQuantity());
                }
            });

            for (Map.Entry<UUID, Integer> entry : initialQtyMap.entrySet()) {
                SkuJpaEntity sku = skuRepository.findById(entry.getKey()).orElse(null);
                if (sku == null) continue;
                eventProductRepository.save(FairEventProductJpaEntity.builder()
                        .id(UUID.randomUUID())
                        .tenantId(tenantId)
                        .eventId(ev.getId())
                        .skuId(entry.getKey())
                        .initialQuantity(entry.getValue())
                        .returnedQuantity(0)
                        .eventPrice(priceMap.getOrDefault(entry.getKey(), sku.getPrice()))
                        .createdAt(now)
                        .updatedAt(now)
                        .build());
            }
        }
    }

    private FairEventJpaEntity requireEvent(UUID tenantId, UUID eventId) {
        FairEventJpaEntity ev = eventRepository.findByTenantIdAndId(tenantId, eventId)
                .orElseThrow(() -> new EntityNotFoundException("Evento não encontrado", eventId));
        BranchAccess.require(ev.getCompanyId());
        return ev;
    }

    private FairEventJpaEntity requireEditableEvent(UUID tenantId, UUID eventId) {
        FairEventJpaEntity ev = requireEvent(tenantId, eventId);
        if (FairEventStatus.FINALIZADO.name().equals(ev.getStatus())) {
            throw new BusinessException(EVENT_FINISHED);
        }
        return ev;
    }

    /** Trava antes de carregar: se a finalização terminou durante a espera, o status lido em seguida já é o novo. */
    private FairEventJpaEntity lockEditableEvent(UUID tenantId, UUID eventId) {
        eventRepository.lockForChange(tenantId, eventId);
        return requireEditableEvent(tenantId, eventId);
    }

    /** O mesmo, para quem grava a linha do evento: exclusiva desde o início, sem subir de compartilhada. */
    private FairEventJpaEntity lockEditableEventForUpdate(UUID tenantId, UUID eventId) {
        eventRepository.lockForClosing(tenantId, eventId);
        return requireEditableEvent(tenantId, eventId);
    }

    private UUID resolveOriginCompanyId(UUID tenantId, UUID requestedOriginId) {
        if (requestedOriginId != null) {
            return requestedOriginId;
        }
        return companyRepository.findAllByTenantId(tenantId).stream()
                .filter(c -> c.isActive() && c.isHeadquarters())
                .map(CompanyJpaEntity::getId)
                .findFirst()
                .orElse(null);
    }

    private String normalizeEntryType(String raw) {
        if ("INCOME".equalsIgnoreCase(raw) || "RECEITA".equalsIgnoreCase(raw)) return "INCOME";
        if ("EXPENSE".equalsIgnoreCase(raw) || "DESPESA".equalsIgnoreCase(raw)) return "EXPENSE";
        throw new BusinessException("Tipo financeiro inválido: use INCOME (Receita) ou EXPENSE (Despesa).");
    }

    private void movePhysicalStock(UUID tenantId, UUID fromCompanyId, UUID toCompanyId, UUID skuId,
                                   int quantity, UUID referenceId, String reason, UUID userId) {
        int fromPhys = stockRepository.getPhysicalStock(tenantId, fromCompanyId, skuId);
        int newFromPhys = Math.max(0, fromPhys - quantity);
        stockRepository.setStockQuantity(tenantId, fromCompanyId, skuId, newFromPhys);

        movementRepository.save(new StockMovement(
                UUID.randomUUID(), tenantId, fromCompanyId, skuId,
                MovementType.TRANSFERENCIA_SAIDA, -quantity, newFromPhys,
                referenceId, reason, userId, Instant.now()
        ));

        int toPhys = stockRepository.getPhysicalStock(tenantId, toCompanyId, skuId);
        int newToPhys = toPhys + quantity;
        stockRepository.setStockQuantity(tenantId, toCompanyId, skuId, newToPhys);

        movementRepository.save(new StockMovement(
                UUID.randomUUID(), tenantId, toCompanyId, skuId,
                MovementType.TRANSFERENCIA_ENTRADA, quantity, newToPhys,
                referenceId, reason, userId, Instant.now()
        ));
    }

    private void syncPaymentIncomeEntries(UUID tenantId, FairEventJpaEntity ev, boolean onlyIfEmpty) {
        List<FairEventFinancialEntryJpaEntity> entries = financialRepository.findAllByEventIdOrderByCreatedAtAsc(ev.getId());
        if (onlyIfEmpty && entries.stream().anyMatch(e -> "INCOME".equals(e.getEntryType()))) {
            return;
        }

        List<PosSale> sales = saleRepository.findAllByCompanyId(tenantId, ev.getCompanyId(), 0, 500);
        Map<PaymentMethod, BigDecimal> methodTotals = computePaymentTotals(sales);

        Map<PaymentMethod, FairEventFinancialEntryJpaEntity> byMethod = new EnumMap<>(PaymentMethod.class);
        for (FairEventFinancialEntryJpaEntity e : entries) {
            if ("INCOME".equals(e.getEntryType()) && e.getPaymentMethod() != null) {
                try {
                    byMethod.put(PaymentMethod.valueOf(e.getPaymentMethod()), e);
                } catch (IllegalArgumentException ignored) {
                    // Ignore unknown legacy values
                }
            }
        }

        Instant now = Instant.now();
        for (PaymentMethod pm : List.of(PaymentMethod.PIX, PaymentMethod.DINHEIRO, PaymentMethod.CARTAO_CREDITO, PaymentMethod.CARTAO_DEBITO, PaymentMethod.OUTRO)) {
            BigDecimal sysTotal = methodTotals.getOrDefault(pm, BigDecimal.ZERO);
            FairEventFinancialEntryJpaEntity existing = byMethod.get(pm);
            if (existing != null) {
                if (existing.getVerifiedValue() == null || Objects.equals(existing.getValue(), existing.getVerifiedValue())) {
                    existing.setValue(sysTotal);
                }
                existing.setUpdatedAt(now);
                financialRepository.save(existing);
            } else if (pm != PaymentMethod.OUTRO || sysTotal.compareTo(BigDecimal.ZERO) > 0) {
                financialRepository.save(FairEventFinancialEntryJpaEntity.builder()
                        .id(UUID.randomUUID())
                        .tenantId(tenantId)
                        .eventId(ev.getId())
                        .entryType("INCOME")
                        .paymentMethod(pm.name())
                        .description("Vendas - " + pm.getLabel())
                        .value(sysTotal)
                        .verifiedValue(sysTotal)
                        .createdAt(now)
                        .updatedAt(now)
                        .build());
            }
        }
    }

    private Map<PaymentMethod, BigDecimal> computePaymentTotals(List<PosSale> sales) {
        Map<PaymentMethod, BigDecimal> totals = new EnumMap<>(PaymentMethod.class);
        for (PosSale sale : sales) {
            if (sale.getStatus() == SaleStatus.CANCELADA) continue;
            Map<PaymentMethod, BigDecimal> paid = new EnumMap<>(PaymentMethod.class);
            for (PosSalePayment payment : sale.getPayments()) {
                paid.merge(payment.getPaymentMethod(), payment.getAmount(), BigDecimal::add);
            }
            NetPayments.of(sale.getTotal(), paid).forEach((method, amount) -> totals.merge(method, amount, BigDecimal::add));
        }
        return totals;
    }

    private FairEventDto.FairEventSummaryResponse buildSummary(UUID tenantId,
                                                             FairEventJpaEntity ev,
                                                             CompanyJpaEntity company,
                                                             CompanyJpaEntity origin) {
        List<FairEventProductJpaEntity> fpList = eventProductRepository.findAllByEventId(ev.getId());
        Map<UUID, Integer> currentStockBySku = new HashMap<>();
        stockItemRepository.findAllByTenantIdAndCompanyId(tenantId, ev.getCompanyId())
                .forEach(s -> currentStockBySku.put(s.getSkuId(), Math.max(0, s.getQuantity())));

        List<PosSale> sales = saleRepository.findAllByCompanyId(tenantId, ev.getCompanyId(), 0, 500);

        int totalInitial = 0;
        int totalCurrent = 0;
        for (FairEventProductJpaEntity fp : fpList) {
            totalInitial += fp.getInitialQuantity();
            totalCurrent += currentStockBySku.getOrDefault(fp.getSkuId(), 0);
        }

        int totalSold = 0;
        int totalDonated = 0;
        BigDecimal totalSalesRevenue = BigDecimal.ZERO;
        for (PosSale s : sales) {
            if (s.getStatus() == SaleStatus.CANCELADA) continue;
            totalSalesRevenue = totalSalesRevenue.add(s.getTotal());
            for (PosSaleItem item : s.getItems()) {
                if (item.getUnitPrice().compareTo(BigDecimal.ZERO) > 0) {
                    totalSold += item.getQuantity();
                } else {
                    totalDonated += item.getQuantity();
                }
            }
        }

        return new FairEventDto.FairEventSummaryResponse(
                ev.getId(),
                ev.getCompanyId(),
                company.getCode(),
                ev.getOriginCompanyId(),
                origin != null ? origin.getName() : null,
                ev.getName(),
                ev.getLocation(),
                ev.getStartDate(),
                ev.getEndDate(),
                ev.getNotes(),
                FairEventStatus.valueOf(ev.getStatus()),
                company.isActive(),
                fpList.size(),
                totalInitial,
                totalCurrent,
                totalSold,
                totalDonated,
                totalSalesRevenue,
                ev.getFinishedAt(),
                ev.getCreatedAt(),
                ev.getUpdatedAt()
        );
    }

    private FairEventDto.FairEventDetailResponse buildDetail(UUID tenantId,
                                                           FairEventJpaEntity ev,
                                                           CompanyJpaEntity company,
                                                           CompanyJpaEntity origin) {
        FairEventStatus status = FairEventStatus.valueOf(ev.getStatus());
        List<FairEventProductJpaEntity> fpList = eventProductRepository.findAllByEventId(ev.getId());
        List<FairEventDeviationJpaEntity> devEntities = deviationRepository.findAllByEventIdOrderByCreatedAtDesc(ev.getId());
        List<FairEventFinancialEntryJpaEntity> finEntities = financialRepository.findAllByEventIdOrderByCreatedAtAsc(ev.getId());
        List<PosSale> posSales = saleRepository.findAllByCompanyId(tenantId, ev.getCompanyId(), 0, 500);

        Map<UUID, Integer> eventStockBySku = new HashMap<>();
        stockItemRepository.findAllByTenantIdAndCompanyId(tenantId, ev.getCompanyId())
                .forEach(s -> eventStockBySku.put(s.getSkuId(), Math.max(0, s.getQuantity())));

        Map<UUID, Integer> originAvailableBySku = new HashMap<>();
        if (ev.getOriginCompanyId() != null) {
            stockItemRepository.findAllByTenantIdAndCompanyId(tenantId, ev.getOriginCompanyId())
                    .forEach(s -> originAvailableBySku.put(s.getSkuId(), Math.max(0, s.getQuantity() - s.getReservedQuantity())));
        }

        Map<UUID, Integer> soldBySku = new HashMap<>();
        Map<UUID, Integer> donatedBySku = new HashMap<>();
        Map<UUID, BigDecimal> revenueBySku = new HashMap<>();
        for (PosSale sale : posSales) {
            if (sale.getStatus() == SaleStatus.CANCELADA) continue;
            for (PosSaleItem item : sale.getItems()) {
                if (item.getUnitPrice().compareTo(BigDecimal.ZERO) > 0) {
                    soldBySku.merge(item.getSkuId(), item.getQuantity(), Integer::sum);
                    revenueBySku.merge(item.getSkuId(), item.getSubtotal(), BigDecimal::add);
                } else {
                    donatedBySku.merge(item.getSkuId(), item.getQuantity(), Integer::sum);
                }
            }
        }

        Map<UUID, Integer> devBySku = new HashMap<>();
        for (FairEventDeviationJpaEntity dev : devEntities) {
            devBySku.merge(dev.getSkuId(), dev.getQuantity(), Integer::sum);
        }

        // Load SKU + Product metadata cleanly
        List<UUID> allSkuIds = new ArrayList<>();
        fpList.forEach(fp -> allSkuIds.add(fp.getSkuId()));
        devEntities.forEach(d -> {
            if (!allSkuIds.contains(d.getSkuId())) allSkuIds.add(d.getSkuId());
        });

        Map<UUID, SkuJpaEntity> skuMap = new HashMap<>();
        Map<UUID, ProductJpaEntity> productBySkuId = new HashMap<>();
        if (!allSkuIds.isEmpty()) {
            List<SkuJpaEntity> skus = skuRepository.findAllByIdIn(allSkuIds);
            for (SkuJpaEntity s : skus) {
                skuMap.put(s.getId(), s);
                productRepository.findById(s.getProductId()).ifPresent(p -> productBySkuId.put(s.getId(), p));
            }
        }

        int totalInitialQty = 0;
        int totalCurrentStock = 0;
        int totalReturnedQty = 0;
        int totalSoldQty = 0;
        int totalDonatedQty = 0;
        int totalDonationAllocated = 0;
        int totalDeviationQty = 0;
        BigDecimal totalSalesRevenue = BigDecimal.ZERO;
        BigDecimal totalInitialCatalogValue = BigDecimal.ZERO;

        List<FairEventDto.EventProductResponse> productResponses = new ArrayList<>();
        Map<UUID, List<BundleItemJpaEntity>> bundleItemsByBundleSku = loadBundleItemsByBundleSku(tenantId);
        for (FairEventProductJpaEntity fp : fpList) {
            SkuJpaEntity sku = skuMap.get(fp.getSkuId());
            ProductJpaEntity prod = productBySkuId.get(fp.getSkuId());
            String skuCode = sku != null ? sku.getSkuCode() : fp.getSkuId().toString();
            String title = prod != null ? prod.getTitle() : skuCode;
            String binding = sku != null ? sku.getBindingType() : null;
            String isbn = sku != null ? sku.getIsbn() : null;
            BigDecimal coverPrice = sku != null ? sku.getPrice() : BigDecimal.ZERO;

            List<BundleItemJpaEntity> bundleItems = bundleItemsByBundleSku.get(fp.getSkuId());
            int currentStock = eventStockBySku.getOrDefault(fp.getSkuId(), 0);
            if (currentStock <= 0 && bundleItems != null && !bundleItems.isEmpty()) {
                currentStock = computeVirtualBundleCount(bundleItems, eventStockBySku);
            }
            int originAvailable = originAvailableBySku.getOrDefault(fp.getSkuId(), 0);
            if (originAvailable <= 0 && bundleItems != null && !bundleItems.isEmpty()) {
                originAvailable = computeVirtualBundleCount(bundleItems, originAvailableBySku);
            }
            int soldQty = soldBySku.getOrDefault(fp.getSkuId(), 0);
            int donatedQty = donatedBySku.getOrDefault(fp.getSkuId(), 0);
            int devQty = devBySku.getOrDefault(fp.getSkuId(), 0);
            BigDecimal salesAmt = revenueBySku.getOrDefault(fp.getSkuId(), BigDecimal.ZERO);

            if (fp.getEventPrice().compareTo(BigDecimal.ZERO) <= 0) {
                totalDonationAllocated += fp.getInitialQuantity();
            }

            totalInitialQty += fp.getInitialQuantity();
            totalCurrentStock += currentStock;
            totalReturnedQty += fp.getReturnedQuantity();
            totalSoldQty += soldQty;
            totalDonatedQty += donatedQty;
            totalDeviationQty += devQty;
            totalSalesRevenue = totalSalesRevenue.add(salesAmt);
            totalInitialCatalogValue = totalInitialCatalogValue.add(fp.getEventPrice().multiply(BigDecimal.valueOf(fp.getInitialQuantity())));

            productResponses.add(new FairEventDto.EventProductResponse(
                    fp.getId(),
                    fp.getSkuId(),
                    skuCode,
                    title,
                    binding,
                    isbn,
                    fp.getInitialQuantity(),
                    currentStock,
                    fp.getReturnedQuantity(),
                    originAvailable,
                    coverPrice,
                    fp.getEventPrice(),
                    soldQty,
                    donatedQty,
                    devQty,
                    salesAmt
            ));
        }

        productResponses.sort((a, b) -> PT_BR_COLLATOR.compare(a.title(), b.title()));

        List<FairEventDto.EventSaleResponse> saleResponses = new ArrayList<>();
        int activeSalesCount = 0;
        for (PosSale s : posSales) {
            if (s.getStatus() != SaleStatus.CANCELADA) {
                activeSalesCount++;
            }
            int units = s.getItems().stream().mapToInt(PosSaleItem::getQuantity).sum();
            saleResponses.add(new FairEventDto.EventSaleResponse(
                    s.getId(),
                    s.getSaleNumber(),
                    s.getStatus(),
                    s.getCustomerName(),
                    s.getCustomerCpfCnpj(),
                    s.getSubtotal(),
                    s.getDiscount(),
                    s.getTotal(),
                    units,
                    s.getItems().stream().map(i -> new FairEventDto.EventSaleItemResponse(
                            i.getSkuId(), i.getSkuCode(), i.getTitle(),
                            i.getQuantity(), i.getUnitPrice(), i.getDiscount(), i.getSubtotal()
                    )).toList(),
                    s.getPayments().stream().map(p -> new FairEventDto.EventSalePaymentResponse(
                            p.getPaymentMethod(), p.getAmount()
                    )).toList(),
                    s.getCreatedAt()
            ));
        }

        List<FairEventDto.EventDeviationResponse> devResponses = devEntities.stream().map(d -> {
            SkuJpaEntity sku = skuMap.get(d.getSkuId());
            ProductJpaEntity prod = productBySkuId.get(d.getSkuId());
            String skuCode = sku != null ? sku.getSkuCode() : d.getSkuId().toString();
            String title = prod != null ? prod.getTitle() : skuCode;
            return new FairEventDto.EventDeviationResponse(
                    d.getId(), d.getSkuId(), skuCode, title, d.getQuantity(), d.getDescription(), d.getCreatedAt()
            );
        }).toList();

        List<FairEventDto.EventFinancialEntryResponse> finResponses = new ArrayList<>();
        BigDecimal totalIncomes = BigDecimal.ZERO;
        BigDecimal totalExpenses = BigDecimal.ZERO;
        Map<PaymentMethod, BigDecimal> verifiedByMethod = new EnumMap<>(PaymentMethod.class);

        for (FairEventFinancialEntryJpaEntity f : finEntities) {
            finResponses.add(new FairEventDto.EventFinancialEntryResponse(
                    f.getId(), f.getEntryType(), f.getPaymentMethod(),
                    f.getDescription(), f.getValue(), f.getVerifiedValue(), f.getCreatedAt()
            ));
            if ("INCOME".equals(f.getEntryType())) {
                totalIncomes = totalIncomes.add(f.getValue());
                if (f.getPaymentMethod() != null) {
                    try {
                        PaymentMethod pm = PaymentMethod.valueOf(f.getPaymentMethod());
                        BigDecimal ver = f.getVerifiedValue() != null ? f.getVerifiedValue() : f.getValue();
                        verifiedByMethod.merge(pm, ver, BigDecimal::add);
                    } catch (IllegalArgumentException ignored) {
                        // Ignore non-enum payment methods
                    }
                }
            } else if ("EXPENSE".equals(f.getEntryType())) {
                totalExpenses = totalExpenses.add(f.getValue());
            }
        }

        if (finEntities.stream().noneMatch(f -> "INCOME".equals(f.getEntryType()))) {
            totalIncomes = totalSalesRevenue;
        }

        Map<PaymentMethod, BigDecimal> sysPaymentTotals = computePaymentTotals(posSales);
        Map<PaymentMethod, Integer> sysPaymentCount = new EnumMap<>(PaymentMethod.class);
        for (PosSale s : posSales) {
            if (s.getStatus() == SaleStatus.CANCELADA) continue;
            s.getPayments().stream().map(PosSalePayment::getPaymentMethod).distinct()
                    .forEach(pm -> sysPaymentCount.merge(pm, 1, Integer::sum));
        }

        List<FairEventDto.PaymentMethodSummaryResponse> paymentBreakdown = new ArrayList<>();
        for (PaymentMethod pm : PaymentMethod.values()) {
            BigDecimal sys = sysPaymentTotals.getOrDefault(pm, BigDecimal.ZERO);
            int cnt = sysPaymentCount.getOrDefault(pm, 0);
            if (pm == PaymentMethod.OUTRO && cnt == 0 && !verifiedByMethod.containsKey(pm)) {
                continue;
            }
            BigDecimal ver = verifiedByMethod.getOrDefault(pm, sys);
            paymentBreakdown.add(new FairEventDto.PaymentMethodSummaryResponse(
                    pm,
                    pm.getLabel(),
                    cnt,
                    sys,
                    ver,
                    ver.subtract(sys)
            ));
        }

        int returnedOrCurrent = (status == FairEventStatus.FINALIZADO && totalReturnedQty > 0)
                ? totalReturnedQty
                : (status == FairEventStatus.FINALIZADO ? totalReturnedQty : totalCurrentStock);
        BigDecimal divisor = totalInitialQty > 0 ? BigDecimal.valueOf(totalInitialQty) : BigDecimal.ONE;

        FairEventDto.EventMetricsSummaryResponse summary = new FairEventDto.EventMetricsSummaryResponse(
                productResponses.size(),
                totalInitialQty,
                totalCurrentStock,
                totalReturnedQty,
                totalSoldQty,
                totalDonatedQty,
                totalDonationAllocated,
                totalDeviationQty,
                activeSalesCount,
                totalSalesRevenue,
                totalInitialCatalogValue,
                percentage(totalSoldQty, divisor),
                percentage(totalDonatedQty, divisor),
                percentage(returnedOrCurrent, divisor),
                percentage(totalDeviationQty, divisor),
                totalIncomes,
                totalExpenses,
                totalIncomes.subtract(totalExpenses)
        );

        return new FairEventDto.FairEventDetailResponse(
                ev.getId(),
                ev.getTenantId(),
                ev.getCompanyId(),
                company.getCode(),
                ev.getOriginCompanyId(),
                origin != null ? origin.getName() : null,
                ev.getName(),
                ev.getLocation(),
                ev.getStartDate(),
                ev.getEndDate(),
                ev.getNotes(),
                status,
                company.isActive(),
                ev.getFinishedAt(),
                ev.getCreatedAt(),
                ev.getUpdatedAt(),
                productResponses,
                saleResponses,
                devResponses,
                finResponses,
                paymentBreakdown,
                summary
        );
    }

    private BigDecimal percentage(int part, BigDecimal divisor) {
        if (divisor.compareTo(BigDecimal.ZERO) <= 0) return BigDecimal.ZERO;
        return BigDecimal.valueOf(part)
                .multiply(BigDecimal.valueOf(100))
                .divide(divisor, 2, RoundingMode.HALF_UP);
    }

    private Map<UUID, Integer> expandBundleStock(UUID skuId, int quantity) {
        List<BundleItemJpaEntity> bundleItems = bundleItemRepository != null
                ? bundleItemRepository.findAllByBundleSkuId(skuId)
                : List.of();
        Map<UUID, Integer> expanded = new LinkedHashMap<>();
        if (bundleItems.isEmpty()) {
            expanded.put(skuId, quantity);
            return expanded;
        }
        for (BundleItemJpaEntity bi : bundleItems) {
            expanded.merge(bi.getItemSkuId(), quantity * Math.max(1, bi.getQuantity()), Integer::sum);
        }
        return expanded;
    }

    private Map<UUID, List<BundleItemJpaEntity>> loadBundleItemsByBundleSku(UUID tenantId) {
        Map<UUID, List<BundleItemJpaEntity>> map = new HashMap<>();
        if (bundleItemRepository != null) {
            for (BundleItemJpaEntity bi : bundleItemRepository.findAllByTenantId(tenantId)) {
                map.computeIfAbsent(bi.getBundleSkuId(), k -> new ArrayList<>()).add(bi);
            }
        }
        return map;
    }

    private int computeVirtualBundleCount(List<BundleItemJpaEntity> bundleItems, Map<UUID, Integer> stockMap) {
        if (bundleItems == null || bundleItems.isEmpty()) return 0;
        int min = Integer.MAX_VALUE;
        for (BundleItemJpaEntity bi : bundleItems) {
            int avail = stockMap.getOrDefault(bi.getItemSkuId(), 0);
            min = Math.min(min, avail / Math.max(1, bi.getQuantity()));
        }
        return min == Integer.MAX_VALUE ? 0 : Math.max(0, min);
    }
}
