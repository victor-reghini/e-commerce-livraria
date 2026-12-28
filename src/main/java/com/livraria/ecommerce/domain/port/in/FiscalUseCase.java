package com.livraria.ecommerce.domain.port.in;

import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.fiscal.FiscalInvoice;
import com.livraria.ecommerce.domain.model.fiscal.FiscalModel;
import com.livraria.ecommerce.domain.model.fiscal.FiscalStatus;
import com.livraria.ecommerce.domain.model.fiscal.SefazStatusResult;

import java.util.List;
import java.util.UUID;

public interface FiscalUseCase {

    FiscalInvoice emitNfeForOrder(UUID orderId, int series);

    /** Emissão automática após o pagamento: não faz nada se o pedido foi cancelado ou já tem nota. */
    void emitNfeForPaidOrder(UUID orderId);

    FiscalInvoice emitNfceForSale(UUID saleId, int series);

    FiscalInvoice findById(UUID id);

    FiscalInvoice findByAccessKey(String accessKey);

    String getInvoiceXml(UUID id);

    String generateDanfeMirror(UUID id);

    FiscalInvoice cancelInvoice(UUID id, String reason);

    SefazStatusResult consultSefazStatus(String uf);

    List<FiscalInvoice> listInvoices(int page, int size);

    /** Notas das filiais do usuário no período. Modelo e situação nulos trazem todos. */
    HistoryPage<FiscalInvoice, FiscalStatus> searchInvoices(DateRange period, FiscalModel model, FiscalStatus status, PageSlice slice);

    /** Pedidos das filiais do usuário ainda sem nota ativa. */
    HistoryPage<Order, OrderStatus> listOrdersAwaitingInvoice(PageSlice slice);
}
