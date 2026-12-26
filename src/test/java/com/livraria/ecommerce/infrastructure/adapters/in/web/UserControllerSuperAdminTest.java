package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.domain.model.user.User;
import com.livraria.ecommerce.domain.model.user.UserRole;
import com.livraria.ecommerce.domain.port.in.UserManagementUseCase;
import com.livraria.ecommerce.infrastructure.adapters.in.web.exception.GlobalExceptionHandler;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("UserController - administrador de loja não cria nem altera SUPER_ADMIN")
class UserControllerSuperAdminTest {

    private final UserManagementUseCase useCase = mock(UserManagementUseCase.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new UserController(useCase))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    private final UUID tenantId = UUID.randomUUID();
    private final UUID targetId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(tenantId);
        UserPrincipal admin = new UserPrincipal(UUID.randomUUID(), tenantId, "Admin", "a@x.com", UserRole.TENANT_ADMIN, Set.of("USER_MANAGE"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.getAuthorities()));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void target(UserRole role) {
        User user = mock(User.class);
        when(user.getRole()).thenReturn(role);
        when(useCase.getUserById(targetId)).thenReturn(user);
    }

    @Test
    void cannotCreateSuperAdmin() throws Exception {
        mvc.perform(post("/api/v1/users").contentType("application/json")
                        .content("{\"name\":\"Novo\",\"email\":\"n@x.com\",\"password\":\"Senha@12345\",\"role\":\"SUPER_ADMIN\"}"))
                .andExpect(status().isForbidden());
        verify(useCase, never()).createUser(any());
    }

    @Test
    void cannotPromoteToSuperAdmin() throws Exception {
        target(UserRole.ATTENDANT);
        mvc.perform(put("/api/v1/users/" + targetId).contentType("application/json")
                        .content("{\"name\":\"Novo\",\"email\":\"n@x.com\",\"role\":\"SUPER_ADMIN\"}"))
                .andExpect(status().isForbidden());
        verify(useCase, never()).updateUser(any());
    }

    @Test
    void cannotDeactivateSuperAdmin() throws Exception {
        target(UserRole.SUPER_ADMIN);
        mvc.perform(patch("/api/v1/users/" + targetId + "/status?active=false")).andExpect(status().isForbidden());
        verify(useCase, never()).toggleUserStatus(any(), anyBoolean());
    }

    @Test
    void canDeactivateOtherRoles() throws Exception {
        target(UserRole.ATTENDANT);
        mvc.perform(patch("/api/v1/users/" + targetId + "/status?active=false")).andExpect(status().isNoContent());
    }
}
