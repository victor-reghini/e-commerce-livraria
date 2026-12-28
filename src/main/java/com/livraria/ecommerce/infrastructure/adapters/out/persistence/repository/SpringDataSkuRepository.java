package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.domain.model.catalog.SkuDistribution;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataSkuRepository extends JpaRepository<SkuJpaEntity, UUID> {
    Optional<SkuJpaEntity> findByTenantIdAndSkuCode(UUID tenantId, String skuCode);
    Optional<SkuJpaEntity> findByTenantIdAndBarcode(UUID tenantId, String barcode);
    Optional<SkuJpaEntity> findByTenantIdAndIsbn(UUID tenantId, String isbn);
    List<SkuJpaEntity> findAllByProductId(UUID productId);
    List<SkuJpaEntity> findAllByIdIn(List<UUID> ids);

    /** Dos SKUs informados, os que podem ser vendidos na loja: variação e produto ativos, e não reservados para doação ou download gratuito. */
    @Query("""
        SELECT s.id FROM SkuJpaEntity s JOIN ProductJpaEntity p ON p.id = s.productId
        WHERE s.id IN :ids AND s.active = true AND p.active = true
          AND (s.distribution IS NULL OR s.distribution = VENDA)
        """)
    List<UUID> findSellableIds(@Param("ids") List<UUID> ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SkuJpaEntity e SET e.active = :active, e.updatedAt = CURRENT_TIMESTAMP WHERE e.id = :id")
    void setActive(@Param("id") UUID id, @Param("active") boolean active);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SkuJpaEntity e SET e.distribution = :distribution, e.updatedAt = CURRENT_TIMESTAMP WHERE e.id = :id")
    void setDistribution(@Param("id") UUID id, @Param("distribution") SkuDistribution distribution);
}
