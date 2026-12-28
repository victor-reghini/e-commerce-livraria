package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.OrderJpaEntity;
import jakarta.persistence.LockModeType;
import com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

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

    List<OrderJpaEntity> findAllByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);

    /** Pedidos não cancelados sem nota ativa: nenhuma foi emitida ou todas foram canceladas. */
    @Query("""
        SELECT o FROM OrderJpaEntity o
        WHERE o.tenantId = :tenantId
          AND o.status <> 'CANCELADO'
          AND (:allCompanies = TRUE OR o.originCompanyId IN :companyIds)
          AND NOT EXISTS (SELECT 1 FROM FiscalInvoiceJpaEntity i WHERE i.orderId = o.id AND i.status <> 'CANCELADA')
        ORDER BY o.createdAt DESC, o.id DESC
    """)
    Page<OrderJpaEntity> findAwaitingInvoice(@Param("tenantId") UUID tenantId,
                                             @Param("allCompanies") boolean allCompanies,
                                             @Param("companyIds") Collection<UUID> companyIds,
                                             Pageable pageable);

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

    /** Trava de inadimplência: boletos de venda a prazo do cliente que ainda não foram quitados. */
    @Query("""
        SELECT new com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice(o.id, o.orderNumber, p.amount, p.boletoDueDate)
        FROM OrderPaymentJpaEntity p
        JOIN p.order o
        WHERE o.tenantId = :tenantId
          AND o.customerDocument = :document
          AND o.status <> 'CANCELADO'
          AND p.paymentMethod = 'FATURAMENTO_A_PRAZO'
          AND p.status NOT IN ('PAGO', 'CANCELADO', 'ESTORNADO')
        ORDER BY p.boletoDueDate
    """)
    List<OpenInvoice> findOpenTermInvoices(@Param("tenantId") UUID tenantId, @Param("document") String document);

    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))) AS trava", nativeQuery = true)
    Integer lockByKey(@Param("key") String key);
}
