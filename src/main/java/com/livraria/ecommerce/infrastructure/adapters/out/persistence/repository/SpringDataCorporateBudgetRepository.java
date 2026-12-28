package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CorporateBudgetJpaEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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
public interface SpringDataCorporateBudgetRepository extends JpaRepository<CorporateBudgetJpaEntity, UUID> {
    Optional<CorporateBudgetJpaEntity> findByTenantIdAndBudgetNumber(UUID tenantId, String budgetNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM CorporateBudgetJpaEntity b WHERE b.id = :id")
    Optional<CorporateBudgetJpaEntity> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM CorporateBudgetJpaEntity b WHERE b.tenantId = :tenantId AND b.approvalTokenHash = :tokenHash")
    Optional<CorporateBudgetJpaEntity> findByApprovalTokenHashForUpdate(@Param("tenantId") UUID tenantId,
                                                                        @Param("tokenHash") String tokenHash);

    /** Orçamentos das filiais informadas; os antigos, sem filial, contam como da matriz (:includeUnassigned). */
    @Query("""
        SELECT b FROM CorporateBudgetJpaEntity b
        WHERE b.tenantId = :tenantId
          AND (b.companyId IN :companyIds OR (:includeUnassigned = true AND b.companyId IS NULL))
        ORDER BY b.createdAt DESC
    """)
    Page<CorporateBudgetJpaEntity> findAllByCompanies(@Param("tenantId") UUID tenantId,
                                                      @Param("companyIds") Collection<UUID> companyIds,
                                                      @Param("includeUnassigned") boolean includeUnassigned,
                                                      Pageable pageable);

    Page<CorporateBudgetJpaEntity> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    List<CorporateBudgetJpaEntity> findAllByTenantIdAndCnpjOrderByCreatedAtDesc(UUID tenantId, String cnpj);

    /** Filtro vazio em :status traz todos. */
    @Query("""
        SELECT b FROM CorporateBudgetJpaEntity b
        WHERE b.tenantId = :tenantId
          AND b.createdAt >= :start AND b.createdAt < :end
          AND (:status = '' OR b.status = :status)
          AND (LOWER(CONCAT(b.budgetNumber, ' ', b.corporateName)) LIKE LOWER(:text) ESCAPE '\\'
               OR REPLACE(REPLACE(REPLACE(b.cnpj, '.', ''), '/', ''), '-', '') LIKE :document)
          AND (:allCompanies = TRUE OR b.companyId IN :companyIds OR (:includeUnassigned = TRUE AND b.companyId IS NULL))
        ORDER BY b.createdAt DESC, b.id DESC
    """)
    List<CorporateBudgetJpaEntity> search(@Param("tenantId") UUID tenantId,
                                          @Param("start") Instant start,
                                          @Param("end") Instant end,
                                          @Param("text") String text,
                                          @Param("document") String document,
                                          @Param("allCompanies") boolean allCompanies,
                                          @Param("companyIds") Collection<UUID> companyIds,
                                          @Param("includeUnassigned") boolean includeUnassigned,
                                          @Param("status") String status,
                                          Pageable pageable);

    /** Totais de todo o período por situação, e quantos também atendem ao texto. */
    @Query("""
        SELECT b.status AS status, COUNT(b) AS quantity, COALESCE(SUM(b.totalAmount), 0) AS amount,
               SUM(CASE WHEN (LOWER(CONCAT(b.budgetNumber, ' ', b.corporateName)) LIKE LOWER(:text) ESCAPE '\\'
               OR REPLACE(REPLACE(REPLACE(b.cnpj, '.', ''), '/', ''), '-', '') LIKE :document) THEN 1 ELSE 0 END) AS matches
        FROM CorporateBudgetJpaEntity b
        WHERE b.tenantId = :tenantId
          AND b.createdAt >= :start AND b.createdAt < :end
          AND (:allCompanies = TRUE OR b.companyId IN :companyIds OR (:includeUnassigned = TRUE AND b.companyId IS NULL))
        GROUP BY b.status
    """)
    List<TotalsRow> totals(@Param("tenantId") UUID tenantId,
                           @Param("start") Instant start,
                           @Param("end") Instant end,
                           @Param("text") String text,
                           @Param("document") String document,
                           @Param("allCompanies") boolean allCompanies,
                           @Param("companyIds") Collection<UUID> companyIds,
                           @Param("includeUnassigned") boolean includeUnassigned);

    List<CorporateBudgetJpaEntity> findAllByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);

    interface TotalsRow {
        String getStatus();
        long getQuantity();
        BigDecimal getAmount();
        long getMatches();
    }
}
