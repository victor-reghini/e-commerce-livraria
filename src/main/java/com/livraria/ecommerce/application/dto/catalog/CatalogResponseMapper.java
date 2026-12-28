package com.livraria.ecommerce.application.dto.catalog;

import com.livraria.ecommerce.domain.model.catalog.EbookMetadata;
import com.livraria.ecommerce.domain.model.catalog.Product;
import com.livraria.ecommerce.domain.model.catalog.ProductImage;
import com.livraria.ecommerce.domain.model.catalog.Sku;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Converte modelos de domínio do catálogo para DTOs HTTP enriquecidos com capas, e-books e anexos.
 */
public final class CatalogResponseMapper {

    private static final String PREVIEW_PREFIX = "Sumário / Prévia (PDF):";
    private static final String COMPLEMENT_PREFIX = "Arquivos Complementares (E-book):";

    private CatalogResponseMapper() {}

    public static CatalogDto.ProductResponse toProductResponse(Product product, Function<Sku, Integer> stockResolver) {
        List<CatalogDto.AuthorResponse> authors = product.getAuthors().stream()
                .map(a -> new CatalogDto.AuthorResponse(a.getAuthorId(), a.getAuthorName(), a.getRole(), a.getDisplayOrder()))
                .toList();

        List<CatalogDto.SkuResponse> skus = product.getSkus().stream()
                .map(s -> toSkuResponse(s, stockResolver != null ? stockResolver.apply(s) : null))
                .toList();

        Map<UUID, CatalogDto.ProductImageResponse> uniqueImages = new LinkedHashMap<>();
        for (CatalogDto.SkuResponse sku : skus) {
            if (sku.images() != null) {
                for (CatalogDto.ProductImageResponse img : sku.images()) {
                    uniqueImages.putIfAbsent(img.id(), img);
                }
            }
        }
        List<CatalogDto.ProductImageResponse> productImages = new ArrayList<>(uniqueImages.values());
        String coverUrl = resolveCoverUrl(productImages);

        return new CatalogDto.ProductResponse(
                product.getId(),
                product.getTenantId(),
                product.getTitle(),
                product.getSubtitle(),
                product.getSlug(),
                product.getSynopsis(),
                product.getCategoryId(),
                product.getCategoryName(),
                product.getPublisherId(),
                product.getPublisherName(),
                product.getProductType(),
                product.isActive(),
                authors,
                skus,
                coverUrl,
                productImages
        );
    }

    public static CatalogDto.SkuResponse toSkuResponse(Sku sku, Integer stock) {
        List<CatalogDto.BundleItemResponse> bundleResponses = sku.getBundleItems().stream()
                .map(bi -> new CatalogDto.BundleItemResponse(
                        bi.getItemSkuId(),
                        bi.getItemSkuCode(),
                        bi.getItemTitle(),
                        bi.getItemPrice(),
                        bi.getQuantity(),
                        bi.getBundleType(),
                        bi.getDiscountPercentage(),
                        bi.getFiscalAllocationPercentage(),
                        bi.getFiscalAllocatedAmount(),
                        bi.getItemProductId(),
                        bi.getItemProductSlug(),
                        bi.getItemCoverUrl(),
                        bi.getItemPromotionalPrice()
                ))
                .toList();

        List<CatalogDto.ProductImageResponse> images = sku.getImages().stream()
                .map(CatalogResponseMapper::toImageResponse)
                .toList();
        String coverUrl = resolveCoverUrl(images);

        EbookMetadata em = sku.getEbookMetadata();
        CatalogDto.EbookMetadataResponse ebookResponse = em != null
                ? new CatalogDto.EbookMetadataResponse(
                        em.getId(),
                        em.getFileS3Key(),
                        em.getFileFormat(),
                        em.getFileSizeBytes(),
                        em.isDrmEnabled(),
                        extractFileName(em.getFileS3Key())
                )
                : null;

        List<CatalogDto.AttachmentResponse> attachments = parseAttachments(sku.getCatalogingSheetText());

        return new CatalogDto.SkuResponse(
                sku.getId(),
                sku.getTenantId(),
                sku.getProductId(),
                sku.getSkuCode(),
                sku.getBarcode(),
                sku.getIsbn(),
                sku.getBindingType(),
                sku.getEditionYear(),
                sku.getVolume(),
                sku.getPages(),
                sku.getCatalogingSheetText(),
                sku.getWeightGrams(),
                sku.getDimensions(),
                sku.getPrice(),
                sku.getActivePromotionalPrice(),
                sku.getCostPrice(),
                sku.getNcm(),
                sku.getCfop(),
                sku.isActive(),
                sku.isBundle(),
                sku.isEbook(),
                bundleResponses,
                stock,
                coverUrl,
                images,
                ebookResponse,
                attachments,
                sku.getDistribution()
        );
    }

    private static CatalogDto.ProductImageResponse toImageResponse(ProductImage img) {
        return new CatalogDto.ProductImageResponse(
                img.getId(),
                img.getSkuId(),
                img.getImageUrl(),
                img.getS3Key(),
                img.isPrimary(),
                img.getDisplayOrder()
        );
    }

    private static String resolveCoverUrl(List<CatalogDto.ProductImageResponse> images) {
        if (images == null || images.isEmpty()) {
            return null;
        }
        return images.stream()
                .filter(CatalogDto.ProductImageResponse::primary)
                .findFirst()
                .orElse(images.get(0))
                .imageUrl();
    }

    private static List<CatalogDto.AttachmentResponse> parseAttachments(String sheetText) {
        if (sheetText == null || sheetText.isBlank()) {
            return List.of();
        }
        List<CatalogDto.AttachmentResponse> attachments = new ArrayList<>();
        for (String rawLine : sheetText.split("\\R")) {
            String line = rawLine.trim();
            if (line.startsWith(PREVIEW_PREFIX)) {
                String url = line.substring(PREVIEW_PREFIX.length()).trim();
                if (!url.isBlank()) {
                    String fileName = extractFileName(url);
                    String label = fileName.toLowerCase().contains("certificado")
                            ? "Certificado / Documento (PDF)"
                            : "Sumário / Prévia (PDF)";
                    attachments.add(new CatalogDto.AttachmentResponse(label, "PREVIEW_PDF", url, null, fileName));
                }
            } else if (line.startsWith(COMPLEMENT_PREFIX)) {
                String keysRaw = line.substring(COMPLEMENT_PREFIX.length()).trim();
                for (String keyPart : keysRaw.split(",")) {
                    String key = keyPart.trim();
                    if (!key.isBlank()) {
                        String fileName = extractFileName(key);
                        attachments.add(new CatalogDto.AttachmentResponse(fileName, "EBOOK_COMPLEMENT", null, key, fileName));
                    }
                }
            }
        }
        return attachments;
    }

    private static String extractFileName(String pathOrUrl) {
        if (pathOrUrl == null || pathOrUrl.isBlank()) {
            return "";
        }
        int queryIdx = pathOrUrl.indexOf('?');
        String clean = queryIdx >= 0 ? pathOrUrl.substring(0, queryIdx) : pathOrUrl;
        int slashIdx = clean.lastIndexOf('/');
        return slashIdx >= 0 ? clean.substring(slashIdx + 1) : clean;
    }
}
