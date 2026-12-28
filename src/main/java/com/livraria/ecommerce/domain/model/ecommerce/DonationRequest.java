package com.livraria.ecommerce.domain.model.ecommerce;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Solicitação de doação de um livro. Só vira pedido depois que a equipe aprova.
 *
 * @param companyId      filial que envia o livro
 * @param shippingAmount frete calculado pelo servidor quando o cliente solicitou; zero para livro digital
 * @param shippingAddress nulo para livro digital
 */
public record DonationRequest(
        UUID id,
        UUID tenantId,
        UUID companyId,
        UUID customerId,
        String customerName,
        String customerEmail,
        String customerDocument,
        String customerPhone,
        UUID skuId,
        String skuCode,
        String productTitle,
        int quantity,
        boolean digital,
        String message,
        ShippingCarrier shippingCarrier,
        ShippingService shippingService,
        BigDecimal shippingAmount,
        ShippingAddress shippingAddress,
        DonationStatus status,
        String rejectionReason,
        String decidedBy,
        Instant decidedAt,
        UUID orderId,
        Instant createdAt
) {}
