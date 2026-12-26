package com.livraria.ecommerce.infrastructure.security;

import org.springframework.security.access.AccessDeniedException;

public class BranchAccessDeniedException extends AccessDeniedException {
    public BranchAccessDeniedException() {
        super("Seu usuário não tem acesso a esta filial.");
    }
}
