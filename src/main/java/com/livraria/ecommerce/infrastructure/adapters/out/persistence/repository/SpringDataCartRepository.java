package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CartJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataCartRepository extends JpaRepository<CartJpaEntity, UUID> {

    @Query(value = """
            SELECT CAST(id AS varchar) FROM carts
            WHERE tenant_id = :tenantId
              AND (customer_id = CAST(:customerId AS uuid) OR (customer_id IS NULL AND session_id = CAST(:sessionId AS varchar)))
            ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<String> lockCarts(@Param("tenantId") UUID tenantId, @Param("sessionId") String sessionId, @Param("customerId") UUID customerId);

    Optional<CartJpaEntity> findFirstByTenantIdAndSessionIdAndCustomerIdIsNullOrderByUpdatedAtDesc(UUID tenantId, String sessionId);
    Optional<CartJpaEntity> findFirstByTenantIdAndCustomerIdOrderByUpdatedAtDesc(UUID tenantId, UUID customerId);
}

