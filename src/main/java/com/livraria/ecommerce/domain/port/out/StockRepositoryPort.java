package com.livraria.ecommerce.domain.port.out;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface StockRepositoryPort {
    Map<UUID, Integer> findAvailableStockBySkuIds(UUID tenantId, UUID companyId, List<UUID> skuIds);
    /** Todos os saldos da filial, por SKU. */
    Map<UUID, StockLevel> findStockByCompany(UUID tenantId, UUID companyId);
    int getAvailableStock(UUID tenantId, UUID companyId, UUID skuId);
    int getPhysicalStock(UUID tenantId, UUID companyId, UUID skuId);
    /** Reserva os saldos até o fim da transação. Chame uma vez, com todos os SKUs, antes de conferir ou alterar o estoque. */
    void lockStock(UUID tenantId, Collection<UUID> companyIds, Collection<UUID> skuIds);
    int getTotalPhysicalStock(UUID tenantId, UUID companyId);
    void setStockQuantity(UUID tenantId, UUID companyId, UUID skuId, int quantity);
    void reserveStock(UUID tenantId, UUID companyId, UUID skuId, int quantity);
    void releaseStockReservation(UUID tenantId, UUID companyId, UUID skuId, int quantity);
    void transferStock(UUID tenantId, UUID originCompanyId, UUID destinationCompanyId, UUID skuId, int quantity);

    record StockLevel(int physical, int available) {
        public static final StockLevel NONE = new StockLevel(0, 0);
    }
}

