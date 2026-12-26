package com.livraria.ecommerce.domain.port.out;

import java.util.UUID;

public interface PaymentEventPublisherPort {

    /** Avisa que o pedido foi pago. Chamado dentro de uma transação, só publica se ela for confirmada. */
    void publishPaymentApproved(UUID tenantId, UUID orderId);
}
