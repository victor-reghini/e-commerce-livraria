package com.livraria.ecommerce.infrastructure.adapters.out.messaging;

import java.util.UUID;

/** Mensagem da fila de emissão de NF-e. Leva só identificadores: o pedido é relido do banco no consumo. */
public record PaymentApprovedMessage(UUID tenantId, UUID orderId) {
}
