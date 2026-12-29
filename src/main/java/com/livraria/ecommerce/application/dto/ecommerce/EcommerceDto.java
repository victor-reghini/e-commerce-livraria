package com.livraria.ecommerce.application.dto.ecommerce;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.livraria.ecommerce.domain.model.company.Municipality;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.ecommerce.OrderType;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public class EcommerceDto {

    public record AddCartItemRequest(
            @NotNull(message = "SKU ID é obrigatório")
            UUID skuId,

            @Min(value = 1, message = "Quantidade deve ser no mínimo 1")
            int quantity
    ) {}

    public record UpdateCartItemRequest(
            @Min(value = 0, message = "Quantidade não pode ser negativa")
            int quantity
    ) {}

    public record CartItemResponse(
            UUID id,
            UUID skuId,
            String skuCode,
            String productTitle,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal total
    ) {}

    public record CartResponse(
            UUID id,
            String sessionId,
            UUID customerId,
            List<CartItemResponse> items,
            BigDecimal subtotal,
            int totalItems,
            Instant updatedAt
    ) {}

    public record CalculateShippingRequest(
            @NotBlank(message = "CEP de destino é obrigatório")
            String destinationZip,

            String sessionId
    ) {}

    public record ShippingQuoteResponse(
            ShippingCarrier carrier,
            ShippingService service,
            String name,
            BigDecimal price,
            int deliveryDays,
            boolean available,
            String error
    ) {}

    public record ShippingAddressDto(
            @NotBlank(message = "Logradouro é obrigatório")
            String street,

            @NotBlank(message = "Número é obrigatório")
            String number,

            String complement,

            @NotBlank(message = "Bairro é obrigatório")
            String neighborhood,

            @NotBlank(message = "Cidade é obrigatória")
            String city,

            @NotBlank(message = "Estado é obrigatório")
            String state,

            @NotBlank(message = "CEP é obrigatório")
            String zipCode
    ) {
        /** A nota fiscal exige o código do IBGE; com a cidade errada, o pedido pago ficaria sem nota. */
        @JsonIgnore
        @AssertTrue(message = "Cidade não encontrada nesse estado. Confira o nome da cidade e a sigla do estado.")
        public boolean isCityInState() {
            return city == null || city.isBlank() || state == null || state.isBlank()
                    || Municipality.find(city, state).isPresent();
        }
    }

    public record CheckoutRequest(
            String sessionId,

            @NotBlank(message = "Nome do cliente é obrigatório")
            String customerName,

            @NotBlank(message = "E-mail do cliente é obrigatório")
            String customerEmail,

            @NotBlank(message = "CPF/CNPJ do cliente é obrigatório")
            String customerDocument,

            String customerPhone,

            @NotNull(message = "Endereço de entrega é obrigatório")
            @Valid
            ShippingAddressDto shippingAddress,

            @NotNull(message = "Transportadora é obrigatória")
            ShippingCarrier shippingCarrier,

            @NotNull(message = "Serviço de frete é obrigatório")
            ShippingService shippingService,

            @NotNull(message = "Método de pagamento é obrigatório")
            EcommercePaymentMethod paymentMethod,

            Integer installments,
            String cardToken,
            String notes,

            /** Total que o cliente viu na tela. Se o valor atual for outro, a compra é recusada em vez de cobrada. */
            BigDecimal expectedTotal
    ) {}

    public record OrderItemResponse(
            UUID id,
            UUID skuId,
            String skuCode,
            String productTitle,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal discount,
            BigDecimal total,
            String ncm,
            String cfop
    ) {}

    public record OrderPaymentResponse(
            UUID id,
            EcommercePaymentMethod paymentMethod,
            PaymentStatus status,
            BigDecimal amount,
            int installments,
            String pixQrCode,
            String pixCopiaCola,
            String boletoBarcode,
            String boletoUrl,
            LocalDate boletoDueDate,
            String cardBrand,
            String cardLastFour
    ) {}

    public record OrderResponse(
            UUID id,
            String orderNumber,
            String customerName,
            String customerEmail,
            String customerDocument,
            String customerPhone,
            OrderStatus status,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal shippingAmount,
            BigDecimal totalAmount,
            ShippingCarrier shippingCarrier,
            ShippingService shippingService,
            String trackingCode,
            String trackingUrl,
            String shippingAddressFormatted,
            List<OrderItemResponse> items,
            List<OrderPaymentResponse> payments,
            Instant createdAt,
            Instant paidAt,
            Instant shippedAt,
            Instant deliveredAt,
            Instant canceledAt,
            OrderType orderType,
            /** Só na resposta do despacho de venda a prazo: resultado do e-mail com o boleto. */
            CorporateBudgetDto.EmailResponse boletoEmail
    ) {}

    public record ShipOrderRequest(
            @NotBlank(message = "Código de rastreio é obrigatório")
            String trackingCode,
            String trackingUrl
    ) {}

    public record CancelOrderRequest(
            @NotBlank(message = "Motivo do cancelamento é obrigatório")
            String reason,

            /** A loja já devolveu o dinheiro por fora: cancela sem estornar no Pagar.me. Só a equipe pode usar. */
            Boolean refundedOutside
    ) {}

    public record PagarmeWebhookPayload(
            String id,
            String type,
            Data data
    ) {
        public record Data(
                String id,
                String code,
                BigDecimal amount,
                String status,
                List<Charge> charges
        ) {}

        public record Charge(
                String id,
                String code,
                String status,
                BigDecimal amount,
                LastTransaction last_transaction
        ) {}

        public record LastTransaction(
                String id,
                String transaction_type,
                String status,
                String qr_code,
                String qr_code_url,
                String url,
                String barcode
        ) {}
    }
}

