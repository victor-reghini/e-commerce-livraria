package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.StockMovementJpaEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface SpringDataStockMovementRepository extends JpaRepository<StockMovementJpaEntity, UUID> {

    List<StockMovementJpaEntity> findAllByTenantIdAndCompanyIdAndSkuIdOrderByCreatedAtDesc(UUID tenantId, UUID companyId, UUID skuId);

    List<StockMovementJpaEntity> findAllByTenantIdAndCompanyIdOrderByCreatedAtDesc(UUID tenantId, UUID companyId, Pageable pageable);

    @Query("SELECT m.skuId AS skuId, SUM(ABS(m.quantityChange)) AS quantity FROM StockMovementJpaEntity m "
            + "WHERE m.tenantId = :tenantId AND m.companyId = :companyId AND m.movementType IN ('VENDA_PDV', 'VENDA_ECOMMERCE') "
            + "GROUP BY m.skuId")
    List<SkuQuantity> soldBySku(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId);

    interface SkuQuantity {
        UUID getSkuId();
        long getQuantity();
    }

    /**
     * Saldo físico no fim de um período: saldo atual menos o que se movimentou depois. A correção ou o cancelamento
     * posterior de uma venda conta no período da venda, para bater com a quantidade vendida nele. Reserva não é saída.
     */
    @Query(value = """
        SELECT x.sku_id AS "skuId", SUM(x.quantity) AS "quantity" FROM (
            SELECT si.sku_id, si.quantity FROM stock_items si
            WHERE si.tenant_id = :tenantId AND si.company_id = :companyId
            UNION ALL
            SELECT m.sku_id, -m.quantity_change FROM stock_movements m
            WHERE m.tenant_id = :tenantId AND m.company_id = :companyId AND m.created_at >= :until
              AND m.movement_type NOT IN ('RESERVA', 'CANCELAMENTO_RESERVA', 'LIBERACAO_RESERVA')
              AND NOT EXISTS (SELECT 1 FROM pos_sales s WHERE s.id = m.reference_id AND s.created_at < :until)
        ) x GROUP BY x.sku_id
        """, nativeQuery = true)
    List<SkuQuantity> stockAt(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId, @Param("until") Instant until);

    /** Unidades que saíram do estoque pelas vendas do período, já com kits abertos em seus itens e cancelamentos descontados. */
    @Query(value = """
        SELECT m.sku_id AS "skuId", -SUM(m.quantity_change) AS "quantity"
        FROM stock_movements m JOIN pos_sales s ON s.id = m.reference_id
        WHERE m.tenant_id = :tenantId AND m.company_id = :companyId
          AND s.created_at >= :from AND s.created_at < :to
        GROUP BY m.sku_id
        """, nativeQuery = true)
    List<SkuQuantity> stockOutBySales(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId,
                                      @Param("from") Instant from, @Param("to") Instant to);
}

