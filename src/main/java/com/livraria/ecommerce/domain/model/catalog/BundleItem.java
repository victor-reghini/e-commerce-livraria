package com.livraria.ecommerce.domain.model.catalog;

import java.math.BigDecimal;
import java.util.UUID;

public class BundleItem {

    private UUID id;
    private UUID tenantId;
    private UUID bundleSkuId;
    private UUID itemSkuId;
    private String itemSkuCode;
    private String itemTitle;
    private BigDecimal itemPrice;
    private String itemNcm;
    private String itemCfop;
    private int quantity;
    private BundleType bundleType;
    private BigDecimal discountPercentage;
    private BigDecimal fiscalAllocationPercentage;
    private BigDecimal fiscalAllocatedAmount;
    private UUID itemProductId;
    private String itemProductSlug;
    private String itemCoverUrl;
    private BigDecimal itemPromotionalPrice;

    public BundleItem(UUID id, UUID tenantId, UUID bundleSkuId, UUID itemSkuId, String itemSkuCode,
                      String itemTitle, BigDecimal itemPrice, String itemNcm, String itemCfop,
                      int quantity, BundleType bundleType, BigDecimal discountPercentage) {
        this(id, tenantId, bundleSkuId, itemSkuId, itemSkuCode, itemTitle, itemPrice, itemNcm, itemCfop,
                quantity, bundleType, discountPercentage, null, null, null, null, null, null);
    }

    public BundleItem(UUID id, UUID tenantId, UUID bundleSkuId, UUID itemSkuId, String itemSkuCode,
                      String itemTitle, BigDecimal itemPrice, String itemNcm, String itemCfop,
                      int quantity, BundleType bundleType, BigDecimal discountPercentage,
                      BigDecimal fiscalAllocationPercentage, BigDecimal fiscalAllocatedAmount) {
        this(id, tenantId, bundleSkuId, itemSkuId, itemSkuCode, itemTitle, itemPrice, itemNcm, itemCfop,
                quantity, bundleType, discountPercentage, fiscalAllocationPercentage, fiscalAllocatedAmount,
                null, null, null, null);
    }

    public BundleItem(UUID id, UUID tenantId, UUID bundleSkuId, UUID itemSkuId, String itemSkuCode,
                      String itemTitle, BigDecimal itemPrice, String itemNcm, String itemCfop,
                      int quantity, BundleType bundleType, BigDecimal discountPercentage,
                      BigDecimal fiscalAllocationPercentage, BigDecimal fiscalAllocatedAmount,
                      UUID itemProductId, String itemProductSlug, String itemCoverUrl,
                      BigDecimal itemPromotionalPrice) {
        this.id = id != null ? id : UUID.randomUUID();
        this.tenantId = tenantId;
        this.bundleSkuId = bundleSkuId;
        this.itemSkuId = itemSkuId;
        this.itemSkuCode = itemSkuCode;
        this.itemTitle = itemTitle;
        this.itemPrice = itemPrice != null ? itemPrice : BigDecimal.ZERO;
        this.itemNcm = itemNcm;
        this.itemCfop = itemCfop;
        this.quantity = Math.max(1, quantity);
        this.bundleType = bundleType != null ? bundleType : BundleType.DYNAMIC_VIRTUAL;
        this.discountPercentage = discountPercentage != null ? discountPercentage : BigDecimal.ZERO;
        this.fiscalAllocationPercentage = fiscalAllocationPercentage;
        this.fiscalAllocatedAmount = fiscalAllocatedAmount;
        this.itemProductId = itemProductId;
        this.itemProductSlug = itemProductSlug;
        this.itemCoverUrl = itemCoverUrl;
        this.itemPromotionalPrice = itemPromotionalPrice;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getBundleSkuId() { return bundleSkuId; }
    public UUID getItemSkuId() { return itemSkuId; }
    public String getItemSkuCode() { return itemSkuCode; }
    public String getItemTitle() { return itemTitle; }
    public BigDecimal getItemPrice() { return itemPrice; }
    public String getItemNcm() { return itemNcm; }
    public String getItemCfop() { return itemCfop; }
    public int getQuantity() { return quantity; }
    public BundleType getBundleType() { return bundleType; }
    public BigDecimal getDiscountPercentage() { return discountPercentage; }
    public BigDecimal getFiscalAllocationPercentage() { return fiscalAllocationPercentage; }
    public BigDecimal getFiscalAllocatedAmount() { return fiscalAllocatedAmount; }
    public UUID getItemProductId() { return itemProductId; }
    public String getItemProductSlug() { return itemProductSlug; }
    public String getItemCoverUrl() { return itemCoverUrl; }
    public BigDecimal getItemPromotionalPrice() { return itemPromotionalPrice; }
}

