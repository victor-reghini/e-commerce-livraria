package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.PosSaleJpaEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataPosSaleRepository extends JpaRepository<PosSaleJpaEntity, UUID> {

    Optional<PosSaleJpaEntity> findByTenantIdAndId(UUID tenantId, UUID id);

    Optional<PosSaleJpaEntity> findByTenantIdAndClientUuid(UUID tenantId, UUID clientUuid);

    Optional<PosSaleJpaEntity> findByTenantIdAndSaleNumber(UUID tenantId, String saleNumber);

    List<PosSaleJpaEntity> findAllByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);

    List<PosSaleJpaEntity> findAllByTenantIdAndShiftIdOrderByCreatedAtDesc(UUID tenantId, UUID shiftId);

    List<PosSaleJpaEntity> findAllByTenantIdAndCompanyIdOrderByCreatedAtDesc(UUID tenantId, UUID companyId, Pageable pageable);

    List<PosSaleJpaEntity> findAllByTenantIdAndCompanyIdOrderByCreatedAtDesc(UUID tenantId, UUID companyId);

    @Query("SELECT COALESCE(SUM(s.total), 0) FROM PosSaleJpaEntity s "
            + "WHERE s.tenantId = :tenantId AND s.companyId = :companyId AND s.status <> 'CANCELADA'")
    BigDecimal sumRevenue(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId);

    interface UnitsRow {
        long getSold();
        long getDonated();
    }

    @Query("SELECT COALESCE(SUM(CASE WHEN i.unitPrice > 0 THEN i.quantity ELSE 0 END), 0) AS sold, "
            + "COALESCE(SUM(CASE WHEN i.unitPrice > 0 THEN 0 ELSE i.quantity END), 0) AS donated "
            + "FROM PosSaleItemJpaEntity i JOIN i.sale s "
            + "WHERE s.tenantId = :tenantId AND s.companyId = :companyId AND s.status <> 'CANCELADA'")
    UnitsRow sumUnits(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId);

    @Query("SELECT COUNT(i) > 0 FROM PosSaleItemJpaEntity i JOIN i.sale s "
            + "WHERE s.tenantId = :tenantId AND s.companyId = :companyId AND i.skuId = :skuId AND s.status <> 'CANCELADA'")
    boolean existsNotCancelledWithSku(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId, @Param("skuId") UUID skuId);

    @Query(value = "SELECT id FROM pos_sales WHERE tenant_id = :tenantId AND id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UUID> lock(@Param("tenantId") UUID tenantId, @Param("id") UUID id);

    // Leituras enxutas para a conferência diária (sem limite de quantidade nem carga das vendas completas)

    interface SaleRow {
        UUID getId();
        String getStatus();
        BigDecimal getTotal();
        Instant getCreatedAt();
    }

    interface PaymentRow {
        UUID getSaleId();
        String getPaymentMethod();
        BigDecimal getAmount();
    }

    interface ItemRow {
        UUID getSkuId();
        int getQuantity();
        BigDecimal getUnitPrice();
        BigDecimal getSubtotal();
    }

    @Query("SELECT s.id AS id, s.status AS status, s.total AS total, s.createdAt AS createdAt FROM PosSaleJpaEntity s "
            + "WHERE s.tenantId = :tenantId AND s.companyId = :companyId AND s.createdAt >= :from AND s.createdAt < :to")
    List<SaleRow> findSaleRows(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId,
                               @Param("from") Instant from, @Param("to") Instant to);

    @Query("SELECT s.id AS saleId, p.paymentMethod AS paymentMethod, p.amount AS amount FROM PosSalePaymentJpaEntity p JOIN p.sale s "
            + "WHERE s.tenantId = :tenantId AND s.companyId = :companyId AND s.createdAt >= :from AND s.createdAt < :to")
    List<PaymentRow> findPaymentRows(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId,
                                     @Param("from") Instant from, @Param("to") Instant to);

    @Query("SELECT i.skuId AS skuId, i.quantity AS quantity, i.unitPrice AS unitPrice, i.subtotal AS subtotal "
            + "FROM PosSaleItemJpaEntity i JOIN i.sale s "
            + "WHERE s.tenantId = :tenantId AND s.companyId = :companyId AND s.createdAt >= :from AND s.createdAt < :to "
            + "AND s.status <> 'CANCELADA'")
    List<ItemRow> findSoldItemRows(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId,
                                   @Param("from") Instant from, @Param("to") Instant to);
}

