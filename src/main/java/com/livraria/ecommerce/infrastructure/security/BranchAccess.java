package com.livraria.ecommerce.infrastructure.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Arrays;
import java.util.Collection;
import java.util.UUID;

/**
 * Filiais que o usuário logado pode operar. Regra única para PDV, estoque, eventos e notas: administradores e quem não
 * tem filial marcada acessam todas; os demais, só as marcadas. Processos internos (filas, rotinas) não têm restrição.
 */
public final class BranchAccess {

    private BranchAccess() {}

    /** Verdadeiro se o usuário pode operar ao menos uma das filiais. */
    public static boolean allows(UUID... companyIds) {
        UserPrincipal user = currentUser();
        return user == null || !user.isBranchRestricted()
                || Arrays.stream(companyIds).anyMatch(id -> id != null && user.getCompanyIds().contains(id));
    }

    public static void require(UUID... anyOf) {
        if (!allows(anyOf)) {
            throw new BranchAccessDeniedException();
        }
    }

    /** O usuário logado quando ele é limitado a algumas filiais; senão, nulo. */
    public static UserPrincipal restrictedUser() {
        UserPrincipal user = currentUser();
        return user != null && user.isBranchRestricted() ? user : null;
    }

    /** Filiais do usuário limitado, para filtrar listas; nulo quando ele acessa todas. */
    public static Collection<UUID> restrictedCompanyIds() {
        UserPrincipal user = restrictedUser();
        return user != null ? user.getCompanyIds() : null;
    }

    private static UserPrincipal currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof UserPrincipal user ? user : null;
    }
}
