package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.application.service.BudgetMailService;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.OrderType;
import com.livraria.ecommerce.domain.port.in.CorporateBudgetUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Página do comprador, sem login: quem tem o link enviado pela loja vê o espelho e responde uma única vez. O token vem
 * no corpo, nunca no endereço, para não ficar em logs.
 */
@RestController
@RequestMapping("/api/v1/store/budgets")
@Tag(name = "Aprovação de Orçamento pelo Comprador", description = "Endpoints públicos do link enviado ao comprador")
public class StoreBudgetController {

    private static final Logger log = LoggerFactory.getLogger(StoreBudgetController.class);

    private final CorporateBudgetUseCase budgetUseCase;
    private final BudgetMailService budgetMail;

    public StoreBudgetController(CorporateBudgetUseCase budgetUseCase, BudgetMailService budgetMail) {
        this.budgetUseCase = budgetUseCase;
        this.budgetMail = budgetMail;
    }

    @PostMapping("/view")
    @Operation(summary = "Espelho do orçamento para o comprador")
    public ResponseEntity<CorporateBudgetDto.PublicBudgetResponse> view(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @Valid @RequestBody CorporateBudgetDto.BuyerTokenRequest request) {
        UUID tenantId = TenantContext.resolve(tenantIdHeader);
        CorporateBudget budget = budgetUseCase.findByApprovalToken(tenantId, request.token());
        return ResponseEntity.ok(new CorporateBudgetDto.PublicBudgetResponse(
                budgetMail.storeName(tenantId),
                budget.getBudgetNumber(),
                budget.getCorporateName(),
                budget.getItems().stream().map(i -> new CorporateBudgetDto.PublicItemResponse(
                        i.getProductTitle(), i.getSkuCode(), i.getQuantity(), i.getUnitPrice(), i.getDiscount(), i.getTotal())).toList(),
                budget.getSubtotal(),
                budget.getDiscount(),
                budget.getShippingAmount(),
                budget.getTotalAmount(),
                budget.getPaymentTermsDays(),
                budget.getShippingAddress() != null ? budget.getShippingAddress().formatted() : null,
                budget.getApprovalLink().expiresAt()));
    }

    @PostMapping("/approve")
    @Operation(summary = "Comprador aprova o orçamento (venda consignada já vira pedido pronto para envio)")
    public ResponseEntity<CorporateBudgetDto.BuyerDecisionResponse> approve(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @Valid @RequestBody CorporateBudgetDto.BuyerDecisionRequest request) {
        UUID tenantId = TenantContext.resolve(tenantIdHeader);
        CorporateBudget budget = budgetUseCase.approveByBuyer(tenantId, request.token(), request.name().trim());
        if (budget.getSaleType() == OrderType.CONSIGNADA) {
            try {
                budgetUseCase.invoiceBudget(tenantId, budget.getId());
            } catch (RuntimeException e) {
                // A aprovação já está gravada. O orçamento fica como Aprovado e a equipe gera o pedido pela tela.
                log.error("Orçamento {} aprovado pelo comprador, mas o pedido não foi gerado: {}", budget.getBudgetNumber(), e.getMessage());
            }
        }
        return ResponseEntity.ok(new CorporateBudgetDto.BuyerDecisionResponse(
                "Orçamento " + budget.getBudgetNumber() + " aprovado. A loja vai preparar o envio."));
    }

    @PostMapping("/reject")
    @Operation(summary = "Comprador recusa o orçamento")
    public ResponseEntity<CorporateBudgetDto.BuyerDecisionResponse> reject(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @Valid @RequestBody CorporateBudgetDto.BuyerDecisionRequest request) {
        CorporateBudget budget = budgetUseCase.rejectByBuyer(
                TenantContext.resolve(tenantIdHeader), request.token(), request.name().trim(), request.reason());
        return ResponseEntity.ok(new CorporateBudgetDto.BuyerDecisionResponse(
                "Orçamento " + budget.getBudgetNumber() + " recusado. A loja foi informada no sistema."));
    }
}
