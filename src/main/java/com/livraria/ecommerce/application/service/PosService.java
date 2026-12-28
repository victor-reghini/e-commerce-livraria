package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.application.dto.pos.PosDto;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.catalog.Promotion;
import com.livraria.ecommerce.domain.model.pos.CashShift;
import com.livraria.ecommerce.domain.model.pos.NfceGenerator;
import com.livraria.ecommerce.domain.model.pos.NfceStatus;
import com.livraria.ecommerce.domain.model.pos.PosSale;
import com.livraria.ecommerce.domain.model.pos.PosSaleItem;
import com.livraria.ecommerce.domain.model.pos.PosSalePayment;
import com.livraria.ecommerce.domain.model.pos.SaleStatus;
import com.livraria.ecommerce.domain.model.pos.ShiftStatus;
import com.livraria.ecommerce.domain.model.stock.MovementType;
import com.livraria.ecommerce.domain.model.stock.StockMovement;
import com.livraria.ecommerce.domain.model.stock.StockTransfer;
import com.livraria.ecommerce.domain.model.stock.StockTransferItem;
import com.livraria.ecommerce.domain.model.stock.TransferStatus;
import com.livraria.ecommerce.domain.model.stock.TransferType;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.PosUseCase;
import com.livraria.ecommerce.infrastructure.security.BranchAccess;
import org.springframework.beans.factory.annotation.Autowired;
import com.livraria.ecommerce.domain.port.out.CashShiftRepositoryPort;
import com.livraria.ecommerce.domain.port.out.PosSaleRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockMovementRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockTransferRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.BundleItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CompanyJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductImageJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.UserJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataBundleItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCompanyRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataFairEventRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductImageRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataUserRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

@Service
@Transactional
public class PosService implements PosUseCase {

    private static final UUID DEFAULT_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final AtomicInteger SHIFT_SEQ = new AtomicInteger(100);
    private static final AtomicInteger SALE_SEQ = new AtomicInteger(500);

    private final CashShiftRepositoryPort shiftRepository;
    private final PosSaleRepositoryPort saleRepository;
    private final StockRepositoryPort stockRepository;
    private final StockMovementRepositoryPort movementRepository;
    private final SpringDataCompanyRepository companyRepository;
    private final SpringDataSkuRepository skuRepository;
    private final SpringDataProductRepository productRepository;
    private final SpringDataUserRepository userRepository;
    private final AuditUseCase auditUseCase;
    private final StockTransferRepositoryPort transferRepository;
    private final SpringDataFairEventRepository fairEventRepository;
    private final SpringDataFairEventProductRepository fairEventProductRepository;

    @Autowired(required = false)
    private SpringDataProductImageRepository productImageRepository;

    @Autowired(required = false)
    private SpringDataBundleItemRepository bundleItemRepository;

    @Autowired
    public PosService(CashShiftRepositoryPort shiftRepository,
                      PosSaleRepositoryPort saleRepository,
                      StockRepositoryPort stockRepository,
                      StockMovementRepositoryPort movementRepository,
                      SpringDataCompanyRepository companyRepository,
                      SpringDataSkuRepository skuRepository,
                      SpringDataProductRepository productRepository,
                      SpringDataUserRepository userRepository,
                      @Autowired(required = false) AuditUseCase auditUseCase,
                      @Autowired(required = false) StockTransferRepositoryPort transferRepository,
                      @Autowired(required = false) SpringDataFairEventRepository fairEventRepository,
                      @Autowired(required = false) SpringDataFairEventProductRepository fairEventProductRepository) {
        this.shiftRepository = shiftRepository;
        this.saleRepository = saleRepository;
        this.stockRepository = stockRepository;
        this.movementRepository = movementRepository;
        this.companyRepository = companyRepository;
        this.skuRepository = skuRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.auditUseCase = auditUseCase;
        this.transferRepository = transferRepository;
        this.fairEventRepository = fairEventRepository;
        this.fairEventProductRepository = fairEventProductRepository;
    }

    public PosService(CashShiftRepositoryPort shiftRepository,
                      PosSaleRepositoryPort saleRepository,
                      StockRepositoryPort stockRepository,
                      StockMovementRepositoryPort movementRepository,
                      SpringDataCompanyRepository companyRepository,
                      SpringDataSkuRepository skuRepository,
                      SpringDataProductRepository productRepository,
                      SpringDataUserRepository userRepository,
                      AuditUseCase auditUseCase,
                      StockTransferRepositoryPort transferRepository) {
        this(shiftRepository, saleRepository, stockRepository, movementRepository, companyRepository, skuRepository, productRepository, userRepository, auditUseCase, transferRepository, null, null);
    }

    public PosService(CashShiftRepositoryPort shiftRepository,
                      PosSaleRepositoryPort saleRepository,
                      StockRepositoryPort stockRepository,
                      StockMovementRepositoryPort movementRepository,
                      SpringDataCompanyRepository companyRepository,
                      SpringDataSkuRepository skuRepository,
                      SpringDataProductRepository productRepository,
                      SpringDataUserRepository userRepository,
                      AuditUseCase auditUseCase) {
        this(shiftRepository, saleRepository, stockRepository, movementRepository, companyRepository, skuRepository, productRepository, userRepository, auditUseCase, null, null, null);
    }

    public PosService(CashShiftRepositoryPort shiftRepository,
                      PosSaleRepositoryPort saleRepository,
                      StockRepositoryPort stockRepository,
                      StockMovementRepositoryPort movementRepository,
                      SpringDataCompanyRepository companyRepository,
                      SpringDataSkuRepository skuRepository,
                      SpringDataProductRepository productRepository,
                      SpringDataUserRepository userRepository) {
        this(shiftRepository, saleRepository, stockRepository, movementRepository, companyRepository, skuRepository, productRepository, userRepository, null, null, null, null);
    }

    private UUID getTenantId() {
        return TenantContext.getTenantId().orElse(DEFAULT_TENANT_ID);
    }

    @Override
    public CashShift openShift(UUID companyId, BigDecimal openingBalance, UUID cashierId) {
        BranchAccess.require(companyId);
        UUID tenantId = getTenantId();

        Optional<CashShift> existing = shiftRepository.findCurrentOpenShift(tenantId, companyId, cashierId);
        if (existing.isPresent()) {
            return existing.get();
        }

        CompanyJpaEntity company = companyRepository.findById(companyId)
                .orElseThrow(() -> new EntityNotFoundException("Filial não encontrada: ", companyId));
        String cashierName = userRepository.findById(cashierId)
                .map(UserJpaEntity::getName).orElse("Operador " + cashierId);

        String shiftNumber = "CX-" + System.currentTimeMillis() % 1000000 + "-" + SHIFT_SEQ.incrementAndGet();
        BigDecimal initialBal = openingBalance != null ? openingBalance : BigDecimal.ZERO;

        CashShift shift = new CashShift(
                UUID.randomUUID(), tenantId, company.getId(), cashierId, cashierName,
                shiftNumber, ShiftStatus.ABERTO, initialBal, null, null, null,
                "Abertura de turno de caixa", new ArrayList<>(), Instant.now(), null, Instant.now(), Instant.now()
        );

        if (initialBal.compareTo(BigDecimal.ZERO) > 0) {
            shift.addSupply(initialBal, "Fundo de troco inicial", cashierId);
        }

        return shiftRepository.save(shift);
    }

    @Override
    public CashShift supplyCash(UUID shiftId, BigDecimal amount, String reason, UUID operatorId) {
        CashShift shift = getShiftById(shiftId);

        shift.addSupply(amount, reason, operatorId);
        CashShift saved = shiftRepository.save(shift);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("POS_CASH_SUPPLY", "CASH_SHIFT", saved.getId().toString(), Map.of(
                    "shiftNumber", saved.getShiftNumber(),
                    "amount", amount,
                    "reason", reason != null ? reason : "",
                    "operatorId", operatorId.toString()
            ));
        }
        return saved;
    }

    @Override
    public CashShift bleedCash(UUID shiftId, BigDecimal amount, String reason, UUID operatorId) {
        CashShift shift = getShiftById(shiftId);

        shift.addBleed(amount, reason, operatorId);
        CashShift saved = shiftRepository.save(shift);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("POS_CASH_WITHDRAWAL", "CASH_SHIFT", saved.getId().toString(), Map.of(
                    "shiftNumber", saved.getShiftNumber(),
                    "amount", amount,
                    "reason", reason != null ? reason : "",
                    "operatorId", operatorId.toString()
            ));
        }
        return saved;
    }

    @Override
    public CashShift closeShift(UUID shiftId, BigDecimal countedCash, String notes, UUID operatorId) {
        CashShift shift = getShiftById(shiftId);

        shift.closeBlind(countedCash, notes);
        CashShift saved = shiftRepository.save(shift);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("POS_SHIFT_CLOSED", "CASH_SHIFT", saved.getId().toString(), Map.of(
                    "shiftNumber", saved.getShiftNumber(),
                    "countedCash", countedCash,
                    "operatorId", operatorId != null ? operatorId.toString() : "",
                    "notes", notes != null ? notes : ""
            ));
        }
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public CashShift getShiftById(UUID shiftId) {
        CashShift shift = shiftRepository.findById(shiftId)
                .orElseThrow(() -> new EntityNotFoundException("Turno de caixa não encontrado: ", shiftId));
        BranchAccess.require(shift.getCompanyId());
        return shift;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CashShift> getCurrentOpenShift(UUID companyId, UUID cashierId) {
        BranchAccess.require(companyId);
        return shiftRepository.findCurrentOpenShift(getTenantId(), companyId, cashierId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CashShift> listShifts(UUID companyId, int page, int size) {
        BranchAccess.require(companyId);
        return shiftRepository.findAllByCompanyId(getTenantId(), companyId, page, size);
    }

    @Override
    public PosSale createSale(PosDto.CreateSaleRequest request, UUID cashierId) {
        BranchAccess.require(request.companyId());
        UUID tenantId = getTenantId();

        // 1. Idempotência para vendas offline
        if (request.clientUuid() != null) {
            Optional<PosSale> existing = saleRepository.findByClientUuid(tenantId, request.clientUuid());
            if (existing.isPresent()) {
                BranchAccess.require(existing.get().getCompanyId());
                return existing.get();
            }
        }

        // 2. Resolução do turno de caixa
        CashShift shift;
        if (request.shiftId() != null) {
            shift = getShiftById(request.shiftId());
            if (shift.getStatus() != ShiftStatus.ABERTO) {
                throw new BusinessException("Não é possível realizar venda em um turno de caixa FECHADO.");
            }
        } else {
            shift = shiftRepository.findCurrentOpenShift(tenantId, request.companyId(), cashierId)
                    .orElseGet(() -> openShift(request.companyId(), BigDecimal.ZERO, cashierId));
        }

        CompanyJpaEntity company = companyRepository.findById(request.companyId())
                .orElseThrow(() -> new EntityNotFoundException("Filial não encontrada: ", request.companyId()));

        // 3. Validação de estoque e montagem dos itens
        Map<UUID, BigDecimal> eventPriceBySku = resolveEventPrices(tenantId, request.companyId());

        List<PosSaleItem> items = new ArrayList<>();
        UUID saleId = UUID.randomUUID();
        Map<UUID, Integer> requiredBySku = new LinkedHashMap<>();
        Map<UUID, String> sourceCodeBySku = new HashMap<>();

        for (PosDto.SaleItemRequest itemReq : request.items()) {
            SkuJpaEntity sku = skuRepository.findById(itemReq.skuId())
                    .orElseThrow(() -> new EntityNotFoundException("SKU não encontrado: ", itemReq.skuId()));

            String title = productRepository.findById(sku.getProductId())
                    .map(ProductJpaEntity::getTitle).orElse(sku.getSkuCode());

            for (BundleDemand demand : expandBundleItems(sku.getId(), itemReq.quantity(), sku.getSkuCode())) {
                requiredBySku.merge(demand.skuId(), demand.quantity(), Integer::sum);
                sourceCodeBySku.putIfAbsent(demand.skuId(), sku.getSkuCode());
            }

            BigDecimal price = itemReq.unitPrice() != null
                    ? itemReq.unitPrice()
                    : resolveEffectiveUnitPrice(sku, eventPriceBySku);
            BigDecimal discount = itemReq.discount() != null ? itemReq.discount() : BigDecimal.ZERO;
            BigDecimal subtotal = price.multiply(BigDecimal.valueOf(itemReq.quantity())).subtract(discount);

            items.add(new PosSaleItem(
                    UUID.randomUUID(), tenantId, saleId, sku.getId(), sku.getSkuCode(), title,
                    itemReq.quantity(), price, discount, subtotal
            ));
        }

        for (Map.Entry<UUID, Integer> entry : requiredBySku.entrySet()) {
            int available = stockRepository.getAvailableStock(tenantId, request.companyId(), entry.getKey());
            if (available < entry.getValue()) {
                String code = sourceCodeBySku.getOrDefault(entry.getKey(), entry.getKey().toString());
                throw new BusinessException("Estoque disponível insuficiente no balcão para o SKU '" + code
                        + "'. Disponível: " + available + ", Solicitado: " + entry.getValue());
            }
        }

        // 4. Montagem dos pagamentos
        List<PosSalePayment> payments = new ArrayList<>();
        for (PosDto.SalePaymentRequest pReq : request.payments()) {
            payments.add(new PosSalePayment(
                    UUID.randomUUID(), tenantId, saleId, pReq.paymentMethod(), pReq.amount()
            ));
        }

        // 5. Geração da Venda e NFC-e
        String saleNumber = "VD-" + System.currentTimeMillis() % 1000000 + "-" + SALE_SEQ.incrementAndGet();
        long numericSaleNum = System.currentTimeMillis() % 1000000L;
        String cleanCnpj = (company.getCnpj() != null && !company.getCnpj().isBlank())
                ? company.getCnpj().replaceAll("\\D", "")
                : "12345678000195";
        if (cleanCnpj.isBlank()) {
            cleanCnpj = "12345678000195";
        }
        String accessKey = NfceGenerator.generateAccessKey(cleanCnpj, 1, numericSaleNum, false);

        PosSale sale = new PosSale(
                saleId, tenantId, company.getId(), shift.getId(), saleNumber,
                request.clientUuid(), request.customerName(), request.customerCpfCnpj(),
                BigDecimal.ZERO, request.discount(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                SaleStatus.CONCLUIDA, accessKey, null, NfceStatus.EMITIDA,
                items, payments, cashierId, Instant.now(), Instant.now()
        );

        String issuerName = (company.getTradeName() != null && !company.getTradeName().isBlank())
                ? company.getTradeName()
                : company.getName();
        String sampleXml = NfceGenerator.buildSampleNfceXml(accessKey, sale, issuerName, cleanCnpj);
        sale.setNfceData(accessKey, sampleXml, NfceStatus.EMITIDA);

        PosSale savedSale = saleRepository.save(sale);

        // 6. Baixa de estoque física (expandindo kits) e registro no ledger contábil
        for (PosSaleItem item : items) {
            for (BundleDemand demand : expandBundleItems(item.getSkuId(), item.getQuantity(), item.getSkuCode())) {
                int currentStock = stockRepository.getPhysicalStock(tenantId, request.companyId(), demand.skuId());
                int newStock = Math.max(0, currentStock - demand.quantity());
                stockRepository.setStockQuantity(tenantId, request.companyId(), demand.skuId(), newStock);

                movementRepository.save(new StockMovement(
                        UUID.randomUUID(), tenantId, request.companyId(), demand.skuId(),
                        MovementType.VENDA_PDV, -demand.quantity(), newStock,
                        savedSale.getId(), "Venda PDV " + savedSale.getSaleNumber() + demand.reasonSuffix(), cashierId, Instant.now()
                ));
            }
        }

        // 7. Registro dos pagamentos no turno de caixa
        for (PosSalePayment payment : payments) {
            shift.recordSalePayment(payment.getAmount(), payment.getPaymentMethod(), cashierId);
        }
        shiftRepository.save(shift);

        return savedSale;
    }

    @Override
    public PosSale cancelSale(UUID saleId, String reason, UUID operatorId) {
        UUID tenantId = getTenantId();
        PosSale sale = getSaleById(saleId);

        sale.cancel();

        // Estorno no estoque físico (expandindo kits)
        for (PosSaleItem item : sale.getItems()) {
            for (BundleDemand demand : expandBundleItems(item.getSkuId(), item.getQuantity(), item.getSkuCode())) {
                int currentStock = stockRepository.getPhysicalStock(tenantId, sale.getCompanyId(), demand.skuId());
                int newStock = currentStock + demand.quantity();
                stockRepository.setStockQuantity(tenantId, sale.getCompanyId(), demand.skuId(), newStock);

                movementRepository.save(new StockMovement(
                        UUID.randomUUID(), tenantId, sale.getCompanyId(), demand.skuId(),
                        MovementType.ENTRADA_AVULSA, demand.quantity(), newStock,
                        sale.getId(), "Cancelamento da venda " + sale.getSaleNumber() + demand.reasonSuffix() + ": " + (reason != null ? reason : "Estorno balcão"),
                        operatorId, Instant.now()
                ));
            }
        }

        PosSale saved = saleRepository.save(sale);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("POS_SALE_CANCELLED", "POS_SALE", saved.getId().toString(), Map.of(
                    "saleNumber", saved.getSaleNumber(),
                    "totalAmount", saved.getTotal(),
                    "reason", reason != null ? reason : "",
                    "operatorId", operatorId.toString()
            ));
        }
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public PosSale getSaleById(UUID saleId) {
        PosSale sale = saleRepository.findById(saleId)
                .orElseThrow(() -> new EntityNotFoundException("Venda não encontrada: ", saleId));
        BranchAccess.require(sale.getCompanyId());
        return sale;
    }

    @Override
    @Transactional(readOnly = true)
    public List<PosSale> listSalesByShift(UUID shiftId) {
        return saleRepository.findAllByShiftId(getShiftById(shiftId).getId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<PosSale> listSalesByCompany(UUID companyId, int page, int size) {
        BranchAccess.require(companyId);
        return saleRepository.findAllByCompanyId(getTenantId(), companyId, page, size);
    }

    private Map<UUID, BigDecimal> resolveEventPrices(UUID tenantId, UUID companyId) {
        Map<UUID, BigDecimal> eventPriceBySku = new HashMap<>();
        if (transferRepository != null) {
            transferRepository.findAllByCompanyId(tenantId, companyId).stream()
                    .filter(t -> t.getDestinationCompanyId().equals(companyId)
                            && t.getStatus() != TransferStatus.CANCELADO
                            && t.getTransferType() == TransferType.REMESSA_EVENTO)
                    .sorted(Comparator.comparing(StockTransfer::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                    .forEach(t -> {
                        for (StockTransferItem item : t.getItems()) {
                            if (item.getUnitPrice() != null) {
                                eventPriceBySku.put(item.getSkuId(), item.getUnitPrice());
                            }
                        }
                    });
        }
        if (fairEventRepository != null && fairEventProductRepository != null) {
            fairEventRepository.findByTenantIdAndCompanyId(tenantId, companyId)
                    .ifPresent(ev -> fairEventProductRepository.findAllByEventId(ev.getId())
                            .forEach(fp -> {
                                if (fp.getEventPrice() != null) {
                                    eventPriceBySku.put(fp.getSkuId(), fp.getEventPrice());
                                }
                            }));
        }
        return eventPriceBySku;
    }

    private BigDecimal resolveEffectiveUnitPrice(SkuJpaEntity sku, Map<UUID, BigDecimal> eventPriceBySku) {
        if (eventPriceBySku != null && eventPriceBySku.containsKey(sku.getId())) {
            return eventPriceBySku.get(sku.getId());
        }
        return sku.getCurrentPrice();
    }

    @Override
    @Transactional(readOnly = true)
    public PosDto.OfflineCatalogSyncResponse syncCatalog(UUID companyId, Instant updatedSince) {
        BranchAccess.require(companyId);
        UUID tenantId = getTenantId();
        Map<UUID, BigDecimal> eventPriceBySku = resolveEventPrices(tenantId, companyId);

        Map<UUID, String> titleByProductId = new HashMap<>();
        for (ProductJpaEntity prod : productRepository.findAll()) {
            titleByProductId.put(prod.getId(), prod.getTitle());
        }

        Map<UUID, String> coverBySkuId = new HashMap<>();
        Map<UUID, String> coverByProductId = new HashMap<>();
        if (productImageRepository != null) {
            productImageRepository.findAll().stream()
                    .filter(img -> img.getTenantId() != null && img.getTenantId().equals(tenantId))
                    .filter(img -> img.getImageUrl() != null && !img.getImageUrl().isBlank())
                    .sorted(Comparator.comparing(ProductImageJpaEntity::isPrimary).reversed()
                            .thenComparingInt(ProductImageJpaEntity::getDisplayOrder))
                    .forEach(img -> {
                        if (img.getSkuId() != null) {
                            coverBySkuId.putIfAbsent(img.getSkuId(), img.getImageUrl());
                        }
                        if (img.getProductId() != null) {
                            coverByProductId.putIfAbsent(img.getProductId(), img.getImageUrl());
                        }
                    });
        }

        List<SkuJpaEntity> skus = skuRepository.findAll();
        Map<UUID, List<BundleItemJpaEntity>> bundleItemsByBundleSku = new HashMap<>();
        if (bundleItemRepository != null) {
            for (BundleItemJpaEntity bi : bundleItemRepository.findAllByTenantId(tenantId)) {
                bundleItemsByBundleSku.computeIfAbsent(bi.getBundleSkuId(), k -> new ArrayList<>()).add(bi);
            }
        }
        List<PosDto.OfflineCatalogItem> catalogItems = new ArrayList<>();

        for (SkuJpaEntity sku : skus) {
            if (!sku.getTenantId().equals(tenantId) || !sku.isActive()) {
                continue;
            }
            if (updatedSince != null
                    && sku.getUpdatedAt() != null
                    && sku.getUpdatedAt().isBefore(updatedSince)
                    && !eventPriceBySku.containsKey(sku.getId())
                    && sku.getCurrentPrice().compareTo(sku.getPromotion()
                            .effectivePrice(sku.getPrice(), Promotion.dayOf(updatedSince))) == 0) {
                continue;
            }

            String title = titleByProductId.computeIfAbsent(
                    sku.getProductId(),
                    id -> productRepository.findById(id).map(ProductJpaEntity::getTitle).orElse(sku.getSkuCode())
            );

            int physicalStock = stockRepository.getPhysicalStock(tenantId, companyId, sku.getId());
            int availableStock = stockRepository.getAvailableStock(tenantId, companyId, sku.getId());
            List<BundleItemJpaEntity> bundleItems = bundleItemsByBundleSku.get(sku.getId());
            if (bundleItems != null && !bundleItems.isEmpty() && availableStock <= 0) {
                int minAvail = Integer.MAX_VALUE;
                int minPhys = Integer.MAX_VALUE;
                for (BundleItemJpaEntity bi : bundleItems) {
                    int qty = Math.max(1, bi.getQuantity());
                    minAvail = Math.min(minAvail, stockRepository.getAvailableStock(tenantId, companyId, bi.getItemSkuId()) / qty);
                    minPhys = Math.min(minPhys, stockRepository.getPhysicalStock(tenantId, companyId, bi.getItemSkuId()) / qty);
                }
                availableStock = minAvail == Integer.MAX_VALUE ? 0 : Math.max(0, minAvail);
                if (physicalStock <= 0) {
                    physicalStock = minPhys == Integer.MAX_VALUE ? 0 : Math.max(0, minPhys);
                }
            }
            BigDecimal eventPrice = eventPriceBySku.get(sku.getId());
            BigDecimal effectivePrice = resolveEffectiveUnitPrice(sku, eventPriceBySku);
            String coverUrl = coverBySkuId.getOrDefault(sku.getId(), coverByProductId.get(sku.getProductId()));

            catalogItems.add(new PosDto.OfflineCatalogItem(
                    sku.getId(),
                    sku.getProductId(),
                    sku.getSkuCode(),
                    sku.getBarcode(),
                    sku.getIsbn(),
                    title,
                    effectivePrice,
                    sku.getPromotion().activePrice(sku.getPrice()),
                    physicalStock,
                    availableStock,
                    sku.getPrice(),
                    eventPrice,
                    coverUrl,
                    sku.getPromotionalPrice(),
                    sku.getPromotionStartsOn(),
                    sku.getPromotionEndsOn()
            ));
        }

        return new PosDto.OfflineCatalogSyncResponse(
                companyId, Instant.now(), catalogItems.size(), catalogItems
        );
    }

    @Override
    public PosDto.OfflineBatchSyncResult syncOfflineSales(List<PosDto.CreateSaleRequest> sales, UUID cashierId) {
        UUID tenantId = getTenantId();
        int total = sales != null ? sales.size() : 0;
        int processed = 0;
        int duplicates = 0;
        int failures = 0;
        List<PosDto.PosSaleResponse> processedResponses = new ArrayList<>();

        if (sales != null) {
            for (PosDto.CreateSaleRequest req : sales) {
                try {
                    if (req.clientUuid() != null && saleRepository.findByClientUuid(tenantId, req.clientUuid()).isPresent()) {
                        duplicates++;
                    } else {
                        PosSale created = createSale(req, cashierId);
                        processed++;
                        processedResponses.add(toSaleResponse(created));
                    }
                } catch (Exception e) {
                    failures++;
                }
            }
        }

        return new PosDto.OfflineBatchSyncResult(total, processed, duplicates, failures, processedResponses);
    }

    @Override
    @Transactional(readOnly = true)
    public PosDto.ThermalReceiptResponse getThermalReceipt(UUID saleId) {
        PosSale sale = getSaleById(saleId);
        CompanyJpaEntity company = companyRepository.findById(sale.getCompanyId())
                .orElse(null);

        String compName = company != null
                ? ((company.getTradeName() != null && !company.getTradeName().isBlank())
                        ? company.getTradeName()
                        : company.getName())
                : "Livraria & Editora";
        String compCnpj = (company != null && company.getCnpj() != null && !company.getCnpj().isBlank())
                ? company.getCnpj()
                : "00.000.000/0001-00";
        String operatorName = sale.getCreatedBy() != null
                ? userRepository.findById(sale.getCreatedBy()).map(UserJpaEntity::getName).orElse("Operador")
                : "Operador";

        List<PosDto.ThermalReceiptResponse.ReceiptItem> receiptItems = sale.getItems().stream().map(i ->
                new PosDto.ThermalReceiptResponse.ReceiptItem(
                        i.getSkuCode(), i.getTitle(), i.getQuantity(), i.getUnitPrice(), i.getSubtotal()
                )
        ).toList();

        List<PosDto.ThermalReceiptResponse.ReceiptPayment> receiptPayments = sale.getPayments().stream().map(p ->
                new PosDto.ThermalReceiptResponse.ReceiptPayment(
                        p.getPaymentMethod(), p.getAmount()
                )
        ).toList();

        String qrUrl = "https://www.fazenda.sp.gov.br/nfce/qrcode?p=" + sale.getNfceKey();

        return new PosDto.ThermalReceiptResponse(
                sale.getSaleNumber(),
                compName,
                compCnpj,
                "Rua das Letras, 100 - Centro",
                sale.getCreatedAt(),
                receiptItems,
                sale.getSubtotal(),
                sale.getDiscount(),
                sale.getTotal(),
                receiptPayments,
                sale.getChangeAmount(),
                sale.getNfceKey(),
                qrUrl,
                operatorName
        );
    }

    private PosDto.PosSaleResponse toSaleResponse(PosSale s) {
        List<PosDto.PosSaleItemResponse> items = s.getItems().stream().map(i ->
                new PosDto.PosSaleItemResponse(
                        i.getId(), i.getSkuId(), i.getSkuCode(), i.getTitle(),
                        i.getQuantity(), i.getUnitPrice(), i.getDiscount(), i.getSubtotal()
                )
        ).toList();

        List<PosDto.PosSalePaymentResponse> payments = s.getPayments().stream().map(p ->
                new PosDto.PosSalePaymentResponse(p.getId(), p.getPaymentMethod(), p.getAmount())
        ).toList();

        return new PosDto.PosSaleResponse(
                s.getId(), s.getTenantId(), s.getCompanyId(), s.getShiftId(),
                s.getSaleNumber(), s.getClientUuid(), s.getCustomerName(), s.getCustomerCpfCnpj(),
                s.getSubtotal(), s.getDiscount(), s.getTotal(), s.getTotalPaid(),
                s.getChangeAmount(), s.getStatus(), s.getNfceKey(), s.getNfceStatus(),
                items, payments, s.getCreatedBy(), s.getCreatedAt()
        );
    }

    private record BundleDemand(UUID skuId, int quantity, String reasonSuffix) {}

    private List<BundleDemand> expandBundleItems(UUID skuId, int quantity, String skuCode) {
        List<BundleItemJpaEntity> bundleItems = bundleItemRepository != null
                ? bundleItemRepository.findAllByBundleSkuId(skuId)
                : List.of();
        if (bundleItems.isEmpty()) {
            return List.of(new BundleDemand(skuId, quantity, ""));
        }
        List<BundleDemand> demands = new ArrayList<>();
        for (BundleItemJpaEntity bi : bundleItems) {
            demands.add(new BundleDemand(
                    bi.getItemSkuId(),
                    quantity * Math.max(1, bi.getQuantity()),
                    " (Kit " + skuCode + ")"
            ));
        }
        return demands;
    }
}
