package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.OrderJpaEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataOrderRepository extends JpaRepository<OrderJpaEntity, UUID> {

    Optional<OrderJpaEntity> findByTenantIdAndOrderNumber(UUID tenantId, String orderNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OrderJpaEntity o WHERE o.id = :id")
    Optional<OrderJpaEntity> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT o FROM OrderJpaEntity o
        WHERE o.tenantId = :tenantId
          AND o.id IN (SELECT p.order.id FROM OrderPaymentJpaEntity p
                       WHERE p.tenantId = :tenantId
                         AND (p.gatewayTransactionId IN :gatewayTransactionIds OR p.gatewayChargeId IN :gatewayTransactionIds))
    """)
    Optional<OrderJpaEntity> findByGatewayTransactionIdsForUpdate(
            @Param("tenantId") UUID tenantId,
            @Param("gatewayTransactionIds") Collection<String> gatewayTransactionIds);

    List<OrderJpaEntity> findAllByTenantIdAndCustomerIdOrderByCreatedAtDesc(UUID tenantId, UUID customerId);

    Page<OrderJpaEntity> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);

    List<OrderJpaEntity> findAllByTenantIdAndStatusOrderByCreatedAtDesc(UUID tenantId, String status);

    @Query("""
        SELECT COUNT(i) > 0
        FROM OrderItemJpaEntity i
        JOIN i.order o
        WHERE o.tenantId = :tenantId
          AND o.customerId = :customerId
          AND o.status IN ('PAGO', 'FATURADO_A_PRAZO', 'EM_SEPARACAO', 'ENVIADO', 'ENTREGUE')
          AND (i.skuId = :skuId
               OR i.skuId IN (SELECT b.bundleSkuId FROM BundleItemJpaEntity b
                              WHERE b.tenantId = :tenantId AND b.itemSkuId = :skuId))
    """)
    boolean hasPurchased(@Param("tenantId") UUID tenantId,
                         @Param("customerId") UUID customerId,
                         @Param("skuId") UUID skuId);

    /**
     * Trava de Inadimplência:
     * Retorna true se houver qualquer parcela/boleto não pago cuja data de vencimento seja anterior a hoje.
     */
    @Query("""
        SELECT COUNT(p) > 0
        FROM OrderPaymentJpaEntity p
        JOIN p.order o
        WHERE o.tenantId = :tenantId
          AND o.customerDocument = :document
          AND p.status != 'PAGO'
          AND p.boletoDueDate IS NOT NULL
          AND p.boletoDueDate < :today
    """)
    boolean hasOverdueInvoices(@Param("tenantId") UUID tenantId,
                               @Param("document") String document,
                               @Param("today") LocalDate today);
}

