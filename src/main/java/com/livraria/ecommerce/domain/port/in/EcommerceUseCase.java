package com.livraria.ecommerce.domain.port.in;

import java.math.BigDecimal;
import com.livraria.ecommerce.domain.model.ecommerce.DonationRequest;
import com.livraria.ecommerce.application.dto.ecommerce.EcommerceDto;
import com.livraria.ecommerce.domain.model.ecommerce.Cart;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingQuote;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface EcommerceUseCase {

    Cart getOrCreateCart(UUID tenantId, String sessionId, UUID customerId);

    Cart addItemToCart(UUID tenantId, String sessionId, UUID customerId, UUID skuId, int quantity);

    Cart updateCartItem(UUID tenantId, String sessionId, UUID customerId, UUID skuId, int quantity);

    Cart removeCartItem(UUID tenantId, String sessionId, UUID customerId, UUID skuId);

    void clearCart(UUID tenantId, String sessionId, UUID customerId);

    List<ShippingQuote> calculateShipping(UUID tenantId, String destinationZip, String sessionId, UUID customerId);

    /** @param customerId usuário logado que está comprando; null para visitante. */
    Order checkout(UUID tenantId, UUID customerId, EcommerceDto.CheckoutRequest request);

    /** Confere no gateway os pagamentos do pedido que ficaram sem resposta. */
    void reconcilePayment(UUID tenantId, UUID orderId);

    void processPagarmeWebhook(UUID tenantId, String eventId, String eventType, String payload);

    Order getOrder(UUID tenantId, UUID orderId);

    List<Order> listOrders(UUID tenantId, int page, int size);

    /** Pedidos de um cliente específico (tela "Meus Pedidos"). */
    /** Se o usuário tem um pedido pago (não cancelado) com o SKU, avulso ou dentro de um kit. */
    boolean hasPurchased(UUID tenantId, UUID customerId, UUID skuId);

    List<Order> listOrdersByCustomer(UUID tenantId, UUID customerId);

    /** Pedido de uma doação aprovada. Frete zero já nasce pago; senão, aguarda o boleto do frete. */
    Order createDonationOrder(DonationRequest donation, BigDecimal shippingAmount);

    Order shipOrder(UUID tenantId, UUID orderId, String trackingCode, String trackingUrl);

    Order deliverOrder(UUID tenantId, UUID orderId);

    /** @param refundedOutside a loja já devolveu o dinheiro por fora: cancela sem estornar no gateway. */
    Order cancelOrder(UUID tenantId, UUID orderId, String reason, boolean refundedOutside);

    Order generateOrderBoleto(UUID tenantId, UUID orderId, Integer dueDays, LocalDate dueDate);

    Order confirmOrderPayment(UUID tenantId, UUID orderId, String transactionId);
}

