package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.domain.model.ecommerce.Cart;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderItem;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import com.livraria.ecommerce.domain.model.user.UserRole;
import com.livraria.ecommerce.domain.port.in.EcommerceUseCase;
import com.livraria.ecommerce.infrastructure.adapters.in.web.exception.GlobalExceptionHandler;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** "Meus Pedidos": cliente logado só vê os próprios pedidos; a equipe continua vendo todos do tenant. */
@ExtendWith(MockitoExtension.class)
@DisplayName("EcommerceController - escopo de pedidos por usuário")
class EcommerceControllerOrderScopeTest {

    @Mock private EcommerceUseCase ecommerceUseCase;
    @InjectMocks private EcommerceController controller;

    private MockMvc mockMvc;
    private final UUID tenantId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @AfterEach
    void clear() { SecurityContextHolder.clearContext(); }

    private void loginAs(UserRole role, UUID userId) {
        UserPrincipal principal = new UserPrincipal(userId, tenantId, "Fulano", "f@x.com", role, Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private Order orderOf(UUID owner) {
        OrderItem item = new OrderItem(UUID.randomUUID(), UUID.randomUUID(), "SKU", "Livro", 1,
                new BigDecimal("10.00"), BigDecimal.ZERO, new BigDecimal("10.00"), "49019900", "5102");
        ShippingAddress addr = new ShippingAddress("Rua", "1", null, "Bairro", "SP", "SP", "01001-000");
        return Order.create(tenantId, "PED-1", owner, "Cliente", "c@x.com", "12345678900", null,
                UUID.randomUUID(), BigDecimal.ZERO, BigDecimal.ZERO, ShippingCarrier.CORREIOS, ShippingService.SEDEX,
                addr, List.of(item), null);
    }

    @Test
    @DisplayName("Cliente logado lista SOMENTE os próprios pedidos")
    void customerListsOnlyOwnOrders() throws Exception {
        loginAs(UserRole.CUSTOMER, customerId);
        when(ecommerceUseCase.listOrdersByCustomer(tenantId, customerId)).thenReturn(List.of(orderOf(customerId)));

        mockMvc.perform(get("/api/v1/ecommerce/orders").header("X-Tenant-ID", tenantId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        verify(ecommerceUseCase, never()).listOrders(tenantId, 0, 20);
        verify(ecommerceUseCase, never()).listOrders(org.mockito.ArgumentMatchers.eq(tenantId), anyInt(), anyInt());
    }

    @Test
    @DisplayName("Equipe (admin) continua listando todos os pedidos do tenant")
    void staffListsAllOrders() throws Exception {
        loginAs(UserRole.TENANT_ADMIN, UUID.randomUUID());
        when(ecommerceUseCase.listOrders(tenantId, 0, 20)).thenReturn(List.of(orderOf(customerId), orderOf(UUID.randomUUID())));

        mockMvc.perform(get("/api/v1/ecommerce/orders").header("X-Tenant-ID", tenantId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        verify(ecommerceUseCase, never()).listOrdersByCustomer(tenantId, customerId);
    }

    @Test
    @DisplayName("Cliente NÃO acessa o pedido de outro cliente (404, sem revelar que existe)")
    void customerCannotReadOthersOrder() throws Exception {
        loginAs(UserRole.CUSTOMER, customerId);
        Order others = orderOf(UUID.randomUUID());
        when(ecommerceUseCase.getOrder(tenantId, others.getId())).thenReturn(others);

        mockMvc.perform(get("/api/v1/ecommerce/orders/" + others.getId()).header("X-Tenant-ID", tenantId.toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Cliente acessa o próprio pedido")
    void customerReadsOwnOrder() throws Exception {
        loginAs(UserRole.CUSTOMER, customerId);
        Order own = orderOf(customerId);
        when(ecommerceUseCase.getOrder(tenantId, own.getId())).thenReturn(own);

        mockMvc.perform(get("/api/v1/ecommerce/orders/" + own.getId()).header("X-Tenant-ID", tenantId.toString()))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Meus Pedidos (mine=true): a equipe também vê só as próprias compras")
    void staffListsOwnOrdersWithMine() throws Exception {
        UUID staffId = UUID.randomUUID();
        loginAs(UserRole.TENANT_ADMIN, staffId);
        when(ecommerceUseCase.listOrdersByCustomer(tenantId, staffId)).thenReturn(List.of(orderOf(staffId)));

        mockMvc.perform(get("/api/v1/ecommerce/orders?mine=true").header("X-Tenant-ID", tenantId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        verify(ecommerceUseCase, never()).listOrders(org.mockito.ArgumentMatchers.eq(tenantId), anyInt(), anyInt());
    }

    private void expectCartOwner(UUID owner) {
        when(ecommerceUseCase.getOrCreateCart(eq(tenantId), eq("s1"), eq(owner)))
                .thenReturn(Cart.createNew(tenantId, "s1", owner));
    }

    @Test
    @DisplayName("Carrinho: o id de cliente informado na requisição é ignorado (vale o do login)")
    void cartIgnoresCustomerIdFromRequest() throws Exception {
        loginAs(UserRole.CUSTOMER, customerId);
        expectCartOwner(customerId);

        mockMvc.perform(get("/api/v1/ecommerce/cart?sessionId=s1&customerId=" + UUID.randomUUID())
                        .header("X-Tenant-ID", tenantId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customerId.toString()));
    }

    @Test
    @DisplayName("Carrinho: visitante que informa o id de um cliente continua visitante")
    void guestCannotClaimCustomer() throws Exception {
        expectCartOwner(null);

        mockMvc.perform(get("/api/v1/ecommerce/cart?sessionId=s1&customerId=" + customerId)
                        .header("X-Tenant-ID", tenantId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(nullValue()));
    }

    @Test
    @DisplayName("Carrinho: login de outra loja compra como visitante")
    void userOfAnotherTenantIsGuest() throws Exception {
        UserPrincipal other = new UserPrincipal(customerId, UUID.randomUUID(), "Fulano", "f@x.com", UserRole.CUSTOMER, Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(other, null, other.getAuthorities()));
        expectCartOwner(null);

        mockMvc.perform(get("/api/v1/ecommerce/cart?sessionId=s1").header("X-Tenant-ID", tenantId.toString()))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Carrinho: token vencido responde 401 em vez de virar compra de visitante")
    void expiredTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/ecommerce/cart?sessionId=s1").header("X-Tenant-ID", tenantId.toString())
                        .header("Authorization", "Bearer vencido"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(ecommerceUseCase);
    }

    @Test
    @DisplayName("Checkout: o pedido fica no nome de quem está logado, não do id enviado no corpo")
    void checkoutUsesLoggedCustomer() throws Exception {
        loginAs(UserRole.CUSTOMER, customerId);
        when(ecommerceUseCase.checkout(eq(tenantId), eq(customerId), any())).thenReturn(orderOf(customerId));

        mockMvc.perform(post("/api/v1/ecommerce/checkout").header("X-Tenant-ID", tenantId.toString())
                        .contentType("application/json")
                        .content("""
                                {"sessionId":"s1","customerId":"%s","customerName":"C","customerEmail":"c@x.com",
                                 "customerDocument":"12345678900","shippingCarrier":"CORREIOS","shippingService":"SEDEX",
                                 "paymentMethod":"PIX","shippingAddress":{"street":"R","number":"1","neighborhood":"B",
                                 "city":"Santos","state":"SP","zipCode":"01001000"}}""".formatted(UUID.randomUUID())))
                .andExpect(status().isCreated());
    }
}
