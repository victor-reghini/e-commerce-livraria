package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataFairEventRepository extends JpaRepository<FairEventJpaEntity, UUID> {
    List<FairEventJpaEntity> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<FairEventJpaEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    Optional<FairEventJpaEntity> findByTenantIdAndCompanyId(UUID tenantId, UUID companyId);
}
