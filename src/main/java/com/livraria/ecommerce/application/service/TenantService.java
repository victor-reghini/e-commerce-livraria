package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.TenantNotFoundException;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.model.tenant.TenantDomain;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.TenantUseCase;
import com.livraria.ecommerce.domain.port.out.StoragePort;
import com.livraria.ecommerce.domain.port.out.TenantRepositoryPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TenantService implements TenantUseCase {

    private final TenantRepositoryPort tenantRepository;
    private final AuditUseCase auditUseCase;

    @Autowired(required = false)
    private StoragePort storagePort;

    @Value("${aws.s3.bucket-media:ecommerce-media}")
    private String mediaBucket = "ecommerce-media";

    @Value("${app.storage.public-endpoint-url:}")
    private String publicEndpointUrl = "";

    @Value("${app.storage.endpoint-url:http://localhost:9000}")
    private String storageEndpointUrl = "http://localhost:9000";

    @Autowired
    public TenantService(TenantRepositoryPort tenantRepository,
                         @Autowired(required = false) AuditUseCase auditUseCase) {
        this.tenantRepository = tenantRepository;
        this.auditUseCase = auditUseCase;
    }

    public TenantService(TenantRepositoryPort tenantRepository) {
        this(tenantRepository, null);
    }

    @Override
    @Transactional
    public Tenant createTenant(CreateTenantCommand command) {
        if (tenantRepository.existsBySlug(command.slug())) {
            throw new BusinessException("Já existe um tenant cadastrado com o slug: " + command.slug());
        }

        Tenant tenant = Tenant.create(
                command.slug(),
                command.name(),
                command.tradeName(),
                command.cnpj(),
                command.email(),
                command.phone(),
                command.settings()
        );

        Tenant savedTenant = tenantRepository.save(tenant);

        if (command.primaryDomain() != null && !command.primaryDomain().isBlank()) {
            TenantDomain primaryDomain = TenantDomain.create(savedTenant.getId(), command.primaryDomain(), true);
            tenantRepository.saveDomain(primaryDomain);
        }

        if (auditUseCase != null) {
            auditUseCase.recordEvent("TENANT_CREATED", "TENANT", savedTenant.getId().toString(), Map.of(
                    "name", savedTenant.getName(),
                    "slug", savedTenant.getSlug(),
                    "cnpj", savedTenant.getCnpj() != null ? savedTenant.getCnpj() : ""
            ));
        }

        return savedTenant;
    }

    @Override
    @Transactional(readOnly = true)
    public Tenant getTenantById(UUID id) {
        return tenantRepository.findById(id)
                .orElseThrow(() -> new TenantNotFoundException(id));
    }

    @Override
    @Transactional(readOnly = true)
    public Tenant getTenantBySlug(String slug) {
        return tenantRepository.findBySlug(slug)
                .orElseThrow(() -> new TenantNotFoundException("slug=" + slug));
    }

    @Override
    @Transactional(readOnly = true)
    public Tenant getTenantByDomain(String domain) {
        return tenantRepository.findByDomain(domain)
                .orElseThrow(() -> new TenantNotFoundException("domain=" + domain));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Tenant> listAllTenants() {
        return tenantRepository.findAll();
    }

    @Override
    @Transactional
    public void linkDomain(UUID tenantId, String domain, boolean primary) {
        Tenant tenant = getTenantById(tenantId);
        TenantDomain tenantDomain = TenantDomain.create(tenant.getId(), domain, primary);
        tenantRepository.saveDomain(tenantDomain);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("TENANT_DOMAIN_LINKED", "TENANT", tenantId.toString(), Map.of(
                    "domain", domain,
                    "primary", primary
            ));
        }
    }

    @Override
    @Transactional
    public Tenant updateCurrentTenant(UUID tenantId, UpdateTenantCommand command) {
        Tenant tenant = getTenantById(tenantId);
        Map<String, Object> existingSettings = tenant.getSettings() != null ? tenant.getSettings() : Map.of();
        Map<String, Object> mergedSettings = mergeSettingsSafely(existingSettings, command.settings());

        if (command.settings() != null && command.settings().containsKey("pagarme")
                && mergedSettings.get("pagarme") instanceof Map<?, ?> pagarme) {
            requireConsistentPagarmeKeys(pagarme);
        }

        String nextName = (command.name() != null && !command.name().isBlank())
                ? command.name().trim()
                : tenant.getName();
        String nextTradeName = command.tradeName() != null ? command.tradeName().trim() : tenant.getTradeName();
        String nextCnpj = command.cnpj() != null ? command.cnpj().trim() : tenant.getCnpj();
        String nextEmail = (command.email() != null && !command.email().isBlank())
                ? command.email().trim()
                : tenant.getEmail();
        String nextPhone = command.phone() != null ? command.phone().trim() : tenant.getPhone();

        tenant.update(nextName, nextTradeName, nextCnpj, nextEmail, nextPhone, mergedSettings);
        Tenant saved = tenantRepository.save(tenant);

        if (auditUseCase != null) {
            auditUseCase.recordEvent("TENANT_SETTINGS_UPDATED", "TENANT", tenantId.toString(), Map.of(
                    "name", saved.getName(),
                    "sections", command.settings() != null ? new ArrayList<>(command.settings().keySet()) : List.of()
            ));
        }

        return saved;
    }

    /** Chave errada só apareceria quando o primeiro cliente tentasse pagar. */
    private static void requireConsistentPagarmeKeys(Map<?, ?> pagarme) {
        String secretKey = settingText(pagarme, "apiKey");
        String publicKey = settingText(pagarme, "publicKey");
        if (!secretKey.isEmpty() && !secretKey.startsWith("sk_")) {
            throw new BusinessException("A chave secreta do Pagar.me começa com sk_. Confira se não trocou pela chave pública.");
        }
        if (!publicKey.isEmpty() && !publicKey.startsWith("pk_")) {
            throw new BusinessException("A chave pública do Pagar.me começa com pk_. Nunca coloque ali a chave secreta: ela aparece na loja.");
        }
        if (secretKey.isEmpty()) {
            return;
        }
        boolean test = secretKey.startsWith("sk_test_");
        if (!publicKey.isEmpty() && publicKey.startsWith("pk_test_") != test) {
            throw new BusinessException("Uma chave do Pagar.me é de teste e a outra é de produção. Use as duas do mesmo ambiente.");
        }
        if (test == "production".equals(settingText(pagarme, "environment"))) {
            throw new BusinessException(test
                    ? "A chave cadastrada é de teste (sk_test_). Para o ambiente Produção, use as chaves de produção."
                    : "A chave cadastrada é de produção. Escolha o ambiente Produção.");
        }
    }

    private static String settingText(Map<?, ?> settings, String key) {
        Object value = settings.get(key);
        return value != null ? value.toString().trim() : "";
    }

    @Override
    public AssetUploadResponse generateAssetUploadUrl(UUID tenantId, String folder, String fileName, String contentType) {
        if (storagePort == null) {
            throw new BusinessException("Serviço de storage de mídia não disponível.");
        }
        String cleanFolder = folder != null ? folder.trim().toLowerCase() : "";
        if (!"branding".equals(cleanFolder) && !"banners".equals(cleanFolder)) {
            throw new BusinessException("Pasta de upload inválida. Utilize 'branding' ou 'banners'.");
        }
        String rawName = (fileName != null && !fileName.isBlank()) ? fileName.trim() : "asset.png";
        String safeName = rawName.replaceAll("[^a-zA-Z0-9._-]", "_");
        String bucket = (mediaBucket != null && !mediaBucket.isBlank()) ? mediaBucket : "ecommerce-media";
        String key = "tenants/" + tenantId + "/" + cleanFolder + "/" + UUID.randomUUID() + "-" + safeName;

        Duration duration = Duration.ofMinutes(15);
        String uploadUrl = storagePort.generatePresignedUploadUrl(bucket, key, duration);

        String baseUrl = (publicEndpointUrl != null && !publicEndpointUrl.isBlank())
                ? publicEndpointUrl
                : storageEndpointUrl;
        String cleanBase = baseUrl != null ? baseUrl.replaceAll("/+$", "") : "http://localhost:9000";
        String publicUrl = cleanBase + "/" + bucket + "/" + key;

        return new AssetUploadResponse(uploadUrl, key, publicUrl, duration.toSeconds());
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> sanitizeSettingsForAdmin(Map<String, Object> rawSettings) {
        if (rawSettings == null || rawSettings.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : rawSettings.entrySet()) {
            if (entry.getValue() == null) continue;
            if ("pagarme".equals(entry.getKey()) && entry.getValue() instanceof Map<?, ?> pMap) {
                Map<String, Object> sanitizedPagarme = new LinkedHashMap<>();
                pMap.forEach((k, v) -> {
                    if (k != null && v != null) sanitizedPagarme.put(String.valueOf(k), v);
                });
                Object rawApiKey = sanitizedPagarme.remove("apiKey");
                Object rawWebhookSecret = sanitizedPagarme.remove("webhookSecret");
                String apiKeyStr = rawApiKey != null ? rawApiKey.toString().trim() : "";
                String webhookStr = rawWebhookSecret != null ? webhookWebhookSafe(rawWebhookSecret) : "";
                sanitizedPagarme.put("hasApiKey", !apiKeyStr.isEmpty());
                if (apiKeyStr.length() >= 4) {
                    sanitizedPagarme.put("apiKeyPreview", "••••" + apiKeyStr.substring(apiKeyStr.length() - 4));
                }
                sanitizedPagarme.put("hasWebhookSecret", !webhookStr.isEmpty());
                copy.put("pagarme", sanitizedPagarme);
            } else if ("shipping".equals(entry.getKey()) && entry.getValue() instanceof Map<?, ?> sMap) {
                Map<String, Object> sanitizedShipping = new LinkedHashMap<>();
                sMap.forEach((k, v) -> {
                    if (k != null && v != null) sanitizedShipping.put(String.valueOf(k), v);
                });
                Object rawAccessCode = sanitizedShipping.remove("correiosAccessCode");
                Object rawMeToken = sanitizedShipping.remove("melhorEnvioToken");
                sanitizedShipping.put("hasCorreiosAccessCode", rawAccessCode != null && !rawAccessCode.toString().isBlank());
                sanitizedShipping.put("hasMelhorEnvioToken", rawMeToken != null && !rawMeToken.toString().isBlank());
                copy.put("shipping", sanitizedShipping);
            } else {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return copy;
    }

    private String webhookWebhookSafe(Object val) {
        return val != null ? val.toString().trim() : "";
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mergeSettingsSafely(Map<String, Object> existing, Map<String, Object> incoming) {
        Map<String, Object> result = new HashMap<>();
        if (existing != null) {
            existing.forEach((k, v) -> {
                if (k != null && v != null) result.put(k, v);
            });
        }
        if (incoming == null || incoming.isEmpty()) {
            return result;
        }

        for (Map.Entry<String, Object> entry : incoming.entrySet()) {
            String key = entry.getKey();
            Object val = entry.getValue();
            if (key == null) continue;
            if (val == null) {
                result.remove(key);
                continue;
            }
            if (val instanceof Map<?, ?> incomingMap && result.get(key) instanceof Map<?, ?> existingMap) {
                Map<String, Object> mergedSub = new HashMap<>();
                existingMap.forEach((sk, sv) -> {
                    if (sk != null && sv != null) mergedSub.put(String.valueOf(sk), sv);
                });
                incomingMap.forEach((sk, sv) -> {
                    if (sk == null) return;
                    String subKey = String.valueOf(sk);
                    boolean isSecretField = "apiKey".equals(subKey)
                            || "webhookSecret".equals(subKey)
                            || "correiosAccessCode".equals(subKey)
                            || "melhorEnvioToken".equals(subKey);
                    boolean isMaskedHelper = "hasApiKey".equals(subKey)
                            || "apiKeyPreview".equals(subKey)
                            || "hasWebhookSecret".equals(subKey)
                            || "hasCorreiosAccessCode".equals(subKey)
                            || "hasMelhorEnvioToken".equals(subKey);
                    if (isMaskedHelper) {
                        return;
                    }
                    if ("removeApiKey".equals(subKey)) {
                        if (Boolean.TRUE.equals(sv)) {
                            mergedSub.remove("apiKey"); // chave em branco significa "manter"; remover precisa ser explícito
                        }
                        return;
                    }
                    if (sv == null || (sv instanceof String str && str.isBlank())) {
                        if (!isSecretField) {
                            mergedSub.remove(subKey);
                        }
                    } else {
                        mergedSub.put(subKey, sv);
                    }
                });
                result.put(key, mergedSub);
            } else if (val instanceof Map<?, ?> incomingMap) {
                Map<String, Object> cleanSub = new HashMap<>();
                incomingMap.forEach((sk, sv) -> {
                    if (sk != null && sv != null) cleanSub.put(String.valueOf(sk), sv);
                });
                result.put(key, cleanSub);
            } else {
                result.put(key, val);
            }
        }
        return result;
    }
}

