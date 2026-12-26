package com.livraria.ecommerce.infrastructure.security;

import com.livraria.ecommerce.domain.model.permission.RolePermissions;
import com.livraria.ecommerce.domain.model.user.User;
import com.livraria.ecommerce.domain.model.user.UserRole;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Isolamento entre lojas: o login vale só para a própria loja")
class JwtAuthenticationFilterTest {

    private final JwtTokenProvider tokens = new JwtTokenProvider("segredo-somente-de-teste-com-mais-de-32-caracteres", 3600);
    private final HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(tokens, resolver);
    private final UUID ownTenant = UUID.randomUUID();
    private final UUID otherTenant = UUID.randomUUID();
    private final MockFilterChain chain = new MockFilterChain();

    @AfterEach
    void clear() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    private User user(UserRole role) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(UUID.randomUUID());
        when(user.getTenantId()).thenReturn(ownTenant);
        when(user.getName()).thenReturn("Fulano");
        when(user.getEmail()).thenReturn("f@example.com");
        when(user.getRole()).thenReturn(role);
        return user;
    }

    private void request(String token, UUID tenantHeader) throws Exception {
        TenantContext.setTenantId(tenantHeader);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        filter.doFilter(request, new MockHttpServletResponse(), chain);
    }

    private String accessToken(UserRole role) {
        return tokens.generateAccessToken(user(role), RolePermissions.getPermissionsForRole(role));
    }

    @Test
    @DisplayName("Administrador não acessa outra loja trocando o X-Tenant-ID")
    void otherTenantIsDenied() throws Exception {
        request(accessToken(UserRole.TENANT_ADMIN), otherTenant);

        verify(resolver).resolveException(any(), any(), isNull(), any(AccessDeniedException.class));
        assertThat(chain.getRequest()).as("a requisição não segue").isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("Na própria loja o acesso segue normal; sem cabeçalho vale a loja do login")
    void ownTenantIsAllowed() throws Exception {
        request(accessToken(UserRole.TENANT_ADMIN), null);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(TenantContext.getRequiredTenantId()).isEqualTo(ownTenant);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        verifyNoInteractions(resolver);
    }

    @Test
    @DisplayName("SUPER_ADMIN pode operar em qualquer loja")
    void superAdminCrossesTenants() throws Exception {
        request(accessToken(UserRole.SUPER_ADMIN), otherTenant);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(TenantContext.getRequiredTenantId()).isEqualTo(otherTenant);
    }

    @Test
    @DisplayName("Refresh token não autentica requisições")
    void refreshTokenDoesNotAuthenticate() throws Exception {
        request(tokens.generateRefreshToken(user(UserRole.TENANT_ADMIN)), ownTenant);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
