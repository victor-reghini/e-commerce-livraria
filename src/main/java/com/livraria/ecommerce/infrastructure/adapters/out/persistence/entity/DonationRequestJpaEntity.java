package com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity;

import com.livraria.ecommerce.domain.model.ecommerce.DonationRequest;
import com.livraria.ecommerce.domain.model.ecommerce.DonationStatus;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "donation_requests")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DonationRequestJpaEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_name", nullable = false)
    private String customerName;

    @Column(name = "customer_email", nullable = false)
    private String customerEmail;

    @Column(name = "customer_document", nullable = false)
    private String customerDocument;

    @Column(name = "customer_phone")
    private String customerPhone;

    @Column(name = "sku_id", nullable = false)
    private UUID skuId;

    @Column(name = "sku_code", nullable = false)
    private String skuCode;

    @Column(name = "product_title", nullable = false)
    private String productTitle;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private boolean digital;

    private String message;

    @Enumerated(EnumType.STRING)
    @Column(name = "shipping_carrier")
    private ShippingCarrier shippingCarrier;

    @Enumerated(EnumType.STRING)
    @Column(name = "shipping_service")
    private ShippingService shippingService;

    @Column(name = "shipping_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal shippingAmount;

    @Column(name = "address_street")
    private String addressStreet;

    @Column(name = "address_number")
    private String addressNumber;

    @Column(name = "address_complement")
    private String addressComplement;

    @Column(name = "address_neighborhood")
    private String addressNeighborhood;

    @Column(name = "address_city")
    private String addressCity;

    @Column(name = "address_state")
    private String addressState;

    @Column(name = "address_zip")
    private String addressZip;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DonationStatus status;

    @Column(name = "rejection_reason")
    private String rejectionReason;

    @Column(name = "decided_by")
    private String decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "order_id")
    private UUID orderId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public DonationRequest toDomain() {
        ShippingAddress address = digital ? null : new ShippingAddress(addressStreet, addressNumber, addressComplement,
                addressNeighborhood, addressCity, addressState, addressZip);
        return new DonationRequest(id, tenantId, companyId, customerId, customerName, customerEmail, customerDocument,
                customerPhone, skuId, skuCode, productTitle, quantity, digital, message, shippingCarrier, shippingService,
                shippingAmount, address, status, rejectionReason, decidedBy, decidedAt, orderId, createdAt);
    }
}
