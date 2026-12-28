package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FiscalInvoiceJpaEntity;
import org.springframework.data.domain.Page;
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
public interface SpringDataFiscalInvoiceRepository extends JpaRepository<FiscalInvoiceJpaEntity, UUID> {

    Optional<FiscalInvoiceJpaEntity> findByAccessKey(String accessKey);

    /** A nota mais recente: depois de um cancelamento, o pedido pode ter outra. */
    Optional<FiscalInvoiceJpaEntity> findFirstByOrderIdOrderByCreatedAtDesc(UUID orderId);

    Optional<FiscalInvoiceJpaEntity> findFirstBySaleIdOrderByCreatedAtDesc(UUID saleId);

    List<FiscalInvoiceJpaEntity> findAllByTenantIdAndOrderIdInAndStatusNotOrderByCreatedAt(
            UUID tenantId, Collection<UUID> orderIds, String status);

    Page<FiscalInvoiceJpaEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);

    Page<FiscalInvoiceJpaEntity> findByTenantIdAndCompanyIdInOrderByCreatedAtDesc(
            UUID tenantId, Collection<UUID> companyIds, Pageable pageable);

    /** Filtro vazio em :model ou :status traz todos. */
    @Query("""
        SELECT i FROM FiscalInvoiceJpaEntity i
        WHERE i.tenantId = :tenantId
          AND i.createdAt >= :start AND i.createdAt < :end
          AND (:model = '' OR i.model = :model)
          AND (:status = '' OR i.status = :status)
          AND (:allCompanies = TRUE OR i.companyId IN :companyIds)
        ORDER BY i.createdAt DESC, i.id DESC
    """)
    List<FiscalInvoiceJpaEntity> search(@Param("tenantId") UUID tenantId,
                                        @Param("start") Instant start,
                                        @Param("end") Instant end,
                                        @Param("model") String model,
                                        @Param("status") String status,
                                        @Param("allCompanies") boolean allCompanies,
                                        @Param("companyIds") Collection<UUID> companyIds,
                                        Pageable pageable);

    @Query("""
        SELECT i.model AS model, i.status AS status, COUNT(i) AS quantity, COALESCE(SUM(i.totalAmount), 0) AS amount
        FROM FiscalInvoiceJpaEntity i
        WHERE i.tenantId = :tenantId
          AND i.createdAt >= :start AND i.createdAt < :end
          AND (:allCompanies = TRUE OR i.companyId IN :companyIds)
        GROUP BY i.model, i.status
    """)
    List<TotalsRow> totals(@Param("tenantId") UUID tenantId,
                           @Param("start") Instant start,
                           @Param("end") Instant end,
                           @Param("allCompanies") boolean allCompanies,
                           @Param("companyIds") Collection<UUID> companyIds);

    interface TotalsRow {
        String getModel();
        String getStatus();
        long getQuantity();
        BigDecimal getAmount();
    }
}
