package com.livraria.ecommerce.domain.port.out;

import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice;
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
    List<Order> findAllByIds(UUID tenantId, Collection<UUID> ids);

    /**
     * Pedidos não cancelados sem nota ativa, do mais novo para o mais antigo.
     *
     * @param companyIds filiais permitidas; nulo = todas
     */
    HistoryPage<Order, OrderStatus> findAwaitingInvoice(UUID tenantId, Collection<UUID> companyIds, PageSlice slice);
    List<Order> findAllByTenantIdAndStatus(UUID tenantId, OrderStatus status);
    
    boolean hasPurchased(UUID tenantId, UUID customerId, UUID skuId);

    /**
     * Trava de inadimplência: boletos de venda a prazo do CPF/CNPJ ainda não quitados (a vencer ou vencidos), do
     * vencimento mais antigo para o mais novo. Pedido cancelado e boleto comum da loja online não contam.
     */
    List<OpenInvoice> findOpenTermInvoices(UUID tenantId, String customerDocument);

    /** Impede, até o fim da transação, que outra venda a prazo do mesmo CPF/CNPJ passe pela trava ao mesmo tempo. */
    void lockCustomerCredit(UUID tenantId, String customerDocument);

    Order save(Order order);
}

