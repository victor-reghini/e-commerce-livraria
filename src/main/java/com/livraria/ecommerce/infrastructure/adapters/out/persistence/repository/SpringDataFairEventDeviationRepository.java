package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventDeviationJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataFairEventDeviationRepository extends JpaRepository<FairEventDeviationJpaEntity, UUID> {
    List<FairEventDeviationJpaEntity> findAllByEventIdOrderByCreatedAtDesc(UUID eventId);
    Optional<FairEventDeviationJpaEntity> findByIdAndEventId(UUID id, UUID eventId);
}
