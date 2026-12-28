package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.application.dto.ecommerce.EcommerceDto;
import com.livraria.ecommerce.application.service.BudgetMailService;
import com.livraria.ecommerce.domain.model.ecommerce.Cart;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingQuote;
import com.livraria.ecommerce.domain.exception.AuthenticationFailedException;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.user.UserRole;
import com.livraria.ecommerce.domain.port.in.EcommerceUseCase;
import com.livraria.ecommerce.infrastructure.security.BranchAccess;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ecommerce")
@Tag(name = "E-Commerce", description = "Carrinho, Cotação de Frete, Checkout Pagar.me V5 e Gestão de Pedidos")
public class EcommerceController {

    private final EcommerceUseCase ecommerceUseCase;
    private final BudgetMailService budgetMail;

    public EcommerceController(EcommerceUseCase ecommerceUseCase, BudgetMailService budgetMail) {
        this.ecommerceUseCase = ecommerceUseCase;
        this.budgetMail = budgetMail;
    }

    private UUID getTenantId(String headerTenantId) {
        return TenantContext.resolve(headerTenantId);
    }

    private static UserPrincipal currentPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof UserPrincipal principal ? principal : null;
    }

    /** Id do usuário logado quando ele é CLIENTE da loja (que só pode ver os próprios pedidos); null para a equipe. */
    private UUID currentCustomerId() {
        UserPrincipal principal = currentPrincipal();
        return principal != null && principal.getRole() == UserRole.CUSTOMER ? principal.getId() : null;
    }

    /**
     * Dono do carrinho/pedido: SEMPRE o usuário do token, nunca um id informado na requisição. Sem login (ou com login
     * de outra loja) a compra é de visitante e o carrinho é o da sessão. Token presente mas inválido/vencido responde
     * 401 para o frontend renovar o login, em vez de registrar a compra como de visitante.
     */
    private UUID loggedShopperId(UUID tenantId, HttpServletRequest http) {
        UserPrincipal principal = currentPrincipal();
        if (principal != null) {
            return tenantId.equals(principal.getTenantId()) ? principal.getId() : null;
        }
        String authorization = http.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.startsWith("Bearer ")) {
            throw new AuthenticationFailedException("Sessão expirada. Entre novamente para continuar a compra.");
        }
        return null;
    }

    /** Cliente só enxerga o próprio pedido; para os demais responde 404 (não revela que o pedido existe). */
    private void assertCanAccess(Order order) {
        UUID customerId = currentCustomerId();
        if (customerId != null && !customerId.equals(order.getCustomerId())) {
            throw new EntityNotFoundException("Pedido não encontrado com ID: " + order.getId());
        }
    }

    /** Baixa, novo vencimento e cancelamento de venda a prazo mexem na trava de inadimplência: só o financeiro, na filial dele. */
    private void requireFinancialForTermSale(Order order) {
        if (!order.isTermSale()) {
            return;
        }
        UserPrincipal principal = currentPrincipal();
        if (principal != null && principal.getAuthorities().stream().noneMatch(a -> "FINANCIAL_VIEW".equals(a.getAuthority()))) {
            throw new AccessDeniedException("Somente o financeiro pode alterar, dar baixa ou cancelar uma venda a prazo.");
        }
        BranchAccess.require(order.getOriginCompanyId());
    }

    @GetMapping("/cart")
    @Operation(summary = "Obter ou inicializar carrinho de compras")
    public ResponseEntity<EcommerceDto.CartResponse> getCart(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(value = "sessionId", required = false) String sessionId,
            HttpServletRequest http) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Cart cart = ecommerceUseCase.getOrCreateCart(tenantId, sessionId, loggedShopperId(tenantId, http));
        return ResponseEntity.ok(toCartResponse(cart));
    }

    @PostMapping("/cart/items")
    @Operation(summary = "Adicionar item ao carrinho de compras")
    public ResponseEntity<EcommerceDto.CartResponse> addItemToCart(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(value = "sessionId", required = false) String sessionId,
            HttpServletRequest http,
            @Valid @RequestBody EcommerceDto.AddCartItemRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Cart cart = ecommerceUseCase.addItemToCart(tenantId, sessionId, loggedShopperId(tenantId, http), request.skuId(), request.quantity());
        return ResponseEntity.ok(toCartResponse(cart));
    }

    @PutMapping("/cart/items/{skuId}")
    @Operation(summary = "Atualizar quantidade de um item no carrinho")
    public ResponseEntity<EcommerceDto.CartResponse> updateCartItem(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(value = "sessionId", required = false) String sessionId,
            HttpServletRequest http,
            @PathVariable UUID skuId,
            @Valid @RequestBody EcommerceDto.UpdateCartItemRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Cart cart = ecommerceUseCase.updateCartItem(tenantId, sessionId, loggedShopperId(tenantId, http), skuId, request.quantity());
        return ResponseEntity.ok(toCartResponse(cart));
    }

    @DeleteMapping("/cart/items/{skuId}")
    @Operation(summary = "Remover item do carrinho de compras")
    public ResponseEntity<EcommerceDto.CartResponse> removeCartItem(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(value = "sessionId", required = false) String sessionId,
            HttpServletRequest http,
            @PathVariable UUID skuId) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Cart cart = ecommerceUseCase.removeCartItem(tenantId, sessionId, loggedShopperId(tenantId, http), skuId);
        return ResponseEntity.ok(toCartResponse(cart));
    }

    @DeleteMapping("/cart")
    @Operation(summary = "Esvaziar carrinho de compras")
    public ResponseEntity<Void> clearCart(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(value = "sessionId", required = false) String sessionId,
            HttpServletRequest http) {
        UUID tenantId = getTenantId(tenantIdHeader);
        ecommerceUseCase.clearCart(tenantId, sessionId, loggedShopperId(tenantId, http));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/shipping/calculate")
    @Operation(summary = "Calcular frete multi-transportadora (Correios e Melhor Envio com cache Redis)")
    public ResponseEntity<List<EcommerceDto.ShippingQuoteResponse>> calculateShipping(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            HttpServletRequest http,
            @Valid @RequestBody EcommerceDto.CalculateShippingRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        List<ShippingQuote> quotes = ecommerceUseCase.calculateShipping(
                tenantId, request.destinationZip(), request.sessionId(), loggedShopperId(tenantId, http));
        List<EcommerceDto.ShippingQuoteResponse> response = quotes.stream()
                .map(q -> new EcommerceDto.ShippingQuoteResponse(
                        q.carrier(), q.service(), q.name(), q.price(), q.deliveryDays(), q.isAvailable(), q.error()))
                .toList();
        return ResponseEntity.ok(response);
    }

    @PostMapping("/checkout")
    @Operation(summary = "Realizar Checkout transparente com Pagar.me V5 (PIX, Cartão Tokenizado ou Boleto)")
    public ResponseEntity<EcommerceDto.OrderResponse> checkout(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            HttpServletRequest http,
            @Valid @RequestBody EcommerceDto.CheckoutRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Order order = ecommerceUseCase.checkout(tenantId, loggedShopperId(tenantId, http), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(toOrderResponse(order));
    }

    @GetMapping("/orders")
    @Operation(summary = "Listar pedidos do e-commerce (cliente logado: apenas os próprios pedidos; equipe: todos do tenant, "
            + "ou só os próprios com mine=true)")
    public ResponseEntity<List<EcommerceDto.OrderResponse>> listOrders(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "false") boolean mine) {
        UUID tenantId = getTenantId(tenantIdHeader);
        UserPrincipal principal = currentPrincipal();
        UUID customerId = mine && principal != null ? principal.getId() : currentCustomerId();
        List<Order> orders = customerId != null
                ? ecommerceUseCase.listOrdersByCustomer(tenantId, customerId)
                : ecommerceUseCase.listOrders(tenantId, page, size);
        return ResponseEntity.ok(orders.stream().map(EcommerceController::toOrderResponse).toList());
    }

    @GetMapping("/orders/{id}")
    @Operation(summary = "Obter detalhes de um pedido pelo ID")
    public ResponseEntity<EcommerceDto.OrderResponse> getOrder(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Order order = ecommerceUseCase.getOrder(tenantId, id);
        assertCanAccess(order);
        return ResponseEntity.ok(toOrderResponse(order));
    }

    @PostMapping("/orders/{id}/ship")
    @Operation(summary = "Despachar pedido informando código de rastreio")
    @PreAuthorize("!hasAuthority(\'ROLE_CUSTOMER\')")
    public ResponseEntity<EcommerceDto.OrderResponse> shipOrder(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id,
            @Valid @RequestBody EcommerceDto.ShipOrderRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Order order = ecommerceUseCase.shipOrder(tenantId, id, request.trackingCode(), request.trackingUrl());
        // Venda a prazo: o boleto segue por e-mail junto com o envio, que já está gravado mesmo que o e-mail falhe
        return ResponseEntity.ok(toOrderResponse(order, order.isTermSale() ? budgetMail.sendBoleto(tenantId, order) : null));
    }

    @PostMapping("/orders/{id}/boleto-email")
    @Operation(summary = "Enviar de novo ao cliente o boleto de uma venda a prazo em aberto (devolve o texto quando o e-mail não sai)")
    @PreAuthorize("!hasAuthority(\'ROLE_CUSTOMER\')")
    public ResponseEntity<CorporateBudgetDto.EmailResponse> sendBoletoEmail(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Order order = ecommerceUseCase.getOrder(tenantId, id);
        BranchAccess.require(order.getOriginCompanyId());
        CorporateBudgetDto.EmailResponse response = budgetMail.sendBoleto(tenantId, order);
        if (response == null) {
            throw new BusinessException("Este pedido não tem boleto a prazo em aberto.");
        }
        return ResponseEntity.ok(response);
    }

    @PostMapping("/orders/{id}/deliver")
    @Operation(summary = "Confirmar entrega do pedido ao cliente")
    @PreAuthorize("!hasAuthority(\'ROLE_CUSTOMER\')")
    public ResponseEntity<EcommerceDto.OrderResponse> deliverOrder(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Order order = ecommerceUseCase.deliverOrder(tenantId, id);
        return ResponseEntity.ok(toOrderResponse(order));
    }

    @PostMapping("/orders/{id}/cancel")
    @Operation(summary = "Cancelar pedido, devolvendo o estoque e estornando no Pagar.me o que foi pago por ele")
    public ResponseEntity<EcommerceDto.OrderResponse> cancelOrder(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id,
            @Valid @RequestBody EcommerceDto.CancelOrderRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Order current = ecommerceUseCase.getOrder(tenantId, id);
        assertCanAccess(current);
        requireFinancialForTermSale(current);
        boolean customer = currentCustomerId() != null;
        // Cancelar pedido pago devolve dinheiro: o cliente cancela sozinho só o que ainda não pagou
        if (customer && current.getStatus() != OrderStatus.AGUARDANDO_PAGAMENTO) {
            throw new BusinessException("Este pedido não pode mais ser cancelado por aqui. Fale com a loja.");
        }
        Order order = ecommerceUseCase.cancelOrder(tenantId, id, request.reason(),
                !customer && Boolean.TRUE.equals(request.refundedOutside()));
        return ResponseEntity.ok(toOrderResponse(order));
    }

    @PostMapping("/orders/{id}/boleto")
    @Operation(summary = "Gerar ou atualizar boleto do pedido com prazo de vencimento editável")
    @PreAuthorize("!hasAuthority(\'ROLE_CUSTOMER\')")
    public ResponseEntity<EcommerceDto.OrderResponse> generateOrderBoleto(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id,
            @RequestBody(required = false) GenerateBoletoRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        requireFinancialForTermSale(ecommerceUseCase.getOrder(tenantId, id));
        Order order = ecommerceUseCase.generateOrderBoleto(
                tenantId,
                id,
                request != null ? request.dueDays() : null,
                request != null ? request.dueDate() : null
        );
        return ResponseEntity.ok(toOrderResponse(order));
    }

    @PostMapping("/orders/{id}/confirm-payment")
    @Operation(summary = "Confirmar recebimento financeiro do pedido independentemente do status de envio")
    @PreAuthorize("!hasAuthority(\'ROLE_CUSTOMER\')")
    public ResponseEntity<EcommerceDto.OrderResponse> confirmOrderPayment(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable UUID id,
            @RequestBody(required = false) ConfirmPaymentRequest request) {
        UUID tenantId = getTenantId(tenantIdHeader);
        requireFinancialForTermSale(ecommerceUseCase.getOrder(tenantId, id));
        Order order = ecommerceUseCase.confirmOrderPayment(
                tenantId,
                id,
                request != null ? request.transactionId() : null
        );
        return ResponseEntity.ok(toOrderResponse(order));
    }

    public record GenerateBoletoRequest(Integer dueDays, LocalDate dueDate) {}

    public record ConfirmPaymentRequest(String transactionId) {}

    private EcommerceDto.CartResponse toCartResponse(Cart cart) {
        List<EcommerceDto.CartItemResponse> items = cart.getItems().stream().map(i ->
                new EcommerceDto.CartItemResponse(
                        i.getId(),
                        i.getSkuId(),
                        i.getSkuCode(),
                        i.getProductTitle(),
                        i.getQuantity(),
                        i.getUnitPrice(),
                        i.getTotal()
                )).toList();
        return new EcommerceDto.CartResponse(
                cart.getId(),
                cart.getSessionId(),
                cart.getCustomerId(),
                items,
                cart.calculateSubtotal(),
                cart.calculateTotalItems(),
                cart.getUpdatedAt()
        );
    }

    static EcommerceDto.OrderResponse toOrderResponse(Order order) {
        return toOrderResponse(order, null);
    }

    private static EcommerceDto.OrderResponse toOrderResponse(Order order, CorporateBudgetDto.EmailResponse boletoEmail) {
        List<EcommerceDto.OrderItemResponse> items = order.getItems().stream().map(i ->
                new EcommerceDto.OrderItemResponse(
                        i.getId(),
                        i.getSkuId(),
                        i.getSkuCode(),
                        i.getProductTitle(),
                        i.getQuantity(),
                        i.getUnitPrice(),
                        i.getDiscount(),
                        i.getTotal(),
                        i.getNcm(),
                        i.getCfop()
                )).toList();

        List<EcommerceDto.OrderPaymentResponse> payments = order.getPayments().stream().map(p ->
                new EcommerceDto.OrderPaymentResponse(
                        p.getId(),
                        p.getPaymentMethod(),
                        p.getStatus(),
                        p.getAmount(),
                        p.getInstallments(),
                        p.getPixQrCode(),
                        p.getPixCopiaCola(),
                        p.getBoletoBarcode(),
                        p.getBoletoUrl(),
                        p.getBoletoDueDate(),
                        p.getCardBrand(),
                        p.getCardLastFour()
                )).toList();

        String addressFormatted = order.getShippingAddress() != null ? order.getShippingAddress().formatted() : "";

        return new EcommerceDto.OrderResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getCustomerName(),
                order.getCustomerEmail(),
                order.getCustomerDocument(),
                order.getCustomerPhone(),
                order.getStatus(),
                order.getSubtotal(),
                order.getDiscount(),
                order.getShippingAmount(),
                order.getTotalAmount(),
                order.getShippingCarrier(),
                order.getShippingService(),
                order.getTrackingCode(),
                order.getTrackingUrl(),
                addressFormatted,
                items,
                payments,
                order.getCreatedAt(),
                order.getPaidAt(),
                order.getShippedAt(),
                order.getDeliveredAt(),
                order.getCanceledAt(),
                order.getOrderType(),
                boletoEmail
        );
    }
}
