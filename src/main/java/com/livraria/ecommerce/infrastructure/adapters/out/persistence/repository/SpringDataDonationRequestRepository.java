package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.domain.model.ecommerce.DonationStatus;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.DonationRequestJpaEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SpringDataDonationRequestRepository extends JpaRepository<DonationRequestJpaEntity, UUID> {

    List<DonationRequestJpaEntity> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<DonationRequestJpaEntity> findAllByTenantIdAndStatusOrderByCreatedAtDesc(UUID tenantId, DonationStatus status);

    List<DonationRequestJpaEntity> findAllByTenantIdAndCustomerIdOrderByCreatedAtDesc(UUID tenantId, UUID customerId);

    boolean existsByTenantIdAndCustomerIdAndSkuIdAndStatus(UUID tenantId, UUID customerId, UUID skuId, DonationStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM DonationRequestJpaEntity d WHERE d.tenantId = :tenantId AND d.id = :id")
    Optional<DonationRequestJpaEntity> findByIdForUpdate(@Param("tenantId") UUID tenantId, @Param("id") UUID id);
}
