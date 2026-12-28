package com.livraria.ecommerce.domain.port.out;

import java.util.UUID;

public interface PaymentEventPublisherPort {

    /** Avisa que o pedido foi pago. Vale junto com a transação de quem chama: se ela for desfeita, o aviso também é. */
    void publishPaymentApproved(UUID tenantId, UUID orderId);
}
