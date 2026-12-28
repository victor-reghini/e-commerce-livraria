package com.livraria.ecommerce.application.dto.ecommerce;

import com.livraria.ecommerce.domain.model.ecommerce.BudgetStatus;
import com.livraria.ecommerce.domain.model.ecommerce.OrderType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public class CorporateBudgetDto {

    public record BudgetItemRequest(
            @NotNull(message = "SKU ID é obrigatório")
            UUID skuId,

            @Min(value = 1, message = "Quantidade mínima é 1")
            int quantity,

            BigDecimal customUnitPrice,
            BigDecimal discount
    ) {}

    public record CreateBudgetRequest(
            UUID customerId,

            @NotBlank(message = "Razão Social é obrigatória")
            String corporateName,

            String tradeName,

            @NotBlank(message = "CNPJ é obrigatório")
            String cnpj,

            String stateRegistration,

            @NotBlank(message = "Nome do contato é obrigatório")
            String contactName,

            @NotBlank(message = "E-mail de contato é obrigatório")
            @Email(message = "E-mail de contato inválido")
            String contactEmail,

            String contactPhone,

            @Min(value = 1, message = "Prazo de faturamento deve ser no mínimo 1 dia")
            int paymentTermsDays,

            BigDecimal discount,
            BigDecimal shippingAmount,

            @NotEmpty(message = "O orçamento deve conter itens")
            List<@Valid BudgetItemRequest> items,

            String notes,

            /** Filial que expede; sem ela, a matriz. */
            UUID companyId,

            @Valid
            EcommerceDto.ShippingAddressDto shippingAddress,

            /** VENDA_A_PRAZO (padrão) ou CONSIGNADA. */
            OrderType saleType
    ) {}

    public record BudgetItemResponse(
            UUID id,
            UUID skuId,
            String skuCode,
            String productTitle,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal discount,
            BigDecimal total
    ) {}

    public record BudgetResponse(
            UUID id,
            String budgetNumber,
            UUID customerId,
            String corporateName,
            String tradeName,
            String cnpj,
            String stateRegistration,
            String contactName,
            String contactEmail,
            String contactPhone,
            BudgetStatus status,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal shippingAmount,
            BigDecimal totalAmount,
            int paymentTermsDays,
            LocalDate dueDate,
            String notes,
            String rejectionReason,
            UUID invoicedOrderId,
            List<BudgetItemResponse> items,
            Instant createdAt,
            Instant approvedAt,
            UUID companyId,
            String shippingAddressFormatted,
            Instant mirrorSentAt,
            String lockReleaseReason,
            Instant lockReleasedAt,
            OrderType saleType,
            Instant approvalLinkExpiresAt,
            String buyerDecisionName,
            Instant buyerDecisionAt
    ) {}

    /** O que o comprador vê pelo link: só o espelho, sem identificadores nem anotações internas. */
    public record PublicBudgetResponse(
            String storeName,
            String budgetNumber,
            String corporateName,
            List<PublicItemResponse> items,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal shippingAmount,
            BigDecimal totalAmount,
            int paymentTermsDays,
            String shippingAddressFormatted,
            Instant expiresAt
    ) {}

    public record PublicItemResponse(
            String title,
            String skuCode,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal discount,
            BigDecimal total
    ) {}

    public record BuyerTokenRequest(
            @NotBlank(message = "Link incompleto") @Size(max = 100, message = "Link inválido") String token
    ) {}

    public record BuyerDecisionRequest(
            @NotBlank(message = "Link incompleto") @Size(max = 100, message = "Link inválido") String token,

            @NotBlank(message = "Informe o seu nome")
            @Size(max = 255, message = "O nome deve ter no máximo 255 caracteres")
            String name,

            @Size(max = 500, message = "O motivo deve ter no máximo 500 caracteres")
            String reason
    ) {}

    public record BuyerDecisionResponse(String message) {}

    /** Situação do cliente na trava de inadimplência. */
    public record CreditStatusResponse(
            boolean blocked,
            BigDecimal openAmount,
            List<OpenInvoiceResponse> openInvoices
    ) {}

    public record OpenInvoiceResponse(
            UUID orderId,
            String orderNumber,
            BigDecimal amount,
            LocalDate dueDate,
            boolean overdue
    ) {}

    public record ReleaseLockRequest(
            @NotBlank(message = "Informe o motivo da liberação")
            @Size(max = 500, message = "O motivo deve ter no máximo 500 caracteres")
            String reason
    ) {}

    /** Resultado de um envio por e-mail. Quando não saiu, a tela mostra o texto para copiar e enviar à mão. */
    public record EmailResponse(
            boolean sent,
            String to,
            String message,
            String subject,
            String body,
            /** Link de aprovação do comprador, quando o orçamento espera a resposta dele. */
            String link
    ) {}

    public record RejectBudgetRequest(
            @NotBlank(message = "Motivo da rejeição é obrigatório")
            String reason
    ) {}
}

