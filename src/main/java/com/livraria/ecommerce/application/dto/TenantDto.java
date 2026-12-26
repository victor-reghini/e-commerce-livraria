package com.livraria.ecommerce.application.dto;

import com.livraria.ecommerce.domain.model.tenant.TenantStatus;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code settings} pode conter segredos: monte sempre com {@code TenantUseCase.sanitizeSettingsForAdmin}. */
public record TenantDto(
        UUID id,
        String slug,
        String name,
        String tradeName,
        String cnpj,
        String email,
        String phone,
        TenantStatus status,
        Map<String, Object> settings,
        Instant createdAt,
        Instant updatedAt
) {}
