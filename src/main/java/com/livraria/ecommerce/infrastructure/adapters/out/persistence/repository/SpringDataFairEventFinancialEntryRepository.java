package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventFinancialEntryJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataFairEventFinancialEntryRepository extends JpaRepository<FairEventFinancialEntryJpaEntity, UUID> {
    List<FairEventFinancialEntryJpaEntity> findAllByEventIdOrderByCreatedAtAsc(UUID eventId);
    Optional<FairEventFinancialEntryJpaEntity> findByIdAndEventId(UUID id, UUID eventId);
}
