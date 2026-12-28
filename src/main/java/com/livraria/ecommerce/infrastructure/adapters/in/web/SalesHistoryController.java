package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.ecommerce.SalesHistoryDto;
import com.livraria.ecommerce.application.dto.fiscal.FiscalDto;
import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory;
import com.livraria.ecommerce.domain.port.in.SalesHistoryUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/sales-history")
@PreAuthorize("isAuthenticated() and !hasAuthority('ROLE_CUSTOMER')")
@Tag(name = "Histórico de Vendas", description = "Pedidos da loja, orçamentos, balcão e eventos em uma lista só")
public class SalesHistoryController {

    private static final Set<String> ADMIN = Set.of("ROLE_TENANT_ADMIN", "ROLE_SUPER_ADMIN");

    private final SalesHistoryUseCase salesHistoryUseCase;

    public SalesHistoryController(SalesHistoryUseCase salesHistoryUseCase) {
        this.salesHistoryUseCase = salesHistoryUseCase;
    }

    @GetMapping
    @Operation(summary = "Listar vendas de todos os canais por período, com filtros, total e somas do período",
            description = "Traz só o que o usuário pode ver: orçamentos, balcão, eventos e notas seguem as permissões e "
                    + "as filiais dele, como nas listas de cada um.")
    public ResponseEntity<SalesHistoryDto.Page> search(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) SalesHistory.Channel channel,
            @RequestParam(required = false) SalesHistory.Shipping shippingStatus,
            @RequestParam(required = false) SalesHistory.Payment paymentStatus,
            @RequestParam(required = false) String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication) {
        PageSlice slice = new PageSlice(page, size);
        SalesHistory.View view = salesHistoryUseCase.search(TenantContext.resolve(tenantIdHeader), accessOf(authentication),
                new SalesHistory.Filter(new DateRange(from, to), channel, shippingStatus, paymentStatus, query), slice);
        return ResponseEntity.ok(new SalesHistoryDto.Page(
                view.entries().stream().map(SalesHistoryController::toItem).toList(),
                view.totalItems(), slice.page(), slice.size(), view.summary()));
    }

    /** As mesmas regras das listas de orçamentos, vendas do PDV, eventos e notas. */
    private static SalesHistoryUseCase.Access accessOf(Authentication authentication) {
        Set<String> authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        boolean admin = authorities.stream().anyMatch(ADMIN::contains);
        boolean sells = admin || authorities.contains("PDV_SELL");
        return new SalesHistoryUseCase.Access(
                authorities.contains("FINANCIAL_VIEW"),
                sells,
                sells || authorities.contains("STOCK_READ"),
                authorities.contains("FISCAL_EMIT_NFE") || authorities.contains("FISCAL_EMIT_NFCE"));
    }

    private static SalesHistoryDto.Item toItem(SalesHistory.Entry entry) {
        SalesHistory.Row row = entry.row();
        return new SalesHistoryDto.Item(
                row.kind(), row.id(), row.channel(), row.shipping(), row.payment(), row.dueDate(),
                row.companyName(), row.companyCode(), row.eventId(), row.eventName(),
                entry.order() != null ? EcommerceController.toOrderResponse(entry.order()) : null,
                entry.budget() != null ? CorporateBudgetController.toResponse(entry.budget()) : null,
                entry.sale() != null ? PosController.toSaleResponse(entry.sale()) : null,
                entry.invoice() != null ? FiscalDto.FiscalInvoiceResponse.fromDomain(entry.invoice()) : null);
    }
}
