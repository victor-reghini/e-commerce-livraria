package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.CreateTenantRequest;
import com.livraria.ecommerce.application.dto.TenantDto;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.in.TenantUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants")
@Tag(name = "Tenants", description = "Gestão de Lojistas e Configuração Multi-Tenant")
public class TenantController {

    private static final UUID DEFAULT_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final TenantUseCase tenantUseCase;

    public TenantController(TenantUseCase tenantUseCase) {
        this.tenantUseCase = tenantUseCase;
    }

    private UUID resolveTenantId(String headerTenantId) {
        if (headerTenantId != null && !headerTenantId.isBlank()) {
            return UUID.fromString(headerTenantId.trim());
        }
        return TenantContext.getTenantId().orElse(DEFAULT_TENANT_ID);
    }

    private TenantDto toAdminSafeDto(Tenant tenant) {
        return new TenantDto(
                tenant.getId(),
                tenant.getSlug(),
                tenant.getName(),
                tenant.getTradeName(),
                tenant.getCnpj(),
                tenant.getEmail(),
                tenant.getPhone(),
                tenant.getStatus(),
                tenantUseCase.sanitizeSettingsForAdmin(tenant.getSettings()),
                tenant.getCreatedAt(),
                tenant.getUpdatedAt()
        );
    }

    @GetMapping("/current")
    @PreAuthorize("hasAnyAuthority('COMPANY_MANAGE', 'CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Obter dados e configurações da livraria (tenant) atual")
    public ResponseEntity<TenantDto> getCurrentTenant(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        Tenant tenant = tenantUseCase.getTenantById(resolveTenantId(tenantHeader));
        return ResponseEntity.ok(toAdminSafeDto(tenant));
    }

    @PutMapping("/current")
    @PreAuthorize("hasAnyAuthority('COMPANY_MANAGE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Atualizar dados cadastrais, branding, banners, frete e pagamentos da livraria atual")
    public ResponseEntity<TenantDto> updateCurrentTenant(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @RequestBody UpdateCurrentTenantRequest request) {
        UUID tenantId = resolveTenantId(tenantHeader);
        Tenant updated = tenantUseCase.updateCurrentTenant(
                tenantId,
                new TenantUseCase.UpdateTenantCommand(
                        request.name(),
                        request.tradeName(),
                        request.cnpj(),
                        request.email(),
                        request.phone(),
                        request.settings()
                )
        );
        return ResponseEntity.ok(toAdminSafeDto(updated));
    }

    @PostMapping("/current/upload-asset-url")
    @PreAuthorize("hasAnyAuthority('COMPANY_MANAGE', 'CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Gerar URL pré-assinada no MinIO/S3 para upload de logo ou banner da loja")
    public ResponseEntity<TenantUseCase.AssetUploadResponse> generateAssetUploadUrl(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @RequestParam(defaultValue = "branding") String folder,
            @RequestParam String fileName,
            @RequestParam(defaultValue = "image/png") String contentType) {
        UUID tenantId = resolveTenantId(tenantHeader);
        return ResponseEntity.ok(tenantUseCase.generateAssetUploadUrl(tenantId, folder, fileName, contentType));
    }

    public record UpdateCurrentTenantRequest(
            String name,
            String tradeName,
            String cnpj,
            String email,
            String phone,
            Map<String, Object> settings
    ) {}

    @PostMapping
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "Cadastrar um novo tenant no ecossistema")
    public ResponseEntity<TenantDto> createTenant(@Valid @RequestBody CreateTenantRequest request) {
        TenantUseCase.CreateTenantCommand command = new TenantUseCase.CreateTenantCommand(
                request.slug(),
                request.name(),
                request.tradeName(),
                request.cnpj(),
                request.email(),
                request.phone(),
                request.settings(),
                request.primaryDomain()
        );

        Tenant created = tenantUseCase.createTenant(command);
        return ResponseEntity.status(HttpStatus.CREATED).body(toAdminSafeDto(created));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "Listar todos os tenants cadastrados")
    public ResponseEntity<List<TenantDto>> listAllTenants() {
        List<TenantDto> list = tenantUseCase.listAllTenants().stream()
                .map(this::toAdminSafeDto)
                .toList();
        return ResponseEntity.ok(list);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "Buscar tenant por UUID")
    public ResponseEntity<TenantDto> getTenantById(@PathVariable UUID id) {
        Tenant tenant = tenantUseCase.getTenantById(id);
        return ResponseEntity.ok(toAdminSafeDto(tenant));
    }

    @GetMapping("/slug/{slug}")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Operation(summary = "Buscar tenant pelo slug")
    public ResponseEntity<TenantDto> getTenantBySlug(@PathVariable String slug) {
        Tenant tenant = tenantUseCase.getTenantBySlug(slug);
        return ResponseEntity.ok(toAdminSafeDto(tenant));
    }
}

