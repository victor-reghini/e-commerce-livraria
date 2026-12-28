package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import java.util.Collection;
import java.util.UUID;

public interface StockItemLocking {

    /**
     * Reserva as linhas de estoque até o fim da transação e relê os saldos. Chame uma vez, com todos os SKUs da
     * operação, antes de conferir ou alterar o estoque: sem isso, duas vendas leem o mesmo saldo e uma baixa se perde.
     */
    void lockForUpdate(UUID tenantId, Collection<UUID> companyIds, Collection<UUID> skuIds);
}
