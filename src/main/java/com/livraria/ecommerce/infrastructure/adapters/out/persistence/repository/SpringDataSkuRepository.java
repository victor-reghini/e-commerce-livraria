package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.application.dto.catalog.SkuPromotionRow;
import com.livraria.ecommerce.domain.model.catalog.SkuDistribution;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataSkuRepository extends JpaRepository<SkuJpaEntity, UUID> {
    Optional<SkuJpaEntity> findByTenantIdAndSkuCode(UUID tenantId, String skuCode);
    Optional<SkuJpaEntity> findByTenantIdAndBarcode(UUID tenantId, String barcode);
    Optional<SkuJpaEntity> findByTenantIdAndIsbn(UUID tenantId, String isbn);
    List<SkuJpaEntity> findAllByIdIn(Collection<UUID> ids);
    List<SkuJpaEntity> findAllByProductIdInOrderByCreatedAtAscIdAsc(Collection<UUID> productIds);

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

    /** Todas as variações da loja com os dados da Central de Promoções, sem carregar entidades, kits e imagens. */
    @Query("""
        SELECT new com.livraria.ecommerce.application.dto.catalog.SkuPromotionRow(
            s.id, p.id, p.title, s.skuCode, s.isbn, s.barcode, s.bindingType, s.volume,
            c.id, c.name, e.id, e.name, s.price, s.promotionalPrice, s.promotionStartsOn, s.promotionEndsOn,
            s.active, p.active)
        FROM SkuJpaEntity s JOIN ProductJpaEntity p ON p.id = s.productId
        LEFT JOIN CategoryJpaEntity c ON c.id = p.categoryId
        LEFT JOIN PublisherJpaEntity e ON e.id = p.publisherId
        WHERE s.tenantId = :tenantId
        ORDER BY p.title, s.skuCode
        """)
    List<SkuPromotionRow> findPromotionRows(@Param("tenantId") UUID tenantId);

    /** Grava só a promoção: salvar a variação inteira desfaria uma edição feita ao mesmo tempo no Catálogo. */
    @Modifying
    @Query("""
        UPDATE SkuJpaEntity s SET s.promotionalPrice = :price, s.promotionStartsOn = :startsOn,
            s.promotionEndsOn = :endsOn, s.updatedAt = CURRENT_TIMESTAMP
        WHERE s.id = :id AND s.tenantId = :tenantId
        """)
    void updatePromotion(@Param("tenantId") UUID tenantId, @Param("id") UUID id, @Param("price") BigDecimal price,
                         @Param("startsOn") LocalDate startsOn, @Param("endsOn") LocalDate endsOn);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SkuJpaEntity e SET e.distribution = :distribution, e.updatedAt = CURRENT_TIMESTAMP WHERE e.id = :id")
    void setDistribution(@Param("id") UUID id, @Param("distribution") SkuDistribution distribution);
}
