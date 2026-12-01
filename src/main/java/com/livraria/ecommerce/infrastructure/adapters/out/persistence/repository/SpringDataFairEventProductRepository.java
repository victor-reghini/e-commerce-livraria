package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventProductJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataFairEventProductRepository extends JpaRepository<FairEventProductJpaEntity, UUID> {
    List<FairEventProductJpaEntity> findAllByEventId(UUID eventId);
    List<FairEventProductJpaEntity> findAllByTenantIdAndEventId(UUID tenantId, UUID eventId);
    Optional<FairEventProductJpaEntity> findByEventIdAndSkuId(UUID eventId, UUID skuId);
}
