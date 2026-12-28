package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.application.dto.ecommerce.DonationDto;
import com.livraria.ecommerce.application.dto.ecommerce.EcommerceDto;
import com.livraria.ecommerce.application.service.BudgetMailService;
import com.livraria.ecommerce.domain.model.ecommerce.DonationRequest;
import com.livraria.ecommerce.domain.model.ecommerce.DonationStatus;
import com.livraria.ecommerce.domain.port.in.DonationUseCase;
import com.livraria.ecommerce.domain.port.in.EcommerceUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/donations")
@Tag(name = "Doações", description = "Solicitação de livros para doação e aprovação pela equipe")
public class DonationController {

    private static final String STAFF_READ = "hasAuthority('ORDER_READ') and !hasAuthority('ROLE_CUSTOMER')";
    private static final String STAFF_WRITE = "hasAuthority('ORDER_WRITE') and !hasAuthority('ROLE_CUSTOMER')";

    private final DonationUseCase donationUseCase;
    private final EcommerceUseCase ecommerceUseCase;
    private final BudgetMailService mail;

    public DonationController(DonationUseCase donationUseCase, EcommerceUseCase ecommerceUseCase, BudgetMailService mail) {
        this.donationUseCase = donationUseCase;
        this.ecommerceUseCase = ecommerceUseCase;
        this.mail = mail;
    }

    @PostMapping("/quote")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Calcular o frete de um livro para doação")
    public ResponseEntity<List<EcommerceDto.ShippingQuoteResponse>> quote(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @Valid @RequestBody DonationDto.QuoteRequest request) {
        return ResponseEntity.ok(donationUseCase.quote(
                        TenantContext.resolve(tenantIdHeader), request.skuId(), request.quantity(), request.zipCode()).stream()
                .map(q -> new EcommerceDto.ShippingQuoteResponse(
                        q.carrier(), q.service(), q.name(), q.price(), q.deliveryDays(), q.isAvailable(), q.error()))
                .toList());
    }

    @PostMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Solicitar a doação de um livro (em nome do usuário logado)")
    public ResponseEntity<DonationDto.DonationResponse> request(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody DonationDto.CreateRequest request) {
        DonationRequest created = donationUseCase.request(
                TenantContext.resolve(tenantIdHeader), principal.getId(), principal.getEmail(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(created, null).withoutStaff());
    }

    @GetMapping("/mine")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Solicitações do usuário logado")
    public ResponseEntity<List<DonationDto.DonationResponse>> mine(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(donationUseCase.listByCustomer(TenantContext.resolve(tenantIdHeader), principal.getId())
                .stream().map(d -> toResponse(d, null).withoutStaff()).toList());
    }

    @GetMapping
    @PreAuthorize(STAFF_READ)
    @Operation(summary = "Listar solicitações de doação (equipe)")
    public ResponseEntity<List<DonationDto.DonationResponse>> list(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(required = false) DonationStatus status) {
        return ResponseEntity.ok(donationUseCase.list(TenantContext.resolve(tenantIdHeader), status)
                .stream().map(d -> toResponse(d, null)).toList());
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(STAFF_WRITE)
    @Operation(summary = "Aprovar a doação: cria o pedido, com boleto do frete se quem paga é o cliente")
    public ResponseEntity<DonationDto.DonationResponse> approve(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody DonationDto.ApproveRequest request) {
        UUID tenantId = TenantContext.resolve(tenantIdHeader);
        DonationRequest approved = donationUseCase.approve(tenantId, id, request.storePaysShipping(), principal.getEmail());
        return ResponseEntity.ok(toResponse(approved,
                mail.sendDonationAnswer(tenantId, approved, ecommerceUseCase.getOrder(tenantId, approved.orderId()))));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize(STAFF_WRITE)
    @Operation(summary = "Recusar a doação, com o motivo que o cliente vai ver")
    public ResponseEntity<DonationDto.DonationResponse> reject(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @AuthenticationPrincipal UserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody DonationDto.RejectRequest request) {
        UUID tenantId = TenantContext.resolve(tenantIdHeader);
        DonationRequest rejected = donationUseCase.reject(tenantId, id, request.reason(), principal.getEmail());
        return ResponseEntity.ok(toResponse(rejected, mail.sendDonationAnswer(tenantId, rejected, null)));
    }

    private static DonationDto.DonationResponse toResponse(DonationRequest d, CorporateBudgetDto.EmailResponse email) {
        return new DonationDto.DonationResponse(d.id(), d.customerName(), d.customerEmail(), d.customerDocument(),
                d.customerPhone(), d.skuId(), d.skuCode(), d.productTitle(), d.quantity(), d.digital(), d.message(),
                d.shippingCarrier(), d.shippingService(), d.shippingAmount(),
                d.shippingAddress() != null ? d.shippingAddress().formatted() : null,
                d.status(), d.rejectionReason(), d.decidedBy(), d.decidedAt(), d.orderId(), d.createdAt(), email);
    }
}
