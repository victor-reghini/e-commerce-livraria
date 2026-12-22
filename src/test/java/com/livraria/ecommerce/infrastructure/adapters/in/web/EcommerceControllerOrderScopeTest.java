package com.livraria.ecommerce.infrastructure.adapters.in.web;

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

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
}
