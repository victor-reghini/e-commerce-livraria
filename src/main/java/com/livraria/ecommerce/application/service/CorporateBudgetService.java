package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.application.dto.ecommerce.EcommerceDto;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.BudgetStatus;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudgetItem;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderItem;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentGateway;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentTransactionResult;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.model.ecommerce.TaxDocument;
import com.livraria.ecommerce.domain.model.stock.MovementType;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.CorporateBudgetUseCase;
import com.livraria.ecommerce.domain.port.out.CorporateBudgetRepositoryPort;
import com.livraria.ecommerce.domain.port.out.OrderRepositoryPort;
import com.livraria.ecommerce.domain.port.out.PagarmeGatewayPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.BundleItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CompanyJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.StockItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.StockMovementJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataBundleItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCompanyRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockMovementRepository;
import com.livraria.ecommerce.infrastructure.security.BranchAccess;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class CorporateBudgetService implements CorporateBudgetUseCase {

    private static final Logger log = LoggerFactory.getLogger(CorporateBudgetService.class);

    /** Validade do link enviado ao comprador. */
    private static final int APPROVAL_LINK_DAYS = 15;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CorporateBudgetRepositoryPort budgetRepository;
    private final OrderRepositoryPort orderRepository;
    private final SpringDataSkuRepository skuRepository;
    private final SpringDataProductRepository productRepository;
    private final SpringDataStockItemRepository stockItemRepository;
    private final SpringDataStockMovementRepository stockMovementRepository;
    private final SpringDataCompanyRepository companyRepository;

    @Autowired(required = false)
    private PagarmeGatewayPort pagarmeGateway;

    @Autowired(required = false)
    private SpringDataBundleItemRepository bundleItemRepository;

    @Autowired(required = false)
    private AuditUseCase auditUseCase;

    @Autowired
    public CorporateBudgetService(CorporateBudgetRepositoryPort budgetRepository,
                                  OrderRepositoryPort orderRepository,
                                  SpringDataSkuRepository skuRepository,
                                  SpringDataProductRepository productRepository,
                                  SpringDataStockItemRepository stockItemRepository,
                                  SpringDataStockMovementRepository stockMovementRepository,
                                  SpringDataCompanyRepository companyRepository) {
        this.budgetRepository = budgetRepository;
        this.orderRepository = orderRepository;
        this.skuRepository = skuRepository;
        this.productRepository = productRepository;
        this.stockItemRepository = stockItemRepository;
        this.stockMovementRepository = stockMovementRepository;
        this.companyRepository = companyRepository;
    }

    @Override
    @Transactional
    public CorporateBudget createBudget(UUID tenantId, CorporateBudgetDto.CreateBudgetRequest request) {
        if (!TaxDocument.isValid(request.cnpj())) {
            throw new BusinessException("CNPJ ou CPF inválido. Confira os números digitados.");
        }
        if (request.shippingAddress() == null) {
            throw new BusinessException("Informe o endereço de entrega do orçamento.");
        }
        requireNotNegative(request.discount(), "O desconto não pode ser negativo.");
        requireNotNegative(request.shippingAmount(), "O frete não pode ser negativo.");
        UUID companyId = resolveCompany(tenantId, request.companyId());

        String budgetNumber = "ORC-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + String.format("%04d", ThreadLocalRandom.current().nextInt(1000, 9999));

        List<CorporateBudgetItem> items = new ArrayList<>();
        for (CorporateBudgetDto.BudgetItemRequest itemReq : request.items()) {
            SkuJpaEntity sku = skuRepository.findById(itemReq.skuId())
                    .orElseThrow(() -> new BusinessException("SKU não encontrado com ID: " + itemReq.skuId()));
            ProductJpaEntity product = productRepository.findById(sku.getProductId())
                    .orElseThrow(() -> new BusinessException("Produto não encontrado para o SKU"));

            BigDecimal unitPrice = itemReq.customUnitPrice() != null ? itemReq.customUnitPrice() : sku.getCurrentPrice();
            BigDecimal discount = itemReq.discount() != null ? itemReq.discount() : BigDecimal.ZERO;
            requireNotNegative(unitPrice, "O preço de um item não pode ser negativo.");
            requireNotNegative(discount, "O desconto de um item não pode ser negativo.");
            BigDecimal total = unitPrice.multiply(BigDecimal.valueOf(itemReq.quantity())).subtract(discount);
            requireNotNegative(total, "O desconto de \"" + product.getTitle() + "\" é maior que o valor do item.");

            items.add(new CorporateBudgetItem(
                    UUID.randomUUID(),
                    sku.getId(),
                    sku.getSkuCode(),
                    product.getTitle(),
                    itemReq.quantity(),
                    unitPrice,
                    discount,
                    total
            ));
        }

        CorporateBudget budget = CorporateBudget.create(
                tenantId,
                budgetNumber,
                request.customerId(),
                request.corporateName(),
                request.tradeName(),
                request.cnpj(),
                request.stateRegistration(),
                request.contactName(),
                request.contactEmail(),
                request.contactPhone(),
                request.paymentTermsDays(),
                request.discount(),
                request.shippingAmount(),
                items,
                request.notes()
        );
        if (budget.getTotalAmount().signum() <= 0) {
            throw new BusinessException("O total do orçamento precisa ser maior que zero.");
        }
        if (request.saleType() != null) {
            budget.classifyAs(request.saleType());
        }
        EcommerceDto.ShippingAddressDto address = request.shippingAddress();
        budget.deliverFrom(companyId, new ShippingAddress(address.street(), address.number(), address.complement(),
                address.neighborhood(), address.city(), address.state(), address.zipCode()));

        CorporateBudget saved = budgetRepository.save(budget);
        audit("BUDGET_CREATED", saved, Map.of("totalAmount", saved.getTotalAmount(), "paymentTermsDays", saved.getPaymentTermsDays()));
        return saved;
    }

    private static void requireNotNegative(BigDecimal value, String message) {
        if (value != null && value.signum() < 0) {
            throw new BusinessException(message);
        }
    }

    /** Filial que expede: a escolhida (da loja e permitida ao usuário) ou a matriz. */
    private UUID resolveCompany(UUID tenantId, UUID requestedId) {
        UUID companyId = requestedId == null ? headquartersId(tenantId)
                : companyRepository.findAllByTenantId(tenantId).stream()
                        .map(CompanyJpaEntity::getId)
                        .filter(requestedId::equals)
                        .findFirst()
                        .orElseThrow(() -> new BusinessException("Filial não encontrada."));
        BranchAccess.require(companyId);
        return companyId;
    }

    private UUID headquartersId(UUID tenantId) {
        List<CompanyJpaEntity> companies = companyRepository.findAllByTenantId(tenantId);
        return companies.stream().filter(CompanyJpaEntity::isHeadquarters).findFirst()
                .or(() -> companies.stream().findFirst())
                .map(CompanyJpaEntity::getId)
                .orElseThrow(() -> new BusinessException("Nenhuma empresa configurada para expedição."));
    }

    /** Orçamento da loja, travado para alteração, se o usuário pode operar a filial dele. */
    private CorporateBudget loadForUpdate(UUID tenantId, UUID budgetId) {
        return requireAccess(tenantId, budgetRepository.findByIdForUpdate(budgetId), budgetId);
    }

    private CorporateBudget requireAccess(UUID tenantId, Optional<CorporateBudget> found, UUID budgetId) {
        CorporateBudget budget = found
                .filter(b -> b.getTenantId().equals(tenantId))
                .orElseThrow(() -> new BusinessException("Orçamento corporativo não encontrado com ID: " + budgetId));
        if (BranchAccess.restrictedUser() != null) {
            BranchAccess.require(companyOf(budget));
        }
        return budget;
    }

    /** Orçamentos anteriores à escolha de filial são da matriz. */
    private UUID companyOf(CorporateBudget budget) {
        return budget.getCompanyId() != null ? budget.getCompanyId() : headquartersId(budget.getTenantId());
    }

    private void audit(String action, CorporateBudget budget, Map<String, Object> details) {
        if (auditUseCase != null) {
            Map<String, Object> all = new HashMap<>(details);
            all.put("budgetNumber", budget.getBudgetNumber());
            auditUseCase.recordEvent(action, "BUDGET", budget.getId().toString(), all);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public CorporateBudget getBudget(UUID tenantId, UUID budgetId) {
        return requireAccess(tenantId, budgetRepository.findById(budgetId), budgetId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateBudget> listBudgets(UUID tenantId, int page, int size) {
        UserPrincipal restricted = BranchAccess.restrictedUser();
        if (restricted != null) {
            return budgetRepository.findAllByCompanies(tenantId, restricted.getCompanyIds(),
                    restricted.getCompanyIds().contains(headquartersId(tenantId)), page, size);
        }
        return budgetRepository.findAllByTenantId(tenantId, page, size);
    }

    @Override
    @Transactional(readOnly = true)
    public HistoryPage<CorporateBudget, BudgetStatus> searchBudgets(UUID tenantId, DateRange period, String text,
                                                                    BudgetStatus status, PageSlice slice) {
        Collection<UUID> companyIds = BranchAccess.restrictedCompanyIds();
        return budgetRepository.search(tenantId, period, text, status, companyIds,
                companyIds != null && companyIds.contains(headquartersId(tenantId)), slice);
    }

    @Override
    @Transactional
    public CorporateBudget submitForApproval(UUID tenantId, UUID budgetId) {
        CorporateBudget budget = loadForUpdate(tenantId, budgetId);
        budget.submitForApproval();
        CorporateBudget saved = budgetRepository.save(budget);
        audit("BUDGET_SUBMITTED", saved, Map.of());
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public List<OpenInvoice> findOpenInvoices(UUID tenantId, String document) {
        return orderRepository.findOpenTermInvoices(tenantId, document);
    }

    @Override
    @Transactional
    public CorporateBudget releaseLock(UUID tenantId, UUID budgetId, UUID releasedBy, String reason) {
        CorporateBudget budget = loadForUpdate(tenantId, budgetId);
        List<OpenInvoice> openInvoices = orderRepository.findOpenTermInvoices(tenantId, budget.getCnpj());
        if (openInvoices.isEmpty()) {
            throw new BusinessException("O cliente não tem boleto a prazo em aberto; não é preciso liberar.");
        }
        budget.releaseLock(releasedBy, reason);
        CorporateBudget saved = budgetRepository.save(budget);
        audit("BUDGET_LOCK_RELEASED", saved, Map.of(
                "reason", budget.getLockRelease().reason(),
                "openOrders", openInvoices.stream().map(OpenInvoice::orderNumber).toList()));
        return saved;
    }

    @Override
    @Transactional
    public CorporateBudget markMirrorSent(UUID tenantId, UUID budgetId) {
        CorporateBudget budget = loadForUpdate(tenantId, budgetId);
        budget.markMirrorSent();
        CorporateBudget saved = budgetRepository.save(budget);
        audit("BUDGET_MIRROR_SENT", saved, Map.of("email", saved.getContactEmail()));
        return saved;
    }

    @Override
    @Transactional
    public String issueApprovalToken(UUID tenantId, UUID budgetId) {
        CorporateBudget budget = loadForUpdate(tenantId, budgetId);
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        budget.sendToBuyer(new CorporateBudget.ApprovalLink(hash(token), Instant.now().plus(APPROVAL_LINK_DAYS, ChronoUnit.DAYS)));
        CorporateBudget saved = budgetRepository.save(budget);
        audit("BUDGET_SENT_TO_BUYER", saved, Map.of("email", saved.getContactEmail(),
                "expiresAt", saved.getApprovalLink().expiresAt().toString()));
        return token;
    }

    @Override
    @Transactional
    public CorporateBudget findByApprovalToken(UUID tenantId, String token) {
        return budgetRepository.findByApprovalTokenHashForUpdate(tenantId, hash(token))
                .filter(CorporateBudget::acceptsBuyerDecision)
                .orElseThrow(() -> new EntityNotFoundException("Este link venceu, já foi usado ou não existe. Peça um novo à loja."));
    }

    @Override
    @Transactional
    public CorporateBudget approveByBuyer(UUID tenantId, String token, String buyerName) {
        CorporateBudget budget = findByApprovalToken(tenantId, token);
        boolean openInvoices = hasOpenInvoices(budget);
        if (openInvoices && budget.getLockRelease() == null) {
            throw new BusinessException("Há um boleto anterior ainda não quitado. Depois do pagamento, abra este mesmo link "
                    + "para aprovar, ou fale com a loja.");
        }
        budget.approveByBuyer(buyerName, openInvoices);
        CorporateBudget saved = budgetRepository.save(budget);
        audit("BUDGET_APPROVED", saved, Map.of("approvedBy", "COMPRADOR", "buyerName", buyerName));
        return saved;
    }

    @Override
    @Transactional
    public CorporateBudget rejectByBuyer(UUID tenantId, String token, String buyerName, String reason) {
        CorporateBudget budget = findByApprovalToken(tenantId, token);
        budget.rejectByBuyer(buyerName, "Recusado pelo comprador" + (reason == null || reason.isBlank() ? "" : ": " + reason.trim()));
        CorporateBudget saved = budgetRepository.save(budget);
        audit("BUDGET_REJECTED", saved, Map.of("reason", saved.getRejectionReason(), "buyerName", buyerName));
        return saved;
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Aprova se o cliente não tem boleto a prazo em aberto (trava de inadimplência) ou se este orçamento foi liberado. */
    @Override
    @Transactional
    public CorporateBudget approveBudget(UUID tenantId, UUID budgetId) {
        CorporateBudget budget = loadForUpdate(tenantId, budgetId);
        budget.approve(hasOpenInvoices(budget));
        CorporateBudget saved = budgetRepository.save(budget);
        audit("BUDGET_APPROVED", saved, Map.of("approvedBy", "EQUIPE"));
        return saved;
    }

    private boolean hasOpenInvoices(CorporateBudget budget) {
        return !orderRepository.findOpenTermInvoices(budget.getTenantId(), budget.getCnpj()).isEmpty();
    }

    @Override
    @Transactional
    public CorporateBudget rejectBudget(UUID tenantId, UUID budgetId, String reason) {
        CorporateBudget budget = loadForUpdate(tenantId, budgetId);
        budget.reject(reason);
        CorporateBudget saved = budgetRepository.save(budget);
        audit("BUDGET_REJECTED", saved, Map.of("reason", reason));
        return saved;
    }

    @Override
    @Transactional
    public Order invoiceBudget(UUID tenantId, UUID budgetId) {
        return invoiceBudget(tenantId, budgetId, null, null);
    }

    /**
     * Faturamento do Orçamento Aprovado:
     * Converte em pedido formal faturado a prazo, dá baixa no estoque e gera boleto com vencimento editável.
     */
    @Override
    @Transactional
    public Order invoiceBudget(UUID tenantId, UUID budgetId, Integer dueDays, LocalDate dueDate) {
        CorporateBudget budget = loadForUpdate(tenantId, budgetId);
        if (budget.getStatus() != BudgetStatus.APROVADO) {
            throw new BusinessException("Apenas orçamentos aprovados podem ser faturados.");
        }
        if (budget.getShippingAddress() == null) {
            throw new BusinessException("Este orçamento é antigo e não tem endereço de entrega. Crie um novo com o endereço do cliente.");
        }
        // Dois orçamentos do mesmo cliente podem estar aprovados: só o primeiro faturado passa pela trava
        orderRepository.lockCustomerCredit(tenantId, budget.getCnpj());
        budget.requireCredit(hasOpenInvoices(budget));

        LocalDate today = LocalDate.now();
        LocalDate effectiveDueDate;
        if (dueDate != null) {
            effectiveDueDate = dueDate;
        } else if (dueDays != null && dueDays > 0) {
            effectiveDueDate = today.plusDays(dueDays);
        } else if (budget.getDueDate() != null && budget.getDueDate().isAfter(today)) {
            effectiveDueDate = budget.getDueDate();
        } else {
            effectiveDueDate = today.plusDays(Math.max(1, budget.getPaymentTermsDays()));
        }
        if (effectiveDueDate.isBefore(today) || effectiveDueDate.isAfter(today.plusYears(1))) {
            throw new BusinessException("O vencimento do boleto deve ficar entre hoje e um ano à frente.");
        }
        int effectiveDueDays = Math.max(1, (int) ChronoUnit.DAYS.between(today, effectiveDueDate));

        UUID fulfillmentCompanyId = companyOf(budget);

        // Verificar e debitar estoque para os itens do orçamento (expandindo kits)
        record BudgetStockDemand(UUID skuId, int quantity, String reasonSuffix, String label) {}
        List<BudgetStockDemand> expandedDemands = new ArrayList<>();
        Map<UUID, Integer> totalRequiredBySku = new LinkedHashMap<>();
        Map<UUID, String> labelBySku = new HashMap<>();

        for (CorporateBudgetItem item : budget.getItems()) {
            List<BundleItemJpaEntity> bundleItems = bundleItemRepository != null
                    ? bundleItemRepository.findAllByBundleSkuId(item.getSkuId())
                    : List.of();
            if (bundleItems.isEmpty()) {
                if (isDigital(item.getSkuId())) {
                    continue;
                }
                expandedDemands.add(new BudgetStockDemand(item.getSkuId(), item.getQuantity(), "", item.getProductTitle()));
                totalRequiredBySku.merge(item.getSkuId(), item.getQuantity(), Integer::sum);
                labelBySku.putIfAbsent(item.getSkuId(), item.getProductTitle());
            } else {
                for (BundleItemJpaEntity bi : bundleItems) {
                    if (isDigital(bi.getItemSkuId())) {
                        continue;
                    }
                    int qty = item.getQuantity() * Math.max(1, bi.getQuantity());
                    expandedDemands.add(new BudgetStockDemand(bi.getItemSkuId(), qty, " (Kit " + item.getSkuCode() + ")", item.getProductTitle()));
                    totalRequiredBySku.merge(bi.getItemSkuId(), qty, Integer::sum);
                    labelBySku.putIfAbsent(bi.getItemSkuId(), item.getProductTitle());
                }
            }
        }

        stockItemRepository.lockForUpdate(tenantId, List.of(fulfillmentCompanyId), totalRequiredBySku.keySet());
        for (Map.Entry<UUID, Integer> entry : totalRequiredBySku.entrySet()) {
            String label = labelBySku.getOrDefault(entry.getKey(), entry.getKey().toString());
            StockItemJpaEntity stock = stockItemRepository
                    .findByTenantIdAndCompanyIdAndSkuId(tenantId, fulfillmentCompanyId, entry.getKey())
                    .orElseThrow(() -> new BusinessException("Estoque não localizado para: " + label));
            if (stock.getQuantity() - stock.getReservedQuantity() < entry.getValue()) {
                throw new BusinessException("Estoque insuficiente para faturar item: " + label);
            }
        }

        for (BudgetStockDemand demand : expandedDemands) {
            StockItemJpaEntity stock = stockItemRepository
                    .findByTenantIdAndCompanyIdAndSkuId(tenantId, fulfillmentCompanyId, demand.skuId())
                    .orElseThrow(() -> new BusinessException("Estoque não localizado para: " + demand.label()));
            stock.setQuantity(stock.getQuantity() - demand.quantity());
            stock.setUpdatedAt(Instant.now());
            stockItemRepository.save(stock);

            StockMovementJpaEntity movement = StockMovementJpaEntity.builder()
                    .id(UUID.randomUUID())
                    .tenantId(tenantId)
                    .companyId(fulfillmentCompanyId)
                    .skuId(demand.skuId())
                    .movementType(MovementType.VENDA_ECOMMERCE.name())
                    .quantityChange(-demand.quantity())
                    .balanceAfter(stock.getQuantity())
                    .referenceId(budget.getId())
                    .reason("Faturamento a Prazo Orçamento " + budget.getBudgetNumber() + demand.reasonSuffix())
                    .createdAt(Instant.now())
                    .build();
            stockMovementRepository.save(movement);
        }

        // Criar Pedido correspondente
        String orderNumber = "PED-FAT-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + String.format("%04d", ThreadLocalRandom.current().nextInt(1000, 9999));

        List<OrderItem> orderItems = budget.getItems().stream().map(i -> new OrderItem(
                UUID.randomUUID(),
                i.getSkuId(),
                i.getSkuCode(),
                i.getProductTitle(),
                i.getQuantity(),
                i.getUnitPrice(),
                i.getDiscount(),
                i.getTotal(),
                "4901.99.00",
                "5102"
        )).toList();

        Order order = new Order(
                UUID.randomUUID(),
                tenantId,
                orderNumber,
                budget.getCustomerId(),
                budget.getCorporateName(),
                budget.getContactEmail(),
                budget.getCnpj(),
                budget.getContactPhone(),
                fulfillmentCompanyId,
                OrderStatus.FATURADO_A_PRAZO,
                budget.getSubtotal(),
                budget.getDiscount(),
                budget.getShippingAmount(),
                budget.getTotalAmount(),
                null, // a transportadora é definida no despacho
                null,
                null,
                null,
                budget.getShippingAddress(),
                orderItems,
                new ArrayList<>(),
                "Faturado a prazo conforme orçamento " + budget.getBudgetNumber() + " - Prazo " + effectiveDueDays + " dias",
                Instant.now(),
                Instant.now(),
                null,
                null,
                null,
                null
        );

        order.classifyAs(budget.getSaleType());

        // Criar Pagamento Faturado a Prazo (com data de vencimento editável e status PENDENTE)
        OrderPayment payment = new OrderPayment(
                UUID.randomUUID(),
                EcommercePaymentMethod.FATURAMENTO_A_PRAZO,
                PaymentGateway.PAGARME,
                null,
                PaymentStatus.PENDENTE,
                budget.getTotalAmount(),
                1,
                null,
                null,
                null,
                null,
                effectiveDueDate,
                null,
                null,
                Instant.now(),
                Instant.now(),
                null
        );
        order.addPayment(payment);

        // Atualizar orçamento para FATURADO
        budget.markAsInvoiced(order.getId());

        // Por último, com tudo já conferido: emitido o boleto, nada mais deveria desfazer esta transação. Se o Pagar.me
        // não responder, a venda fica faturada e a conferência automática completa o boleto (PaymentReconciliationJob).
        if (pagarmeGateway != null) {
            pagarmeGateway.validate(order, payment, null);
            PaymentTransactionResult boleto = pagarmeGateway.charge(order, payment, null);
            if (boleto.status() == PaymentStatus.RECUSADO) {
                throw new BusinessException("O boleto não foi emitido e o orçamento continua aprovado. " + boleto.errorMessage());
            }
            payment.applyGatewayData(boleto);
        }
        orderRepository.save(order);
        budgetRepository.save(budget);
        audit("BUDGET_INVOICED", budget, Map.of(
                "orderNumber", order.getOrderNumber(),
                "totalAmount", order.getTotalAmount(),
                "dueDate", effectiveDueDate.toString(),
                "lockReleased", budget.getLockRelease() != null));

        log.info("Orçamento {} faturado com sucesso em pedido {}. Vencimento: {}",
                budget.getBudgetNumber(), order.getOrderNumber(), effectiveDueDate);
        return order;
    }

    /** Livro digital não tem estoque. */
    private boolean isDigital(UUID skuId) {
        return skuRepository.findById(skuId).map(s -> "DIGITAL_EBOOK".equalsIgnoreCase(s.getBindingType())).orElse(false);
    }
}
