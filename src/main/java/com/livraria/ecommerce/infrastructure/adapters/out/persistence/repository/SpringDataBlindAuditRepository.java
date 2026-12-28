package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.BlindAuditJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataBlindAuditRepository extends JpaRepository<BlindAuditJpaEntity, UUID> {

    Optional<BlindAuditJpaEntity> findByTenantIdAndId(UUID tenantId, UUID id);

    Optional<BlindAuditJpaEntity> findByTenantIdAndCode(UUID tenantId, String code);

    List<BlindAuditJpaEntity> findAllByTenantIdAndCompanyIdOrderByCreatedAtDesc(UUID tenantId, UUID companyId);

    @Query(value = "SELECT id FROM blind_audits WHERE tenant_id = :tenantId AND id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UUID> lock(@Param("tenantId") UUID tenantId, @Param("id") UUID id);
}
