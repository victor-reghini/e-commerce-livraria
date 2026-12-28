package com.livraria.ecommerce.application.dto.catalog;

import com.livraria.ecommerce.domain.model.catalog.Promotion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class PromotionDto {

    private PromotionDto() {}

    public record Filter(String query, Promotion.Status status, UUID categoryId, UUID publisherId) {}

    public record Item(
            UUID skuId,
            UUID productId,
            String title,
            String skuCode,
            String isbn,
            String bindingType,
            String volume,
            String categoryName,
            String publisherName,
            BigDecimal price,
            BigDecimal promotionalPrice,
            BigDecimal discountPercentage,
            LocalDate startsOn,
            LocalDate endsOn,
            Promotion.Status status,
            boolean forSale
    ) {}

    /** @param counts quantas variações há em cada situação, com os demais filtros aplicados */
    public record ItemPage(List<Item> items, long totalItems, int page, int size, Map<Promotion.Status, Long> counts) {}

    /**
     * Nova promoção de uma variação: com promotionalPrice ou com discountPercentage (sobre o Preço de Capa).
     * Sem nenhum dos dois, encerra a promoção.
     */
    public record Change(
            @NotNull UUID skuId,
            BigDecimal promotionalPrice,
            BigDecimal discountPercentage,
            LocalDate startsOn,
            LocalDate endsOn
    ) {}

    public record UpdateRequest(@NotEmpty @Size(max = 10000) List<@Valid @NotNull Change> items) {}

    public record UpdateResult(int updated, int unchanged) {}

    public enum ImportAction { SEM_MUDANCA, DEFINIR, ENCERRAR }

    /** Linha da planilha já conferida. Com error preenchido, action e skuId podem ser nulos. */
    public record ImportRow(
            int line,
            UUID skuId,
            String code,
            String title,
            BigDecimal price,
            BigDecimal currentPromotionalPrice,
            LocalDate currentStartsOn,
            LocalDate currentEndsOn,
            BigDecimal promotionalPrice,
            LocalDate startsOn,
            LocalDate endsOn,
            ImportAction action,
            String warning,
            String error
    ) {}

    public record ImportPreview(int totalRows, int changes, int unchanged, int errors, List<ImportRow> rows) {}

    public record ExportFile(String fileName, String contentType, byte[] content) {}
}
