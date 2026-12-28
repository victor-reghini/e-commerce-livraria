package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.common.Totals;
import com.livraria.ecommerce.domain.model.ecommerce.BudgetStatus;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudgetItem;
import com.livraria.ecommerce.domain.model.ecommerce.OrderType;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.port.out.CorporateBudgetRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CorporateBudgetItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CorporateBudgetJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCorporateBudgetItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCorporateBudgetRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class CorporateBudgetPersistenceAdapter implements CorporateBudgetRepositoryPort {

    private final SpringDataCorporateBudgetRepository budgetRepository;
    private final SpringDataCorporateBudgetItemRepository itemRepository;

    public CorporateBudgetPersistenceAdapter(SpringDataCorporateBudgetRepository budgetRepository,
                                             SpringDataCorporateBudgetItemRepository itemRepository) {
        this.budgetRepository = budgetRepository;
        this.itemRepository = itemRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CorporateBudget> findById(UUID id) {
        return budgetRepository.findById(id).map(this::toDomain);
    }

    @Override
    @Transactional
    public Optional<CorporateBudget> findByIdForUpdate(UUID id) {
        return budgetRepository.findByIdForUpdate(id).map(this::toDomain);
    }

    @Override
    @Transactional
    public Optional<CorporateBudget> findByApprovalTokenHashForUpdate(UUID tenantId, String tokenHash) {
        return budgetRepository.findByApprovalTokenHashForUpdate(tenantId, tokenHash).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateBudget> findAllByCompanies(UUID tenantId, Collection<UUID> companyIds, boolean includeUnassigned,
                                                    int page, int size) {
        return budgetRepository.findAllByCompanies(tenantId, companyIds, includeUnassigned, PageRequest.of(page, size))
                .stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CorporateBudget> findByTenantIdAndBudgetNumber(UUID tenantId, String budgetNumber) {
        return budgetRepository.findByTenantIdAndBudgetNumber(tenantId, budgetNumber).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateBudget> findAllByTenantId(UUID tenantId, int page, int size) {
        return budgetRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId, PageRequest.of(page, size))
                .stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateBudget> findAllByIds(UUID tenantId, Collection<UUID> ids) {
        return ids.isEmpty() ? List.of()
                : budgetRepository.findAllByTenantIdAndIdIn(tenantId, ids).stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public HistoryPage<CorporateBudget, BudgetStatus> search(UUID tenantId, DateRange period, String text, BudgetStatus status,
                                                             Collection<UUID> companyIds, boolean includeUnassigned,
                                                             PageSlice slice) {
        String pattern = LikePattern.contains(text);
        String document = LikePattern.document(text);
        boolean allCompanies = companyIds == null;
        Collection<UUID> companies = allCompanies ? List.of() : companyIds;
        List<CorporateBudget> items = budgetRepository.search(tenantId, period.start(), period.endExclusive(), pattern, document,
                        allCompanies, companies, includeUnassigned, status == null ? "" : status.name(),
                        PageRequest.of(slice.page(), slice.size()))
                .stream().map(this::toDomain).toList();
        long matches = 0;
        Map<BudgetStatus, Totals> totals = new EnumMap<>(BudgetStatus.class);
        for (var row : budgetRepository.totals(tenantId, period.start(), period.endExclusive(), pattern, document,
                allCompanies, companies, includeUnassigned)) {
            BudgetStatus rowStatus = BudgetStatus.valueOf(row.getStatus());
            totals.put(rowStatus, new Totals(row.getQuantity(), row.getAmount()));
            if (status == null || status == rowStatus) {
                matches += row.getMatches();
            }
        }
        return new HistoryPage<>(items, matches, totals);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateBudget> findAllByTenantIdAndCnpj(UUID tenantId, String cnpj) {
        String cleanCnpj = cnpj != null ? cnpj.replaceAll("\\D", "") : "";
        return budgetRepository.findAllByTenantIdAndCnpjOrderByCreatedAtDesc(tenantId, cleanCnpj)
                .stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional
    public CorporateBudget save(CorporateBudget budget) {
        ShippingAddress addr = budget.getShippingAddress();
        CorporateBudget.LockRelease release = budget.getLockRelease();
        CorporateBudget.ApprovalLink link = budget.getApprovalLink();
        CorporateBudget.BuyerDecision decision = budget.getBuyerDecision();
        CorporateBudgetJpaEntity entity = CorporateBudgetJpaEntity.builder()
                .id(budget.getId())
                .tenantId(budget.getTenantId())
                .budgetNumber(budget.getBudgetNumber())
                .customerId(budget.getCustomerId())
                .corporateName(budget.getCorporateName())
                .tradeName(budget.getTradeName())
                .cnpj(budget.getCnpj())
                .stateRegistration(budget.getStateRegistration())
                .contactName(budget.getContactName())
                .contactEmail(budget.getContactEmail())
                .contactPhone(budget.getContactPhone())
                .status(budget.getStatus().name())
                .subtotal(budget.getSubtotal())
                .discount(budget.getDiscount())
                .shippingAmount(budget.getShippingAmount())
                .totalAmount(budget.getTotalAmount())
                .paymentTermsDays(budget.getPaymentTermsDays())
                .dueDate(budget.getDueDate())
                .notes(budget.getNotes())
                .rejectionReason(budget.getRejectionReason())
                .invoicedOrderId(budget.getInvoicedOrderId())
                .createdAt(budget.getCreatedAt())
                .updatedAt(budget.getUpdatedAt())
                .approvedAt(budget.getApprovedAt())
                .companyId(budget.getCompanyId())
                .shippingAddressStreet(addr != null ? addr.street() : null)
                .shippingAddressNumber(addr != null ? addr.number() : null)
                .shippingAddressComplement(addr != null ? addr.complement() : null)
                .shippingAddressNeighborhood(addr != null ? addr.neighborhood() : null)
                .shippingAddressCity(addr != null ? addr.city() : null)
                .shippingAddressState(addr != null ? addr.state() : null)
                .shippingAddressZipCode(addr != null ? addr.zipCode() : null)
                .mirrorSentAt(budget.getMirrorSentAt())
                .lockReleasedAt(release != null ? release.releasedAt() : null)
                .lockReleasedBy(release != null ? release.releasedBy() : null)
                .lockReleaseReason(release != null ? release.reason() : null)
                .saleType(budget.getSaleType().name())
                .approvalTokenHash(link != null ? link.tokenHash() : null)
                .approvalTokenExpiresAt(link != null ? link.expiresAt() : null)
                .buyerDecisionAt(decision != null ? decision.decidedAt() : null)
                .buyerDecisionName(decision != null ? decision.name() : null)
                .build();

        // Os filhos vão pela coleção do agregado (cascade + orphanRemoval): salvá-los à parte faz o merge do pai, com a
        // coleção vazia, apagar do banco todos os filhos existentes a cada atualização.
        for (CorporateBudgetItem item : budget.getItems()) {
            CorporateBudgetItemJpaEntity itemEntity = CorporateBudgetItemJpaEntity.builder()
                    .id(item.getId())
                    .tenantId(budget.getTenantId())
                    .budget(entity)
                    .skuId(item.getSkuId())
                    .skuCode(item.getSkuCode())
                    .productTitle(item.getProductTitle())
                    .quantity(item.getQuantity())
                    .unitPrice(item.getUnitPrice())
                    .discount(item.getDiscount())
                    .total(item.getTotal())
                    .build();
            entity.getItems().add(itemEntity);
        }
        budgetRepository.save(entity);

        return budget;
    }

    private CorporateBudget toDomain(CorporateBudgetJpaEntity entity) {
        List<CorporateBudgetItemJpaEntity> itemEntities = itemRepository.findAllByTenantIdAndBudgetId(entity.getTenantId(), entity.getId());
        List<CorporateBudgetItem> domainItems = itemEntities.stream().map(i -> new CorporateBudgetItem(
                i.getId(),
                i.getSkuId(),
                i.getSkuCode(),
                i.getProductTitle(),
                i.getQuantity(),
                i.getUnitPrice(),
                i.getDiscount(),
                i.getTotal()
        )).toList();

        CorporateBudget budget = new CorporateBudget(
                entity.getId(),
                entity.getTenantId(),
                entity.getBudgetNumber(),
                entity.getCustomerId(),
                entity.getCorporateName(),
                entity.getTradeName(),
                entity.getCnpj(),
                entity.getStateRegistration(),
                entity.getContactName(),
                entity.getContactEmail(),
                entity.getContactPhone(),
                BudgetStatus.valueOf(entity.getStatus()),
                entity.getSubtotal(),
                entity.getDiscount(),
                entity.getShippingAmount(),
                entity.getTotalAmount(),
                entity.getPaymentTermsDays(),
                entity.getDueDate(),
                entity.getNotes(),
                entity.getRejectionReason(),
                entity.getInvoicedOrderId(),
                domainItems,
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getApprovedAt()
        );
        budget.deliverFrom(entity.getCompanyId(), entity.getShippingAddressStreet() == null ? null : new ShippingAddress(
                entity.getShippingAddressStreet(),
                entity.getShippingAddressNumber(),
                entity.getShippingAddressComplement(),
                entity.getShippingAddressNeighborhood(),
                entity.getShippingAddressCity(),
                entity.getShippingAddressState(),
                entity.getShippingAddressZipCode()));
        budget.restore(entity.getMirrorSentAt(), entity.getLockReleasedAt() == null ? null : new CorporateBudget.LockRelease(
                entity.getLockReleaseReason(), entity.getLockReleasedBy(), entity.getLockReleasedAt()),
                entity.getApprovalTokenHash() == null ? null : new CorporateBudget.ApprovalLink(
                        entity.getApprovalTokenHash(), entity.getApprovalTokenExpiresAt()),
                entity.getBuyerDecisionAt() == null ? null : new CorporateBudget.BuyerDecision(
                        entity.getBuyerDecisionName(), entity.getBuyerDecisionAt()));
        budget.classifyAs(OrderType.valueOf(entity.getSaleType()));
        return budget;
    }
}

