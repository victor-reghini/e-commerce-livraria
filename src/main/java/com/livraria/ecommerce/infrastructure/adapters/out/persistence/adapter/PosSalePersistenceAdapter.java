package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import com.livraria.ecommerce.domain.model.pos.NfceStatus;
import com.livraria.ecommerce.domain.model.pos.PaymentMethod;
import com.livraria.ecommerce.domain.model.pos.PosSale;
import com.livraria.ecommerce.domain.model.pos.PosSaleItem;
import com.livraria.ecommerce.domain.model.pos.PosSalePayment;
import com.livraria.ecommerce.domain.model.pos.SaleStatus;
import com.livraria.ecommerce.domain.port.out.PosSaleRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.PosSaleItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.PosSaleJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.PosSalePaymentJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPosSaleItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPosSalePaymentRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPosSaleRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class PosSalePersistenceAdapter implements PosSaleRepositoryPort {

    private static final int LOAD_CHUNK = 1000;

    private final SpringDataPosSaleRepository saleRepository;
    private final SpringDataPosSaleItemRepository itemRepository;
    private final SpringDataPosSalePaymentRepository paymentRepository;
    private final SpringDataSkuRepository skuRepository;
    private final SpringDataProductRepository productRepository;

    public PosSalePersistenceAdapter(SpringDataPosSaleRepository saleRepository,
                                    SpringDataPosSaleItemRepository itemRepository,
                                    SpringDataPosSalePaymentRepository paymentRepository,
                                    SpringDataSkuRepository skuRepository,
                                    SpringDataProductRepository productRepository) {
        this.saleRepository = saleRepository;
        this.itemRepository = itemRepository;
        this.paymentRepository = paymentRepository;
        this.skuRepository = skuRepository;
        this.productRepository = productRepository;
    }

    @Override
    @Transactional
    public void lock(UUID tenantId, UUID saleId) {
        saleRepository.lock(tenantId, saleId);
    }

    @Override
    @Transactional
    public PosSale save(PosSale sale) {
        PosSaleJpaEntity entity = saleRepository.findById(sale.getId()).orElse(null);
        if (entity == null) {
            entity = PosSaleJpaEntity.builder()
                    .id(sale.getId())
                    .tenantId(sale.getTenantId())
                    .companyId(sale.getCompanyId())
                    .shiftId(sale.getShiftId())
                    .saleNumber(sale.getSaleNumber())
                    .clientUuid(sale.getClientUuid())
                    .createdBy(sale.getCreatedBy())
                    .createdAt(sale.getCreatedAt())
                    .items(new ArrayList<>())
                    .payments(new ArrayList<>())
                    .build();
        } else {
            entity.getItems().clear();
            entity.getPayments().clear();
            saleRepository.saveAndFlush(entity);
        }

        entity.setCustomerName(sale.getCustomerName());
        entity.setCustomerCpfCnpj(sale.getCustomerCpfCnpj());
        entity.setSubtotal(sale.getSubtotal());
        entity.setDiscount(sale.getDiscount());
        entity.setTotal(sale.getTotal());
        entity.setTotalPaid(sale.getTotalPaid());
        entity.setChangeAmount(sale.getChangeAmount());
        entity.setStatus(sale.getStatus().name());
        entity.setNfceKey(sale.getNfceKey());
        entity.setNfceXml(sale.getNfceXml());
        entity.setNfceStatus(sale.getNfceStatus().name());
        entity.setUpdatedAt(sale.getUpdatedAt());

        for (PosSaleItem item : sale.getItems()) {
            entity.getItems().add(PosSaleItemJpaEntity.builder()
                    .id(item.getId())
                    .tenantId(sale.getTenantId())
                    .sale(entity)
                    .skuId(item.getSkuId())
                    .quantity(item.getQuantity())
                    .unitPrice(item.getUnitPrice())
                    .discount(item.getDiscount())
                    .subtotal(item.getSubtotal())
                    .createdAt(sale.getCreatedAt())
                    .build());
        }

        for (PosSalePayment payment : sale.getPayments()) {
            entity.getPayments().add(PosSalePaymentJpaEntity.builder()
                    .id(payment.getId())
                    .tenantId(sale.getTenantId())
                    .sale(entity)
                    .paymentMethod(payment.getPaymentMethod().name())
                    .amount(payment.getAmount())
                    .createdAt(sale.getCreatedAt())
                    .build());
        }

        saleRepository.saveAndFlush(entity);
        return findById(sale.getId()).orElse(sale);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PosSale> findById(UUID id) {
        UUID tenantId = TenantContext.getTenantId().orElse(null);
        Optional<PosSaleJpaEntity> entityOpt = tenantId != null
                ? saleRepository.findByTenantIdAndId(tenantId, id)
                : saleRepository.findById(id);

        return entityOpt.map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PosSale> findByClientUuid(UUID tenantId, UUID clientUuid) {
        return saleRepository.findByTenantIdAndClientUuid(tenantId, clientUuid).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PosSale> findBySaleNumber(UUID tenantId, String saleNumber) {
        return saleRepository.findByTenantIdAndSaleNumber(tenantId, saleNumber).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PosSale> findAllByIds(UUID tenantId, Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : toDomain(saleRepository.findAllByTenantIdAndIdIn(tenantId, ids));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PosSale> findAllByShiftId(UUID shiftId) {
        UUID tenantId = TenantContext.getTenantId().orElse(null);
        List<PosSaleJpaEntity> entities = saleRepository.findAllByTenantIdAndShiftIdOrderByCreatedAtDesc(tenantId, shiftId);
        return toDomain(entities);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PosSale> findAllByCompanyId(UUID tenantId, UUID companyId, int page, int size) {
        List<PosSaleJpaEntity> entities = saleRepository.findAllByTenantIdAndCompanyIdOrderByCreatedAtDesc(
                tenantId, companyId, PageRequest.of(Math.max(0, page), Math.max(1, size))
        );
        return toDomain(entities);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PosSale> findAllByCompanyId(UUID tenantId, UUID companyId) {
        return toDomain(saleRepository.findAllByTenantIdAndCompanyIdOrderByCreatedAtDesc(tenantId, companyId));
    }

    @Override
    @Transactional(readOnly = true)
    public SalesSum sumByCompanyId(UUID tenantId, UUID companyId) {
        SpringDataPosSaleRepository.UnitsRow units = saleRepository.sumUnits(tenantId, companyId);
        return new SalesSum(saleRepository.sumRevenue(tenantId, companyId),
                Math.toIntExact(units.getSold()), Math.toIntExact(units.getDonated()));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsNotCancelledWithSku(UUID tenantId, UUID companyId, UUID skuId) {
        return saleRepository.existsNotCancelledWithSku(tenantId, companyId, skuId);
    }

    private PosSale toDomain(PosSaleJpaEntity entity) {
        return toDomain(List.of(entity)).getFirst();
    }

    /** Busca itens, pagamentos e títulos em bloco: uma consulta por venda deixaria um evento grande lento. */
    private List<PosSale> toDomain(List<PosSaleJpaEntity> entities) {
        Map<UUID, List<PosSaleItemJpaEntity>> itemsBySale = new HashMap<>();
        Map<UUID, List<PosSalePaymentJpaEntity>> paymentsBySale = new HashMap<>();
        for (int from = 0; from < entities.size(); from += LOAD_CHUNK) {
            List<UUID> saleIds = entities.subList(from, Math.min(from + LOAD_CHUNK, entities.size())).stream()
                    .map(PosSaleJpaEntity::getId).toList();
            itemRepository.findAllBySaleIdIn(saleIds)
                    .forEach(i -> itemsBySale.computeIfAbsent(i.getSale().getId(), k -> new ArrayList<>()).add(i));
            paymentRepository.findAllBySaleIdIn(saleIds)
                    .forEach(p -> paymentsBySale.computeIfAbsent(p.getSale().getId(), k -> new ArrayList<>()).add(p));
        }

        List<UUID> skuIds = itemsBySale.values().stream().flatMap(List::stream)
                .map(PosSaleItemJpaEntity::getSkuId).distinct().toList();
        Map<UUID, SkuJpaEntity> skuMap = new HashMap<>();
        Map<UUID, String> titleByProductId = new HashMap<>();
        if (!skuIds.isEmpty()) {
            skuRepository.findAllByIdIn(skuIds).forEach(sku -> skuMap.put(sku.getId(), sku));
            productRepository.findAllById(skuMap.values().stream().map(SkuJpaEntity::getProductId).distinct().toList())
                    .forEach(p -> titleByProductId.put(p.getId(), p.getTitle()));
        }

        return entities.stream().map(entity -> toDomain(entity, itemsBySale.getOrDefault(entity.getId(), List.of()),
                paymentsBySale.getOrDefault(entity.getId(), List.of()), skuMap, titleByProductId)).toList();
    }

    private PosSale toDomain(PosSaleJpaEntity entity, List<PosSaleItemJpaEntity> itemEntities,
                             List<PosSalePaymentJpaEntity> paymentEntities,
                             Map<UUID, SkuJpaEntity> skuMap, Map<UUID, String> titleByProductId) {
        List<PosSaleItem> items = itemEntities.stream().map(i -> {
            SkuJpaEntity sku = skuMap.get(i.getSkuId());
            String skuCode = sku != null ? sku.getSkuCode() : i.getSkuId().toString();
            String title = sku != null ? titleByProductId.getOrDefault(sku.getProductId(), skuCode) : skuCode;

            return new PosSaleItem(
                    i.getId(),
                    i.getTenantId(),
                    entity.getId(),
                    i.getSkuId(),
                    skuCode,
                    title,
                    i.getQuantity(),
                    i.getUnitPrice(),
                    i.getDiscount(),
                    i.getSubtotal()
            );
        }).toList();

        List<PosSalePayment> payments = paymentEntities.stream().map(p -> new PosSalePayment(
                p.getId(),
                p.getTenantId(),
                entity.getId(),
                PaymentMethod.valueOf(p.getPaymentMethod()),
                p.getAmount()
        )).toList();

        return new PosSale(
                entity.getId(),
                entity.getTenantId(),
                entity.getCompanyId(),
                entity.getShiftId(),
                entity.getSaleNumber(),
                entity.getClientUuid(),
                entity.getCustomerName(),
                entity.getCustomerCpfCnpj(),
                entity.getSubtotal(),
                entity.getDiscount(),
                entity.getTotal(),
                entity.getTotalPaid(),
                entity.getChangeAmount(),
                SaleStatus.valueOf(entity.getStatus()),
                entity.getNfceKey(),
                entity.getNfceXml(),
                NfceStatus.valueOf(entity.getNfceStatus()),
                items,
                payments,
                entity.getCreatedBy(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}

