package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.stock.FairEventDayDto;
import com.livraria.ecommerce.application.service.FairEventDayService;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/fair-events/{id}/days")
@Tag(name = "Eventos & Feiras (Fechamento do Dia)", description = "Conferência diária de pagamentos e estoque do evento")
public class FairEventDayController {

    private final FairEventDayService dayService;

    public FairEventDayController(FairEventDayService dayService) {
        this.dayService = dayService;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('STOCK_READ', 'PDV_SELL', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Listar os dias do evento com a situação da conferência e a soma dos dias fechados")
    public ResponseEntity<FairEventDayDto.DaysOverviewResponse> listDays(@PathVariable UUID id) {
        return ResponseEntity.ok(dayService.listDays(id));
    }

    @GetMapping("/{date}")
    @PreAuthorize("hasAnyAuthority('STOCK_READ', 'PDV_SELL', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Valores esperados do dia (ou a foto do fechamento) e histórico de fechamentos e reaberturas")
    public ResponseEntity<FairEventDayDto.DayDetailResponse> getDay(@PathVariable UUID id, @PathVariable LocalDate date) {
        return ResponseEntity.ok(dayService.getDay(id, date));
    }

    @PostMapping("/{date}/close")
    @PreAuthorize("hasAnyAuthority('PDV_CASH_CONTROL', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Fechar o dia com os valores contados; diferença exige justificativa")
    public ResponseEntity<FairEventDayDto.DayDetailResponse> closeDay(
            @PathVariable UUID id, @PathVariable LocalDate date,
            @Valid @RequestBody FairEventDayDto.CloseDayRequest request,
            @AuthenticationPrincipal UserPrincipal user) {
        return ResponseEntity.ok(dayService.closeDay(id, date, request, user.getId()));
    }

    // Mesma permissão de quem finaliza o evento: o operador de caixa fecha, mas não reabre
    @PostMapping("/{date}/reopen")
    @PreAuthorize("hasAnyAuthority('COMPANY_MANAGE', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Reabrir um dia fechado, com motivo registrado na auditoria")
    public ResponseEntity<FairEventDayDto.DayDetailResponse> reopenDay(
            @PathVariable UUID id, @PathVariable LocalDate date,
            @Valid @RequestBody FairEventDayDto.ReopenDayRequest request,
            @AuthenticationPrincipal UserPrincipal user) {
        return ResponseEntity.ok(dayService.reopenDay(id, date, request.reason(), user.getId()));
    }
}
