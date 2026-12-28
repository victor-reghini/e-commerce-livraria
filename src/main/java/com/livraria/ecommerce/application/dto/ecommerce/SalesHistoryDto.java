package com.livraria.ecommerce.application.dto.ecommerce;

import com.livraria.ecommerce.application.dto.fiscal.FiscalDto;
import com.livraria.ecommerce.application.dto.pos.PosDto;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class SalesHistoryDto {

    private SalesHistoryDto() {}

    /**
     * Uma venda de qualquer canal. O registro completo vem no campo do seu tipo.
     *
     * @param budget  no pedido faturado, o orçamento que deu origem a ele
     * @param invoice nota ativa do pedido, para quem tem permissão fiscal
     */
    public record Item(
            SalesHistory.Kind kind,
            UUID id,
            SalesHistory.Channel channel,
            SalesHistory.Shipping shippingStatus,
            SalesHistory.Payment paymentStatus,
            LocalDate dueDate,
            String companyName,
            String companyCode,
            UUID eventId,
            String eventName,
            EcommerceDto.OrderResponse order,
            CorporateBudgetDto.BudgetResponse budget,
            PosDto.PosSaleResponse sale,
            FiscalDto.FiscalInvoiceResponse invoice
    ) {}

    public record Page(List<Item> items, long totalItems, int page, int size, SalesHistory.Summary summary) {}
}
