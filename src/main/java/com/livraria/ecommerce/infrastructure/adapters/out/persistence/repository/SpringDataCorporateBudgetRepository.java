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
}

