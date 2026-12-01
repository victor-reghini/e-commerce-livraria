package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.stock.FairEventDto;
import com.livraria.ecommerce.application.service.FairEventService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/fair-events")
@Tag(name = "Eventos & Feiras (Ciclo Completo)", description = "Gestão de eventos em 4 estágios (Preparação, Ativo, Fechamento, Finalizado), produtos, vendas, extravios, financeiro e relatório")
public class FairEventController {

    private final FairEventService fairEventService;

    public FairEventController(FairEventService fairEventService) {
        this.fairEventService = fairEventService;
    }

    private UUID getUserId(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof com.livraria.ecommerce.infrastructure.security.UserPrincipal principal) {
            return principal.getId();
        }
        return UUID.fromString("00000000-0000-0000-0000-000000000002");
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('STOCK_READ', 'PDV_SELL', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Listar eventos com resumo e estágio atual")
    public ResponseEntity<List<FairEventDto.FairEventSummaryResponse>> listEvents() {
        return ResponseEntity.ok(fairEventService.listEvents());
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('COMPANY_MANAGE', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Criar novo evento em Preparação com estoque exclusivo")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> createEvent(
            @Valid @RequestBody FairEventDto.CreateFairEventRequest request,
            Authentication authentication) {
        FairEventDto.FairEventDetailResponse created = fairEventService.createEvent(request, getUserId(authentication));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('STOCK_READ', 'PDV_SELL', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Obter detalhes completos do evento (produtos, vendas, extravios, financeiro e resumo)")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> getEventDetail(@PathVariable UUID id) {
        return ResponseEntity.ok(fairEventService.getEventDetail(id));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('COMPANY_MANAGE', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Atualizar dados cadastrais do evento")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> updateEvent(
            @PathVariable UUID id,
            @Valid @RequestBody FairEventDto.UpdateFairEventRequest request) {
        return ResponseEntity.ok(fairEventService.updateEvent(id, request));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyAuthority('COMPANY_MANAGE', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Alterar status do evento entre Preparação, Ativo e Fechamento")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody FairEventDto.UpdateStatusRequest request) {
        return ResponseEntity.ok(fairEventService.updateStatus(id, request.status()));
    }

    @PostMapping("/{id}/products")
    @PreAuthorize("hasAnyAuthority('STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Adicionar produtos ou repor estoque do evento a partir da matriz")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> addProducts(
            @PathVariable UUID id,
            @Valid @RequestBody FairEventDto.AddEventProductsRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(fairEventService.addProducts(id, request, getUserId(authentication)));
    }

    @PutMapping("/{id}/products/{skuId}")
    @PreAuthorize("hasAnyAuthority('STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Editar preço do evento e/ou ajustar estoque de um produto no evento")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> updateProduct(
            @PathVariable UUID id,
            @PathVariable UUID skuId,
            @Valid @RequestBody FairEventDto.UpdateEventProductRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(fairEventService.updateProduct(id, skuId, request, getUserId(authentication)));
    }

    @DeleteMapping("/{id}/products/{skuId}")
    @PreAuthorize("hasAnyAuthority('STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Remover produto sem movimentação de venda do evento e retornar saldo")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> removeProduct(
            @PathVariable UUID id,
            @PathVariable UUID skuId,
            Authentication authentication) {
        return ResponseEntity.ok(fairEventService.removeProduct(id, skuId, getUserId(authentication)));
    }

    @PostMapping("/{id}/deviations")
    @PreAuthorize("hasAnyAuthority('STOCK_WRITE', 'PDV_SELL', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Registrar extravio/perda de produto no evento")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> addDeviation(
            @PathVariable UUID id,
            @Valid @RequestBody FairEventDto.CreateDeviationRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(fairEventService.addDeviation(id, request, getUserId(authentication)));
    }

    @DeleteMapping("/{id}/deviations/{deviationId}")
    @PreAuthorize("hasAnyAuthority('STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Estornar registro de extravio do evento")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> deleteDeviation(
            @PathVariable UUID id,
            @PathVariable UUID deviationId,
            Authentication authentication) {
        return ResponseEntity.ok(fairEventService.deleteDeviation(id, deviationId, getUserId(authentication)));
    }

    @PostMapping("/{id}/sales")
    @PreAuthorize("hasAnyAuthority('PDV_SELL', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Registrar venda/doação dentro do evento")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> createSale(
            @PathVariable UUID id,
            @Valid @RequestBody FairEventDto.CreateEventSaleRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(fairEventService.createSale(id, request, getUserId(authentication)));
    }

    @PutMapping("/{id}/sales/{saleId}")
    @PreAuthorize("hasAnyAuthority('PDV_SELL', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Editar itens, preços ou forma de pagamento de uma venda do evento")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> updateSale(
            @PathVariable UUID id,
            @PathVariable UUID saleId,
            @Valid @RequestBody FairEventDto.UpdateEventSaleRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(fairEventService.updateSale(id, saleId, request, getUserId(authentication)));
    }

    @PostMapping("/{id}/sales/{saleId}/cancel")
    @PreAuthorize("hasAnyAuthority('PDV_SELL', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Cancelar venda do evento e estornar itens ao estoque")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> cancelSale(
            @PathVariable UUID id,
            @PathVariable UUID saleId,
            @RequestParam(required = false) String reason,
            Authentication authentication) {
        return ResponseEntity.ok(fairEventService.cancelSale(id, saleId, reason, getUserId(authentication)));
    }

    @PostMapping("/{id}/financial")
    @PreAuthorize("hasAnyAuthority('FINANCIAL_VIEW', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Criar lançamento financeiro (receita ou despesa) no evento")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> createFinancialEntry(
            @PathVariable UUID id,
            @Valid @RequestBody FairEventDto.UpsertFinancialEntryRequest request) {
        return ResponseEntity.ok(fairEventService.createFinancialEntry(id, request));
    }

    @PutMapping("/{id}/financial/{entryId}")
    @PreAuthorize("hasAnyAuthority('FINANCIAL_VIEW', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Atualizar lançamento financeiro / valor conferido")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> updateFinancialEntry(
            @PathVariable UUID id,
            @PathVariable UUID entryId,
            @Valid @RequestBody FairEventDto.UpsertFinancialEntryRequest request) {
        return ResponseEntity.ok(fairEventService.updateFinancialEntry(id, entryId, request));
    }

    @DeleteMapping("/{id}/financial/{entryId}")
    @PreAuthorize("hasAnyAuthority('FINANCIAL_VIEW', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Remover lançamento financeiro do evento")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> deleteFinancialEntry(
            @PathVariable UUID id,
            @PathVariable UUID entryId) {
        return ResponseEntity.ok(fairEventService.deleteFinancialEntry(id, entryId));
    }

    @PostMapping("/{id}/finalize")
    @PreAuthorize("hasAnyAuthority('COMPANY_MANAGE', 'STOCK_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Finalizar evento em definitivo: devolver saldo restante ao estoque principal, inativar unidade e bloquear relatório")
    public ResponseEntity<FairEventDto.FairEventDetailResponse> finalizeEvent(
            @PathVariable UUID id,
            @RequestBody(required = false) FairEventDto.FinalizeFairEventRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(fairEventService.finalizeEvent(id, request, getUserId(authentication)));
    }
}
