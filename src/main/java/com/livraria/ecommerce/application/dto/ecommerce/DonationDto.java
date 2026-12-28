package com.livraria.ecommerce.application.dto.ecommerce;

import com.livraria.ecommerce.domain.model.ecommerce.DonationStatus;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public class DonationDto {

    private static final int MAX_QUANTITY = 100;

    public record QuoteRequest(
            @NotNull UUID skuId,
            @Min(1) @Max(MAX_QUANTITY) int quantity,
            @NotBlank(message = "CEP é obrigatório") String zipCode
    ) {}

    /** Endereço e frete são obrigatórios só para livro físico. */
    public record CreateRequest(
            @NotNull UUID skuId,
            @Min(1) @Max(MAX_QUANTITY) int quantity,
            @NotBlank(message = "Nome é obrigatório") @Size(max = 255) String customerName,
            @NotBlank(message = "CPF/CNPJ é obrigatório") String customerDocument,
            @Size(max = 30) String customerPhone,
            @Size(max = 1000) String message,
            @Valid EcommerceDto.ShippingAddressDto shippingAddress,
            ShippingCarrier shippingCarrier,
            ShippingService shippingService
    ) {}

    public record ApproveRequest(boolean storePaysShipping) {}

    public record RejectRequest(@NotBlank(message = "Informe o motivo da recusa") @Size(max = 500) String reason) {}

    public record DonationResponse(
            UUID id,
            String customerName,
            String customerEmail,
            String customerDocument,
            String customerPhone,
            UUID skuId,
            String skuCode,
            String productTitle,
            int quantity,
            boolean digital,
            String message,
            ShippingCarrier shippingCarrier,
            ShippingService shippingService,
            BigDecimal shippingAmount,
            String shippingAddressFormatted,
            DonationStatus status,
            String rejectionReason,
            String decidedBy,
            Instant decidedAt,
            UUID orderId,
            Instant createdAt,
            /* Só na resposta da aprovação ou da recusa: o que aconteceu com o aviso ao cliente */
            CorporateBudgetDto.EmailResponse email
    ) {
        /** Versão para o cliente: não diz quem da equipe respondeu. */
        public DonationResponse withoutStaff() {
            return new DonationResponse(id, customerName, customerEmail, customerDocument, customerPhone, skuId, skuCode,
                    productTitle, quantity, digital, message, shippingCarrier, shippingService, shippingAmount,
                    shippingAddressFormatted, status, rejectionReason, null, decidedAt, orderId, createdAt, email);
        }
    }
}
