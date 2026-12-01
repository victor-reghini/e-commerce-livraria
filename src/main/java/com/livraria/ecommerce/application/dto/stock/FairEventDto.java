package com.livraria.ecommerce.application.dto.stock;

import com.livraria.ecommerce.domain.model.pos.PaymentMethod;
import com.livraria.ecommerce.domain.model.pos.SaleStatus;
import com.livraria.ecommerce.domain.model.stock.FairEventStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class FairEventDto {

    private FairEventDto() {}

    public record EventProductItemInput(
            @NotNull UUID skuId,
            @Min(1) int quantity,
            BigDecimal eventPrice
    ) {}

    public record CreateFairEventRequest(
            @NotBlank @Size(max = 32) @Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "Código deve conter apenas letras, números, '-' ou '_'")
            String code,
            @NotBlank @Size(max = 255)
            String name,
            String location,
            LocalDate startDate,
            LocalDate endDate,
            String notes,
            UUID originCompanyId,
            @Valid List<EventProductItemInput> items
    ) {}

    public record UpdateFairEventRequest(
            @NotBlank @Size(max = 255)
            String name,
            String location,
            LocalDate startDate,
            LocalDate endDate,
            String notes
    ) {}

    public record UpdateStatusRequest(
            @NotNull FairEventStatus status
    ) {}

    public record AddEventProductsRequest(
            UUID originCompanyId,
            @NotNull @Valid List<EventProductItemInput> items
    ) {}

    public record UpdateEventProductRequest(
            BigDecimal eventPrice,
            Integer stockDelta,
            UUID originCompanyId
    ) {}

    public record CreateDeviationRequest(
            @NotNull UUID skuId,
            @Min(1) int quantity,
            @NotBlank @Size(max = 255) String description
    ) {}

    public record SaleItemInput(
            @NotNull UUID skuId,
            @Min(1) int quantity,
            BigDecimal unitPrice,
            BigDecimal discount
    ) {}

    public record SalePaymentInput(
            @NotNull PaymentMethod paymentMethod,
            @NotNull BigDecimal amount
    ) {}

    public record CreateEventSaleRequest(
            String customerName,
            String customerCpfCnpj,
            BigDecimal discount,
            @NotNull @Valid List<SaleItemInput> items,
            @NotNull @Valid List<SalePaymentInput> payments
    ) {}

    public record UpdateEventSaleRequest(
            String customerName,
            String customerCpfCnpj,
            BigDecimal discount,
            @NotNull @Valid List<SaleItemInput> items,
            @NotNull @Valid List<SalePaymentInput> payments
    ) {}

    public record UpsertFinancialEntryRequest(
            @NotBlank String entryType,
            String paymentMethod,
            @NotBlank @Size(max = 255) String description,
            @NotNull BigDecimal value,
            BigDecimal verifiedValue
    ) {}

    public record FinalizeFairEventRequest(
            UUID returnDestinationCompanyId
    ) {}

    public record EventProductResponse(
            UUID id,
            UUID skuId,
            String skuCode,
            String title,
            String bindingType,
            String isbn,
            int initialQuantity,
            int currentStock,
            int returnedQuantity,
            int originAvailableStock,
            BigDecimal coverPrice,
            BigDecimal eventPrice,
            int soldQuantity,
            int donatedQuantity,
            int deviationQuantity,
            BigDecimal salesTotalAmount
    ) {}

    public record EventSaleItemResponse(
            UUID skuId,
            String skuCode,
            String title,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal discount,
            BigDecimal subtotal
    ) {}

    public record EventSalePaymentResponse(
            PaymentMethod paymentMethod,
            BigDecimal amount
    ) {}

    public record EventSaleResponse(
            UUID id,
            String saleNumber,
            SaleStatus status,
            String customerName,
            String customerCpfCnpj,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal total,
            int totalUnits,
            List<EventSaleItemResponse> items,
            List<EventSalePaymentResponse> payments,
            Instant createdAt
    ) {}

    public record EventDeviationResponse(
            UUID id,
            UUID skuId,
            String skuCode,
            String title,
            int quantity,
            String description,
            Instant createdAt
    ) {}

    public record EventFinancialEntryResponse(
            UUID id,
            String entryType,
            String paymentMethod,
            String description,
            BigDecimal value,
            BigDecimal verifiedValue,
            Instant createdAt
    ) {}

    public record PaymentMethodSummaryResponse(
            PaymentMethod paymentMethod,
            String label,
            int salesCount,
            BigDecimal systemTotal,
            BigDecimal verifiedTotal,
            BigDecimal difference
    ) {}

    public record EventMetricsSummaryResponse(
            int productCount,
            int totalInitialQuantity,
            int totalCurrentStock,
            int totalReturnedQuantity,
            int totalSoldQuantity,
            int totalDonatedQuantity,
            int totalDonationStockAllocated,
            int totalDeviationQuantity,
            int totalSalesCount,
            BigDecimal totalSalesRevenue,
            BigDecimal totalInitialCatalogValue,
            BigDecimal pctSold,
            BigDecimal pctDonated,
            BigDecimal pctReturned,
            BigDecimal pctDeviated,
            BigDecimal totalIncomes,
            BigDecimal totalExpenses,
            BigDecimal netBalance
    ) {}

    public record FairEventSummaryResponse(
            UUID id,
            UUID companyId,
            String companyCode,
            UUID originCompanyId,
            String originCompanyName,
            String name,
            String location,
            LocalDate startDate,
            LocalDate endDate,
            String notes,
            FairEventStatus status,
            boolean companyActive,
            int productCount,
            int totalInitialQuantity,
            int totalCurrentStock,
            int totalSoldQuantity,
            int totalDonatedQuantity,
            BigDecimal totalSalesRevenue,
            Instant finishedAt,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record FairEventDetailResponse(
            UUID id,
            UUID tenantId,
            UUID companyId,
            String companyCode,
            UUID originCompanyId,
            String originCompanyName,
            String name,
            String location,
            LocalDate startDate,
            LocalDate endDate,
            String notes,
            FairEventStatus status,
            boolean companyActive,
            Instant finishedAt,
            Instant createdAt,
            Instant updatedAt,
            List<EventProductResponse> products,
            List<EventSaleResponse> sales,
            List<EventDeviationResponse> deviations,
            List<EventFinancialEntryResponse> financialEntries,
            List<PaymentMethodSummaryResponse> paymentBreakdown,
            EventMetricsSummaryResponse summary
    ) {}
}
