package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventDeviationJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataFairEventDeviationRepository extends JpaRepository<FairEventDeviationJpaEntity, UUID> {
    List<FairEventDeviationJpaEntity> findAllByEventIdOrderByCreatedAtDesc(UUID eventId);
    Optional<FairEventDeviationJpaEntity> findByIdAndEventId(UUID id, UUID eventId);

    @Query(value = "SELECT id FROM fair_event_deviations WHERE tenant_id = :tenantId AND id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UUID> lock(@Param("tenantId") UUID tenantId, @Param("id") UUID id);
}
