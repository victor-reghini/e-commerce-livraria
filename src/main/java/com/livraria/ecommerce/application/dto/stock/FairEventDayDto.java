package com.livraria.ecommerce.application.dto.stock;

import com.livraria.ecommerce.domain.model.pos.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Conferência diária do evento. "Dia" é sempre o dia no fuso America/Sao_Paulo. */
public final class FairEventDayDto {

    private FairEventDayDto() {}

    public enum DayStatus { ABERTO, FECHADO, FECHADO_COM_DIFERENCA }

    public record PaymentCount(
            @NotNull PaymentMethod paymentMethod,
            @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal countedValue
    ) {}

    public record ItemCount(
            @NotNull UUID skuId,
            @Min(0) int countedQuantity
    ) {}

    /** revision: a que veio na consulta do dia; se algo mudou desde então, o fechamento é recusado. */
    public record CloseDayRequest(
            @NotBlank String revision,
            @NotNull List<@Valid PaymentCount> payments,
            List<@Valid ItemCount> items,
            @Size(max = 1000) String justification,
            @Size(max = 1000) String notes
    ) {}

    public record ReopenDayRequest(
            @NotBlank(message = "Informe o motivo da reabertura") @Size(max = 1000) String reason
    ) {}

    public record PaymentLine(
            PaymentMethod paymentMethod,
            String label,
            int salesCount,
            BigDecimal expected,
            BigDecimal counted,
            BigDecimal difference
    ) {}

    /**
     * stockOut: unidades que saíram do estoque pelas vendas do dia, incluindo as que foram dentro de kits.
     * Kit não tem saldo próprio (expectedStock nulo): contam-se os livros que o compõem.
     */
    public record ItemLine(
            UUID skuId,
            String skuCode,
            String title,
            int soldQuantity,
            int donatedQuantity,
            BigDecimal salesAmount,
            int stockOut,
            Integer expectedStock,
            Integer countedStock,
            Integer difference
    ) {}

    public record ClosingResponse(
            UUID id,
            LocalDate date,
            DayStatus status,
            int salesCount,
            int cancelledCount,
            BigDecimal expectedTotal,
            BigDecimal countedTotal,
            BigDecimal differenceTotal,
            int itemsWithDifference,
            List<PaymentLine> payments,
            List<ItemLine> items,
            String justification,
            String notes,
            String closedByName,
            Instant closedAt,
            String reopenedByName,
            Instant reopenedAt,
            String reopenReason
    ) {}

    /** Dia aberto: valores do momento e revision para fechar. Dia fechado: valores da foto e revision nula. */
    public record DayDetailResponse(
            LocalDate date,
            DayStatus status,
            int salesCount,
            int cancelledCount,
            BigDecimal expectedTotal,
            List<PaymentLine> payments,
            List<ItemLine> items,
            String revision,
            List<ClosingResponse> closings
    ) {}

    public record DaySummary(
            LocalDate date,
            DayStatus status,
            int salesCount,
            BigDecimal expectedTotal,
            BigDecimal countedTotal,
            BigDecimal differenceTotal,
            int itemsWithDifference,
            String closedByName,
            Instant closedAt,
            int timesReopened
    ) {}

    /** closedTotals: soma dos dias fechados, por forma. pendingDays: dias com venda ainda não conferidos. */
    public record DaysOverviewResponse(
            List<DaySummary> days,
            List<PaymentLine> closedTotals,
            BigDecimal pendingTotal,
            List<LocalDate> pendingDays
    ) {}
}
