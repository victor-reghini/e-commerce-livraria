package com.livraria.ecommerce.application.dto.catalog;

import com.livraria.ecommerce.domain.model.catalog.Promotion;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** O que a Central de Promoções precisa saber de cada variação, lido de uma vez só (ver SpringDataSkuRepository). */
public record SkuPromotionRow(
        UUID skuId,
        UUID productId,
        String title,
        String skuCode,
        String isbn,
        String barcode,
        String bindingType,
        String volume,
        UUID categoryId,
        String categoryName,
        UUID publisherId,
        String publisherName,
        BigDecimal price,
        BigDecimal promotionalPrice,
        LocalDate startsOn,
        LocalDate endsOn,
        boolean skuActive,
        boolean productActive
) {
    public Promotion promotion() {
        return new Promotion(promotionalPrice, startsOn, endsOn);
    }
}
