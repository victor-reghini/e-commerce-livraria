package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventDayClosingJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataFairEventDayClosingRepository extends JpaRepository<FairEventDayClosingJpaEntity, UUID> {
    List<FairEventDayClosingJpaEntity> findAllByEventIdOrderByClosedAtDesc(UUID eventId);
    List<FairEventDayClosingJpaEntity> findAllByEventIdAndClosingDateOrderByClosedAtDesc(UUID eventId, LocalDate closingDate);
    Optional<FairEventDayClosingJpaEntity> findByEventIdAndClosingDateAndReopenedAtIsNull(UUID eventId, LocalDate closingDate);
    boolean existsByEventIdAndClosingDateAndReopenedAtIsNull(UUID eventId, LocalDate closingDate);
}
