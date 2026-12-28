package com.livraria.ecommerce.domain.port.in;

import com.livraria.ecommerce.application.dto.ecommerce.DonationDto;
import com.livraria.ecommerce.domain.model.ecommerce.DonationRequest;
import com.livraria.ecommerce.domain.model.ecommerce.DonationStatus;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingQuote;

import java.util.List;
import java.util.UUID;

public interface DonationUseCase {

    List<ShippingQuote> quote(UUID tenantId, UUID skuId, int quantity, String zipCode);

    DonationRequest request(UUID tenantId, UUID customerId, String customerEmail, DonationDto.CreateRequest request);

    List<DonationRequest> listByCustomer(UUID tenantId, UUID customerId);

    /** Solicitações das filiais que o usuário logado pode operar; status nulo traz todas. */
    List<DonationRequest> list(UUID tenantId, DonationStatus status);

    /** Cria o pedido. Com frete a pagar pelo cliente, ele fica aguardando o boleto; senão, já segue para envio. */
    DonationRequest approve(UUID tenantId, UUID requestId, boolean storePaysShipping, String decidedBy);

    DonationRequest reject(UUID tenantId, UUID requestId, String reason, String decidedBy);
}
