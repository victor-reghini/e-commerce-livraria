package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.catalog.CatalogDto;
import com.livraria.ecommerce.application.dto.catalog.CatalogResponseMapper;
import com.livraria.ecommerce.domain.model.catalog.Product;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.in.CatalogUseCase;
import com.livraria.ecommerce.domain.port.in.TenantUseCase;
import com.livraria.ecommerce.domain.port.out.StockRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CompanyJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCompanyRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/store")
@Tag(name = "Loja Pública (Storefront)", description = "Endpoints públicos otimizados para SSR (Next.js), PDP e Busca com Autocomplete")
public class StorefrontController {

    private final CatalogUseCase catalogUseCase;
    private final StockRepositoryPort stockRepository;
    private final SpringDataCompanyRepository companyRepository;

    @Autowired(required = false)
    private TenantUseCase tenantUseCase;

    public StorefrontController(CatalogUseCase catalogUseCase,
                                StockRepositoryPort stockRepository,
                                SpringDataCompanyRepository companyRepository) {
        this.catalogUseCase = catalogUseCase;
        this.stockRepository = stockRepository;
        this.companyRepository = companyRepository;
    }

    private UUID getTenantId(String headerTenantId) {
        if (headerTenantId != null && !headerTenantId.isBlank()) {
            return UUID.fromString(headerTenantId);
        }
        return TenantContext.getTenantId()
                .orElse(UUID.fromString("00000000-0000-0000-0000-000000000001"));
    }

    @GetMapping("/products")
    @Operation(summary = "Listagem pública de produtos com paginação e filtros facetados")
    public ResponseEntity<List<CatalogDto.ProductResponse>> listProducts(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID publisherId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "24") int size) {
        UUID tenantId = getTenantId(tenantIdHeader);
        List<Product> products = catalogUseCase.searchProducts(tenantId, query, categoryId, publisherId, true, page, size);
        return ResponseEntity.ok(products.stream().map(p -> toProductResponse(p, tenantId)).toList());
    }

    @GetMapping("/products/{slug}")
    @Operation(summary = "PDP - Página de Detalhe do Produto por slug com variações SKUs e disponibilidade")
    public ResponseEntity<CatalogDto.ProductResponse> getProductBySlug(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @PathVariable String slug) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Product product = catalogUseCase.getProductBySlug(tenantId, slug);
        return ResponseEntity.ok(toProductResponse(product, tenantId));
    }

    @GetMapping("/search")
    @Operation(summary = "Busca textual rápida de produtos com autocomplete para a barra de pesquisa")
    public ResponseEntity<List<CatalogDto.ProductResponse>> search(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader,
            @RequestParam("q") String q,
            @RequestParam(defaultValue = "10") int limit) {
        UUID tenantId = getTenantId(tenantIdHeader);
        List<Product> products = catalogUseCase.searchProducts(tenantId, q, null, null, true, 0, limit);
        return ResponseEntity.ok(products.stream().map(p -> toProductResponse(p, tenantId)).toList());
    }

    @GetMapping("/banners")
    @Operation(summary = "Listar banners ativos da loja ordenados para exibição na vitrine")
    public ResponseEntity<List<Map<String, Object>>> listPublicBanners(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader) {
        UUID tenantId = getTenantId(tenantIdHeader);
        if (tenantUseCase == null) {
            return ResponseEntity.ok(List.of());
        }
        Tenant tenant = tenantUseCase.getTenantById(tenantId);
        return ResponseEntity.ok(extractActiveBanners(tenant.getSettings()));
    }

    @GetMapping("/config")
    @Operation(summary = "Configuração pública consolidada da loja (branding, frete grátis, métodos ativos e banners)")
    public ResponseEntity<Map<String, Object>> getPublicStoreConfig(
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantIdHeader) {
        UUID tenantId = getTenantId(tenantIdHeader);
        Map<String, Object> result = new LinkedHashMap<>();
        if (tenantUseCase == null) {
            return ResponseEntity.ok(result);
        }
        Tenant tenant = tenantUseCase.getTenantById(tenantId);
        Map<String, Object> settings = tenant.getSettings() != null ? tenant.getSettings() : Map.of();

        result.put("tenantId", tenant.getId());
        result.put("name", tenant.getName());
        result.put("tradeName", tenant.getTradeName());
        result.put("slug", tenant.getSlug());
        result.put("logoUrl", settings.getOrDefault("logoUrl", settings.getOrDefault("logo_url", "")));
        result.put("primaryColor", settings.getOrDefault("primaryColor", settings.getOrDefault("primary_color", "#2563eb")));
        result.put("secondaryColor", settings.getOrDefault("secondaryColor", settings.getOrDefault("secondary_color", "")));
        result.put("tagline", settings.getOrDefault("tagline", ""));
        result.put("topBarMessage", settings.getOrDefault("topBarMessage", ""));
        result.put("supportEmail", settings.getOrDefault("supportEmail", tenant.getEmail()));
        result.put("supportPhone", settings.getOrDefault("supportPhone", tenant.getPhone() != null ? tenant.getPhone() : ""));
        result.put("whatsappNumber", settings.getOrDefault("whatsappNumber", ""));
        result.put("instagramUrl", settings.getOrDefault("instagramUrl", ""));
        result.put("facebookUrl", settings.getOrDefault("facebookUrl", ""));
        result.put("address", settings.getOrDefault("address", ""));
        result.put("footerText", settings.getOrDefault("footerText", ""));

        double freeThreshold = parseDoubleSafe(settings.get("freeShippingThreshold"), -1);
        if (freeThreshold < 0 && settings.get("shipping") instanceof Map<?, ?> shipMap) {
            freeThreshold = parseDoubleSafe(shipMap.get("freeShippingThreshold"), 150.0);
        }
        result.put("freeShippingThreshold", freeThreshold >= 0 ? freeThreshold : 150.0);

        Map<String, Object> paymentPublic = new LinkedHashMap<>();
        if (settings.get("pagarme") instanceof Map<?, ?> pgMap) {
            paymentPublic.put("pixEnabled", parseBooleanSafe(pgMap.get("pixEnabled"), true));
            paymentPublic.put("creditCardEnabled", parseBooleanSafe(pgMap.get("creditCardEnabled"), true));
            paymentPublic.put("maxInstallments", parseIntSafe(pgMap.get("maxInstallments"), 12));
            paymentPublic.put("interestFreeInstallments", parseIntSafe(pgMap.get("interestFreeInstallments"), 3));
            paymentPublic.put("boletoEnabled", parseBooleanSafe(pgMap.get("boletoEnabled"), true));
            paymentPublic.put("publicKey", pgMap.get("publicKey") != null ? pgMap.get("publicKey") : "");
        } else {
            paymentPublic.put("pixEnabled", true);
            paymentPublic.put("creditCardEnabled", true);
            paymentPublic.put("maxInstallments", 12);
            paymentPublic.put("interestFreeInstallments", 3);
            paymentPublic.put("boletoEnabled", true);
        }
        result.put("paymentOptions", paymentPublic);
        result.put("banners", extractActiveBanners(settings));
        return ResponseEntity.ok(result);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extractActiveBanners(Map<String, Object> settings) {
        if (settings == null || !(settings.get("banners") instanceof List<?> rawList)) {
            return List.of();
        }
        Instant now = Instant.now();
        List<Map<String, Object>> activeBanners = new ArrayList<>();
        for (Object item : rawList) {
            if (!(item instanceof Map<?, ?> rawMap)) continue;
            Map<String, Object> banner = new LinkedHashMap<>();
            rawMap.forEach((k, v) -> {
                if (k != null && v != null) banner.put(String.valueOf(k), v);
            });
            if (!parseBooleanSafe(banner.get("active"), true)) continue;

            if (!isWithinSchedule(banner.get("startsAt"), banner.get("endsAt"), now)) continue;
            activeBanners.add(banner);
        }
        activeBanners.sort(Comparator.comparingInt(b -> parseIntSafe(b.get("displayOrder"), 0)));
        return activeBanners;
    }

    private boolean isWithinSchedule(Object startsObj, Object endsObj, Instant now) {
        try {
            if (startsObj instanceof String s && !s.isBlank()) {
                String normalized = s.length() == 10 ? s + "T00:00:00Z" : (s.endsWith("Z") ? s : s + "Z");
                if (now.isBefore(Instant.parse(normalized))) return false;
            }
            if (endsObj instanceof String e && !e.isBlank()) {
                String normalized = e.length() == 10 ? e + "T23:59:59Z" : (e.endsWith("Z") ? e : e + "Z");
                if (now.isAfter(Instant.parse(normalized))) return false;
            }
        } catch (Exception ignored) {
            // Datas malformadas não derrubam a vitrine pública
        }
        return true;
    }

    private boolean parseBooleanSafe(Object val, boolean fallback) {
        if (val instanceof Boolean b) return b;
        if (val instanceof String s) return Boolean.parseBoolean(s);
        return fallback;
    }

    private int parseIntSafe(Object val, int fallback) {
        if (val instanceof Number n) return n.intValue();
        if (val instanceof String s) {
            try { return Integer.parseInt(s); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    private double parseDoubleSafe(Object val, double fallback) {
        if (val instanceof Number n) return n.doubleValue();
        if (val instanceof String s) {
            try { return Double.parseDouble(s); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    private CatalogDto.ProductResponse toProductResponse(Product product, UUID tenantId) {
        UUID companyId = companyRepository.findAllByTenantId(tenantId).stream()
                .filter(CompanyJpaEntity::isHeadquarters)
                .findFirst()
                .map(CompanyJpaEntity::getId)
                .orElse(UUID.fromString("00000000-0000-0000-0000-000000000001"));

        return CatalogResponseMapper.toProductResponse(
                product,
                sku -> catalogUseCase.calculateAvailableStock(tenantId, companyId, sku.getId())
        );
    }
}
