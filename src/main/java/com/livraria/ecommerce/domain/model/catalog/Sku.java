package com.livraria.ecommerce.domain.model.catalog;

import com.livraria.ecommerce.domain.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class Sku {

    private UUID id;
    private UUID tenantId;
    private UUID productId;
    private String skuCode;
    private String barcode;
    private String isbn;
    private BindingType bindingType;
    private Integer editionYear;
    private String volume;
    private Integer pages;
    private String catalogingSheetText;
    private int weightGrams;
    private Dimensions dimensions;
    private BigDecimal price;
    private Promotion promotion;
    private BigDecimal costPrice;
    private String ncm;
    private String cfop;
    private boolean active;
    private List<BundleItem> bundleItems;
    private EbookMetadata ebookMetadata;
    private List<ProductImage> images;
    private Instant createdAt;
    private Instant updatedAt;
    private SkuDistribution distribution = SkuDistribution.VENDA;

    public Sku(UUID id, UUID tenantId, UUID productId, String skuCode, String barcode, String isbn,
               BindingType bindingType, Integer editionYear, String volume, Integer pages,
               String catalogingSheetText, int weightGrams, Dimensions dimensions,
               BigDecimal price, BigDecimal promotionalPrice, BigDecimal costPrice,
               String ncm, String cfop, boolean active, List<BundleItem> bundleItems,
               EbookMetadata ebookMetadata, List<ProductImage> images,
               Instant createdAt, Instant updatedAt) {
        this.id = id != null ? id : UUID.randomUUID();
        this.tenantId = tenantId;
        this.productId = productId;
        this.skuCode = skuCode;
        this.barcode = barcode;
        this.isbn = IsbnValidator.clean(isbn);
        this.bindingType = bindingType != null ? bindingType : BindingType.BROCHURA;
        this.editionYear = editionYear;
        this.volume = volume;
        this.pages = pages;
        this.catalogingSheetText = catalogingSheetText;
        this.weightGrams = Math.max(0, weightGrams);
        this.dimensions = dimensions != null ? dimensions : Dimensions.zero();
        this.price = price != null ? price : BigDecimal.ZERO;
        this.promotion = Promotion.withoutDeadline(promotionalPrice);
        this.costPrice = costPrice != null ? costPrice : BigDecimal.ZERO;
        this.ncm = ncm != null ? ncm : "4901.99.00";
        this.cfop = cfop != null ? cfop : "5102";
        this.active = active;
        this.bundleItems = bundleItems != null ? new ArrayList<>(bundleItems) : new ArrayList<>();
        this.ebookMetadata = ebookMetadata;
        this.images = images != null ? new ArrayList<>(images) : new ArrayList<>();
        this.createdAt = createdAt != null ? createdAt : Instant.now();
        this.updatedAt = updatedAt != null ? updatedAt : Instant.now();

        validate();
    }

    private void validate() {
        if (skuCode == null || skuCode.isBlank()) {
            throw new IllegalArgumentException("O código SKU é obrigatório.");
        }
        if (price == null || price.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("O Preço de Capa do SKU não pode ser negativo.");
        }
        if (isbn != null && !isbn.isBlank() && !IsbnValidator.isValid(isbn)) {
            throw new BusinessException("O ISBN informado (" + isbn + ") é inválido segundo a norma internacional.");
        }
    }

    public boolean isBundle() {
        return !bundleItems.isEmpty();
    }

    public boolean isEbook() {
        return ebookMetadata != null || bindingType == BindingType.DIGITAL_EBOOK;
    }

    public BigDecimal getEffectivePrice() {
        return promotion.effectivePrice(price, Promotion.today());
    }

    /**
     * Calcula o saldo virtual disponível para este SKU.
     * Para kits dinâmicos, a disponibilidade é o mínimo entre os saldos dos itens constituintes
     * dividido pela quantidade necessária de cada item no kit.
     */
    public int calculateVirtualStock(Map<UUID, Integer> stockBySkuId) {
        if (!isBundle()) {
            return stockBySkuId != null ? stockBySkuId.getOrDefault(this.id, 0) : 0;
        }

        // Se algum item é físico pré-montado, pode ter saldo direto no estoque
        boolean hasDynamicVirtual = bundleItems.stream()
                .anyMatch(item -> item.getBundleType() == BundleType.DYNAMIC_VIRTUAL);

        if (!hasDynamicVirtual) {
            return stockBySkuId != null ? stockBySkuId.getOrDefault(this.id, 0) : 0;
        }

        if (stockBySkuId == null || stockBySkuId.isEmpty()) {
            return 0;
        }

        int maxKits = Integer.MAX_VALUE;
        for (BundleItem item : bundleItems) {
            int availableUnits = stockBySkuId.getOrDefault(item.getItemSkuId(), 0);
            int possible = availableUnits / item.getQuantity();
            if (possible < maxKits) {
                maxKits = possible;
            }
        }
        return Math.max(0, maxKits == Integer.MAX_VALUE ? 0 : maxKits);
    }

    /**
     * Decompõe o valor faturado do Kit para emissão de NF-e / NFC-e,
     * aplicando o rateio proporcional com NCM e CFOP específicos de cada componente.
     */
    public List<FiscalDecompositionItem> decomposeBundleForFiscal(BigDecimal invoicedTotal) {
        if (!isBundle()) {
            return List.of(new FiscalDecompositionItem(
                    this.id,
                    this.skuCode,
                    "Item Padrão",
                    1,
                    this.price,
                    invoicedTotal,
                    invoicedTotal,
                    this.ncm,
                    this.cfop
            ));
        }

        if (invoicedTotal == null || invoicedTotal.compareTo(BigDecimal.ZERO) <= 0) {
            invoicedTotal = getEffectivePrice();
        }
        invoicedTotal = invoicedTotal.setScale(2, RoundingMode.HALF_UP);

        int count = bundleItems.size();
        BigDecimal[] lineTotals = new BigDecimal[count];

        boolean hasCustomAmount = bundleItems.stream().anyMatch(it -> it.getFiscalAllocatedAmount() != null);
        boolean hasCustomPct = bundleItems.stream().anyMatch(it -> it.getFiscalAllocationPercentage() != null);

        BigDecimal customAmountSum = BigDecimal.ZERO;
        if (hasCustomAmount) {
            for (BundleItem item : bundleItems) {
                if (item.getFiscalAllocatedAmount() != null && item.getFiscalAllocatedAmount().compareTo(BigDecimal.ZERO) > 0) {
                    customAmountSum = customAmountSum.add(item.getFiscalAllocatedAmount().setScale(2, RoundingMode.HALF_UP));
                }
            }
        }

        if (hasCustomAmount && customAmountSum.compareTo(invoicedTotal) == 0) {
            for (int i = 0; i < count; i++) {
                BigDecimal amt = bundleItems.get(i).getFiscalAllocatedAmount();
                lineTotals[i] = (amt != null && amt.compareTo(BigDecimal.ZERO) > 0)
                        ? amt.setScale(2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            }
        } else {
            BigDecimal[] weights = new BigDecimal[count];
            BigDecimal totalWeight = BigDecimal.ZERO;

            if (hasCustomAmount && customAmountSum.compareTo(BigDecimal.ZERO) > 0) {
                for (int i = 0; i < count; i++) {
                    BigDecimal amt = bundleItems.get(i).getFiscalAllocatedAmount();
                    weights[i] = (amt != null && amt.compareTo(BigDecimal.ZERO) > 0) ? amt : BigDecimal.ZERO;
                    totalWeight = totalWeight.add(weights[i]);
                }
            } else if (hasCustomPct) {
                for (int i = 0; i < count; i++) {
                    BigDecimal pct = bundleItems.get(i).getFiscalAllocationPercentage();
                    weights[i] = (pct != null && pct.compareTo(BigDecimal.ZERO) > 0) ? pct : BigDecimal.ZERO;
                    totalWeight = totalWeight.add(weights[i]);
                }
            }

            if (totalWeight.compareTo(BigDecimal.ZERO) <= 0) {
                for (int i = 0; i < count; i++) {
                    BundleItem item = bundleItems.get(i);
                    weights[i] = item.getItemPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
                    if (weights[i].compareTo(BigDecimal.ZERO) < 0) {
                        weights[i] = BigDecimal.ZERO;
                    }
                    totalWeight = totalWeight.add(weights[i]);
                }
            }

            if (totalWeight.compareTo(BigDecimal.ZERO) <= 0) {
                for (int i = 0; i < count; i++) {
                    weights[i] = BigDecimal.ONE;
                }
                totalWeight = BigDecimal.valueOf(count);
            }

            BigDecimal sumRounded = BigDecimal.ZERO;
            for (int i = 0; i < count; i++) {
                lineTotals[i] = invoicedTotal.multiply(weights[i]).divide(totalWeight, 2, RoundingMode.HALF_UP);
                sumRounded = sumRounded.add(lineTotals[i]);
            }

            BigDecimal diff = invoicedTotal.subtract(sumRounded);
            if (diff.compareTo(BigDecimal.ZERO) != 0) {
                int targetIdx = -1;
                for (int i = count - 1; i >= 0; i--) {
                    if (lineTotals[i].add(diff).compareTo(BigDecimal.ZERO) >= 0
                            && (lineTotals[i].compareTo(BigDecimal.ZERO) > 0 || diff.compareTo(BigDecimal.ZERO) > 0)) {
                        targetIdx = i;
                        break;
                    }
                }
                if (targetIdx < 0) {
                    targetIdx = 0;
                    for (int i = 1; i < count; i++) {
                        if (lineTotals[i].compareTo(lineTotals[targetIdx]) > 0) {
                            targetIdx = i;
                        }
                    }
                }
                lineTotals[targetIdx] = lineTotals[targetIdx].add(diff);
            }
        }

        List<FiscalDecompositionItem> results = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            BundleItem item = bundleItems.get(i);
            BigDecimal lineProportionalTotal = lineTotals[i];
            BigDecimal unitPrice = lineProportionalTotal.divide(BigDecimal.valueOf(item.getQuantity()), 2, RoundingMode.HALF_UP);

            results.add(new FiscalDecompositionItem(
                    item.getItemSkuId(),
                    item.getItemSkuCode(),
                    item.getItemTitle(),
                    item.getQuantity(),
                    item.getItemPrice(),
                    unitPrice,
                    lineProportionalTotal,
                    item.getItemNcm(),
                    item.getItemCfop()
            ));
        }

        return results;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getProductId() { return productId; }
    public String getSkuCode() { return skuCode; }
    public String getBarcode() { return barcode; }
    public String getIsbn() { return isbn; }
    public BindingType getBindingType() { return bindingType; }
    public Integer getEditionYear() { return editionYear; }
    public String getVolume() { return volume; }
    public Integer getPages() { return pages; }
    public String getCatalogingSheetText() { return catalogingSheetText; }
    public int getWeightGrams() { return weightGrams; }
    public Dimensions getDimensions() { return dimensions; }
    public BigDecimal getPrice() { return price; }
    /** Promoção cadastrada, mesmo agendada ou encerrada. Para o preço que vale hoje, use getActivePromotionalPrice. */
    public Promotion getPromotion() { return promotion; }
    public BigDecimal getActivePromotionalPrice() { return promotion.activePrice(price); }
    public BigDecimal getCostPrice() { return costPrice; }
    public String getNcm() { return ncm; }
    public String getCfop() { return cfop; }
    public boolean isActive() { return active; }
    public List<BundleItem> getBundleItems() { return Collections.unmodifiableList(bundleItems); }
    public EbookMetadata getEbookMetadata() { return ebookMetadata; }
    public List<ProductImage> getImages() { return Collections.unmodifiableList(images); }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    /**
     * promotionalPrice: nulo mantém a promoção cadastrada (quem edita outros dados não a apaga sem querer);
     * igual ao cadastrado mantém também o período; outro valor vira promoção sem prazo, e zero encerra a promoção.
     */
    public void updateDetails(String barcode, String isbn, BindingType bindingType, Integer editionYear,
                              String volume, Integer pages, String catalogingSheetText, int weightGrams,
                              Dimensions dimensions, BigDecimal price, BigDecimal promotionalPrice,
                              BigDecimal costPrice, String ncm, String cfop, boolean active) {
        this.barcode = barcode;
        this.isbn = IsbnValidator.clean(isbn);
        this.bindingType = bindingType != null ? bindingType : this.bindingType;
        this.editionYear = editionYear;
        this.volume = volume;
        this.pages = pages;
        this.catalogingSheetText = catalogingSheetText;
        this.weightGrams = Math.max(0, weightGrams);
        this.dimensions = dimensions != null ? dimensions : this.dimensions;
        this.price = price != null ? price : this.price;
        if (promotionalPrice != null && !promotion.samePriceAs(promotionalPrice)) {
            this.promotion = promotionalPrice.signum() > 0 ? Promotion.withoutDeadline(promotionalPrice) : Promotion.NONE;
        }
        this.costPrice = costPrice != null ? costPrice : this.costPrice;
        this.ncm = ncm != null ? ncm : this.ncm;
        this.cfop = cfop != null ? cfop : this.cfop;
        this.active = active;
        this.updatedAt = Instant.now();
        validate();
    }

    public void setPromotion(Promotion promotion) {
        this.promotion = promotion != null ? promotion : Promotion.NONE;
    }

    public SkuDistribution getDistribution() { return distribution; }

    public void setDistribution(SkuDistribution distribution) {
        this.distribution = distribution != null ? distribution : SkuDistribution.VENDA;
    }

    public void setBundleItems(List<BundleItem> items) {
        this.bundleItems = items != null ? new ArrayList<>(items) : new ArrayList<>();
        this.updatedAt = Instant.now();
    }

    public void setEbookMetadata(EbookMetadata metadata) {
        this.ebookMetadata = metadata;
        this.updatedAt = Instant.now();
    }
}

