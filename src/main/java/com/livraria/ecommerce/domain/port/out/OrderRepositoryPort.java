package com.livraria.ecommerce.domain.port.out;

import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepositoryPort {
    Optional<Order> findById(UUID id);

    /** Como {@link #findById}, travando o pedido até o fim da transação em curso. */
    Optional<Order> findByIdForUpdate(UUID id);

    Optional<Order> findByTenantIdAndOrderNumber(UUID tenantId, String orderNumber);

    /** Pedido que tem um pagamento com um destes ids do gateway, travado até o fim da transação em curso. */
    Optional<Order> findByGatewayTransactionIdsForUpdate(UUID tenantId, Collection<String> gatewayTransactionIds);

    List<Order> findAllByTenantIdAndCustomerId(UUID tenantId, UUID customerId);
    List<Order> findAllByTenantId(UUID tenantId, int page, int size);
    List<Order> findAllByTenantIdAndStatus(UUID tenantId, OrderStatus status);
    
    /**
     * Trava de Inadimplência:
     * Verifica se o cliente (por CPF/CNPJ) possui pedidos faturados a prazo ou pendentes
     * com boletos ou pagamentos em aberto já vencidos.
     */
    boolean hasPurchased(UUID tenantId, UUID customerId, UUID skuId);

    boolean hasOverdueInvoices(UUID tenantId, String customerDocument);

    Order save(Order order);
}

