package com.livraria.ecommerce.infrastructure.adapters.in.web;

import org.springframework.security.access.prepost.PreAuthorize;
import com.livraria.ecommerce.application.dto.HistoryDto;
import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.application.service.BudgetMailService;
import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.BudgetStatus;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice;
import com.livraria.ecommerce.domain.port.in.CorporateBudgetUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/budgets")
@Tag(name = "Vendas a Prazo e Orçamentos", description = "Gestão de orçamentos corporativos, faturamento a prazo e Trava de Inadimplência")
@PreAuthorize("hasAuthority('FINANCIAL_VIEW')")
public class CorporateBudgetController {

    private final CorporateBudgetUseCase budgetUseCase;
    private final BudgetMailService budgetMail;

    public CorporateBudgetController(CorporateBudgetUseCase budgetUseCase, BudgetMailService budgetMail) {
        this.budgetUseCase = budgetUseCase;
        this.budgetMail = budgetMail;
    }

    private UUID getTenantId(String headerTenantId) {
        return TenantContext.resolve(headerTenantId);
    }

    @PostMapping
    @Operation(summary = "Criar novo orçamento corporativo institucional")
    public ResponseEntity<CorporateBudgetDto.BudgetResponse> createBudget(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @Valid @RequestBody CorporateBudgetDto.CreateBudgetRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        CorporateBudget budget = budgetUseCase.createBudget(tenantId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(budget));
    }

    @GetMapping
    @Operation(summary = "Listar orçamentos corporativos do tenant")
    public ResponseEntity<List<CorporateBudgetDto.BudgetResponse>> listBudgets(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        UUID tenantId = getTenantId(tenantIdHeader);
        List<CorporateBudget> budgets = budgetUseCase.listBudgets(tenantId, page, size);
        return ResponseEntity.ok(budgets.stream().map(CorporateBudgetController::toResponse).toList());
    }

    @GetMapping("/search")
    @Operation(summary = "Pesquisar orçamentos por período, situação e texto, com o total e as somas por situação")
    public ResponseEntity<HistoryDto.Page<CorporateBudgetDto.BudgetResponse, BudgetStatus>> searchBudgets(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) BudgetStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        PageSlice slice = new PageSlice(page, size);
        return ResponseEntity.ok(HistoryDto.Page.of(budgetUseCase.searchBudgets(
                getTenantId(tenantIdHeader), new DateRange(from, to), query, status, slice), slice, CorporateBudgetController::toResponse));
    }

    @GetMapping("/credit-status")
    @Operation(summary = "Situação do CPF/CNPJ na trava de inadimplência (boletos a prazo em aberto)")
    public ResponseEntity<CorporateBudgetDto.CreditStatusResponse> creditStatus(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam String document) {
        List<OpenInvoice> open = budgetUseCase.findOpenInvoices(getTenantId(tenantIdHeader), document);
        return ResponseEntity.ok(new CorporateBudgetDto.CreditStatusResponse(
                !open.isEmpty(),
                open.stream().map(OpenInvoice::amount).reduce(BigDecimal.ZERO, BigDecimal::add),
                open.stream().map(i -> new CorporateBudgetDto.OpenInvoiceResponse(
                        i.orderId(), i.orderNumber(), i.amount(), i.dueDate(), i.overdue())).toList()));
    }

    @PostMapping("/{id}/release-lock")
    @Operation(summary = "Liberação excepcional da trava de inadimplência para este orçamento, com motivo")
    public ResponseEntity<CorporateBudgetDto.BudgetResponse> releaseLock(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody CorporateBudgetDto.ReleaseLockRequest request) {
        return ResponseEntity.ok(toResponse(
                budgetUseCase.releaseLock(getTenantId(tenantIdHeader), id, principal.getId(), request.reason())));
    }

    @PostMapping("/{id}/send-mirror")
    @Operation(summary = "Enviar ao comprador, por e-mail, o espelho e o link de aprovação (devolve o texto quando o e-mail não sai)")
    public ResponseEntity<CorporateBudgetDto.EmailResponse> sendMirror(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id) {
        return ResponseEntity.ok(budgetMail.sendMirror(getTenantId(tenantIdHeader), id));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Obter espelho detalhado do orçamento corporativo")
    public ResponseEntity<CorporateBudgetDto.BudgetResponse> getBudget(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id) {
        UUID tenantId = getTenantId(tenantIdHeader);
        CorporateBudget budget = budgetUseCase.getBudget(tenantId, id);
        return ResponseEntity.ok(toResponse(budget));
    }

    @PostMapping("/{id}/submit")
    @Operation(summary = "Submeter orçamento para aprovação formal")
    public ResponseEntity<CorporateBudgetDto.BudgetResponse> submitForApproval(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id) {
        UUID tenantId = getTenantId(tenantIdHeader);
        CorporateBudget budget = budgetUseCase.submitForApproval(tenantId, id);
        return ResponseEntity.ok(toResponse(budget));
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Aprovar orçamento corporativo (Com Trava de Inadimplência automática)")
    public ResponseEntity<CorporateBudgetDto.BudgetResponse> approveBudget(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id) {
        UUID tenantId = getTenantId(tenantIdHeader);
        CorporateBudget budget = budgetUseCase.approveBudget(tenantId, id);
        return ResponseEntity.ok(toResponse(budget));
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "Rejeitar orçamento corporativo com justificativa")
    public ResponseEntity<CorporateBudgetDto.BudgetResponse> rejectBudget(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id,
            @Valid @RequestBody CorporateBudgetDto.RejectBudgetRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        CorporateBudget budget = budgetUseCase.rejectBudget(tenantId, id, request.reason());
        return ResponseEntity.ok(toResponse(budget));
    }

    @PostMapping("/{id}/invoice")
    @Operation(summary = "Faturar orçamento aprovado: cria pedido a prazo com boleto de vencimento editável e debita estoque")
    public ResponseEntity<CorporateBudgetDto.BudgetResponse> invoiceBudget(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id,
            @RequestBody(required = false) InvoiceBudgetRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        budgetUseCase.invoiceBudget(
                tenantId,
                id,
                request != null ? request.dueDays() : null,
                request != null ? request.dueDate() : null
        );
        CorporateBudget updatedBudget = budgetUseCase.getBudget(tenantId, id);
        return ResponseEntity.ok(toResponse(updatedBudget));
    }

    public record InvoiceBudgetRequest(Integer dueDays, LocalDate dueDate) {}

    static CorporateBudgetDto.BudgetResponse toResponse(CorporateBudget budget) {
        List<CorporateBudgetDto.BudgetItemResponse> items = budget.getItems().stream().map(i ->
                new CorporateBudgetDto.BudgetItemResponse(
                        i.getId(),
                        i.getSkuId(),
                        i.getSkuCode(),
                        i.getProductTitle(),
                        i.getQuantity(),
                        i.getUnitPrice(),
                        i.getDiscount(),
                        i.getTotal()
                )).toList();

        return new CorporateBudgetDto.BudgetResponse(
                budget.getId(),
                budget.getBudgetNumber(),
                budget.getCustomerId(),
                budget.getCorporateName(),
                budget.getTradeName(),
                budget.getCnpj(),
                budget.getStateRegistration(),
                budget.getContactName(),
                budget.getContactEmail(),
                budget.getContactPhone(),
                budget.getStatus(),
                budget.getSubtotal(),
                budget.getDiscount(),
                budget.getShippingAmount(),
                budget.getTotalAmount(),
                budget.getPaymentTermsDays(),
                budget.getDueDate(),
                budget.getNotes(),
                budget.getRejectionReason(),
                budget.getInvoicedOrderId(),
                items,
                budget.getCreatedAt(),
                budget.getApprovedAt(),
                budget.getCompanyId(),
                budget.getShippingAddress() != null ? budget.getShippingAddress().formatted() : null,
                budget.getMirrorSentAt(),
                budget.getLockRelease() != null ? budget.getLockRelease().reason() : null,
                budget.getLockRelease() != null ? budget.getLockRelease().releasedAt() : null,
                budget.getSaleType(),
                budget.getApprovalLink() != null ? budget.getApprovalLink().expiresAt() : null,
                budget.getBuyerDecision() != null ? budget.getBuyerDecision().name() : null,
                budget.getBuyerDecision() != null ? budget.getBuyerDecision().decidedAt() : null
        );
    }
}
