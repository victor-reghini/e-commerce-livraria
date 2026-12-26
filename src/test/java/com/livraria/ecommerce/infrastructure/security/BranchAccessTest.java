package com.livraria.ecommerce.infrastructure.security;

import com.livraria.ecommerce.domain.model.user.UserRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Filiais: cada funcionário opera só as marcadas no cadastro")
class BranchAccessTest {

    private final UUID own = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void login(UserRole role, Set<UUID> branches) {
        UserPrincipal user = new UserPrincipal(UUID.randomUUID(), UUID.randomUUID(), "Fulano", "f@example.com", role,
                Set.of(), branches);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    @Test
    @DisplayName("Com filiais marcadas, as outras são recusadas; basta uma permitida quando há origem e destino")
    void restrictedUser() {
        login(UserRole.STORE_MANAGER, Set.of(own));

        assertThatCode(() -> BranchAccess.require(own)).doesNotThrowAnyException();
        assertThatCode(() -> BranchAccess.require(other, own)).doesNotThrowAnyException();
        assertThatThrownBy(() -> BranchAccess.require(other)).isInstanceOf(BranchAccessDeniedException.class);
        assertThatThrownBy(() -> BranchAccess.require((UUID) null)).isInstanceOf(BranchAccessDeniedException.class);
    }

    @Test
    @DisplayName("Sem filial marcada, administrador ou processo interno: todas as filiais")
    void unrestricted() {
        assertThat(BranchAccess.allows(other)).as("fila ou rotina, sem usuário").isTrue();
        login(UserRole.ATTENDANT, Set.of());
        assertThat(BranchAccess.allows(other)).isTrue();
        login(UserRole.TENANT_ADMIN, Set.of(own));
        assertThat(BranchAccess.allows(other)).isTrue();
    }
}
