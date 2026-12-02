package com.livraria.ecommerce.infrastructure.adapters.out.shipping;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingQuote;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.out.ShippingCalculatorPort;
import com.livraria.ecommerce.domain.port.out.TenantRepositoryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class ShippingCalculatorAdapter implements ShippingCalculatorPort {

    private static final Logger log = LoggerFactory.getLogger(ShippingCalculatorAdapter.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private TenantRepositoryPort tenantRepository;

    @Autowired
    public ShippingCalculatorAdapter(@Autowired(required = false) StringRedisTemplate redisTemplate,
                                    ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<ShippingQuote> calculate(UUID tenantId, String originZip, String destinationZip,
                                         int totalWeightGrams, double height, double width, double depth,
                                         BigDecimal declaredValue) {
        Map<String, Object> shippingSettings = loadShippingSettings(tenantId);

        String configuredOrigin = stringSetting(shippingSettings, "originZip", "").replaceAll("\\D", "");
        String cleanOrigin = configuredOrigin.length() == 8
                ? configuredOrigin
                : (originZip != null ? originZip.replaceAll("\\D", "") : "01001000");
        String cleanDest = destinationZip != null ? destinationZip.replaceAll("\\D", "") : "";

        boolean correiosEnabled = boolSetting(shippingSettings, "correiosEnabled", true);
        boolean sedexEnabled = correiosEnabled && boolSetting(shippingSettings, "correiosSedexEnabled", true);
        boolean pacEnabled = correiosEnabled && boolSetting(shippingSettings, "correiosPacEnabled", true);
        boolean impressoEnabled = correiosEnabled && boolSetting(shippingSettings, "correiosImpressoEnabled", false);
        boolean melhorEnvioEnabled = boolSetting(shippingSettings, "melhorEnvioEnabled", true);
        boolean pickupEnabled = boolSetting(shippingSettings, "pickupEnabled", true);
        String pickupInstructions = stringSetting(shippingSettings, "pickupInstructions", "Retirada no Balcão da Loja");
        if (pickupInstructions.isBlank()) {
            pickupInstructions = "Retirada no Balcão da Loja";
        }

        int extraDays = Math.max(0, intSetting(shippingSettings, "extraDays", 0));
        double handlingFee = Math.max(0.0, doubleSetting(shippingSettings, "handlingFee", 0.0));
        double freeThreshold = Math.max(0.0, doubleSetting(shippingSettings, "freeShippingThreshold", 0.0));
        int defaultWeight = Math.max(100, intSetting(shippingSettings, "defaultWeightGrams", 300));

        // Cálculo de peso cúbico padrão Correios/Melhor Envio (fator 6000)
        double cubicKg = (height * width * depth) / 6000.0;
        int cubicGrams = (int) (cubicKg * 1000);
        int finalWeightGrams = Math.max(totalWeightGrams, cubicGrams);
        if (finalWeightGrams <= 0) {
            finalWeightGrams = defaultWeight;
        }

        int configHash = shippingSettings.hashCode();
        String cacheKey = String.format("shipping:quote:%s:%d:%s:%s:%d:%s",
                tenantId, configHash, cleanOrigin, cleanDest, finalWeightGrams, declaredValue);

        // 1. Tentar recuperar do cache Redis
        if (redisTemplate != null) {
            try {
                String cachedJson = redisTemplate.opsForValue().get(cacheKey);
                if (cachedJson != null && !cachedJson.isBlank()) {
                    log.debug("Cotação de frete recuperada do cache Redis: {}", cacheKey);
                    return objectMapper.readValue(cachedJson, new TypeReference<List<ShippingQuote>>() {});
                }
            } catch (Exception e) {
                log.warn("Falha ao consultar cache Redis de frete: {}", e.getMessage());
            }
        }

        // 2. Calcular cotações multi-transportadora respeitando configurações da livraria
        List<ShippingQuote> quotes = new ArrayList<>();
        double weightFactor = finalWeightGrams / 500.0;
        boolean qualifiesFreeShipping = freeThreshold > 0
                && declaredValue != null
                && declaredValue.doubleValue() >= freeThreshold;
        boolean appliedFreeShipping = false;

        if (sedexEnabled) {
            BigDecimal sedexPrice = BigDecimal.valueOf(22.50 + (weightFactor * 3.50) + handlingFee)
                    .setScale(2, RoundingMode.HALF_UP);
            quotes.add(ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.SEDEX,
                    "Correios SEDEX", sedexPrice, 2 + extraDays));
        }

        if (pacEnabled) {
            BigDecimal pacPrice = qualifiesFreeShipping
                    ? BigDecimal.ZERO
                    : BigDecimal.valueOf(14.90 + (weightFactor * 2.00) + handlingFee)
                            .setScale(2, RoundingMode.HALF_UP);
            if (qualifiesFreeShipping) appliedFreeShipping = true;
            quotes.add(ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.PAC,
                    qualifiesFreeShipping ? "Correios PAC (Frete Grátis)" : "Correios PAC",
                    pacPrice, 6 + extraDays));
        }

        if (impressoEnabled) {
            BigDecimal impPrice = qualifiesFreeShipping && !appliedFreeShipping
                    ? BigDecimal.ZERO
                    : BigDecimal.valueOf(9.90 + (weightFactor * 1.40) + handlingFee)
                            .setScale(2, RoundingMode.HALF_UP);
            if (qualifiesFreeShipping && !appliedFreeShipping) appliedFreeShipping = true;
            quotes.add(ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.IMPRESSO_MODICO,
                    qualifiesFreeShipping && impPrice.signum() == 0
                            ? "Correios Impresso Módico (Frete Grátis)"
                            : "Correios Impresso Módico (Livros)",
                    impPrice, 8 + extraDays));
        }

        if (melhorEnvioEnabled) {
            BigDecimal meExpPrice = BigDecimal.valueOf(19.80 + (weightFactor * 3.00) + handlingFee)
                    .setScale(2, RoundingMode.HALF_UP);
            quotes.add(ShippingQuote.available(ShippingCarrier.MELHOR_ENVIO, ShippingService.MELHOR_ENVIO_EXPRESSO,
                    "Melhor Envio Expresso", meExpPrice, 3 + extraDays));

            boolean freeOnMeEco = qualifiesFreeShipping && !appliedFreeShipping;
            BigDecimal meEcoPrice = freeOnMeEco
                    ? BigDecimal.ZERO
                    : BigDecimal.valueOf(12.50 + (weightFactor * 1.80) + handlingFee)
                            .setScale(2, RoundingMode.HALF_UP);
            quotes.add(ShippingQuote.available(ShippingCarrier.MELHOR_ENVIO, ShippingService.MELHOR_ENVIO_ECONOMICO,
                    freeOnMeEco ? "Melhor Envio Econômico (Frete Grátis)" : "Melhor Envio Econômico",
                    meEcoPrice, 7 + extraDays));
        }

        if (pickupEnabled) {
            quotes.add(ShippingQuote.available(ShippingCarrier.RETIRADA, ShippingService.RETIRADA_BALCAO,
                    pickupInstructions, BigDecimal.ZERO, 0));
        }

        // 3. Salvar no cache Redis com TTL de 60 minutos
        if (redisTemplate != null) {
            try {
                String json = objectMapper.writeValueAsString(quotes);
                redisTemplate.opsForValue().set(cacheKey, json, Duration.ofMinutes(60));
            } catch (Exception e) {
                log.warn("Falha ao armazenar cotação no cache Redis: {}", e.getMessage());
            }
        }

        return quotes;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadShippingSettings(UUID tenantId) {
        if (tenantRepository == null || tenantId == null) {
            return Collections.emptyMap();
        }
        try {
            Tenant tenant = tenantRepository.findById(tenantId).orElse(null);
            if (tenant == null || tenant.getSettings() == null) {
                return Collections.emptyMap();
            }
            Object raw = tenant.getSettings().get("shipping");
            if (raw instanceof Map<?, ?> rawMap) {
                return (Map<String, Object>) rawMap;
            }
        } catch (Exception e) {
            log.warn("Falha ao carregar configurações de frete do tenant {}: {}", tenantId, e.getMessage());
        }
        return Collections.emptyMap();
    }

    private boolean boolSetting(Map<String, Object> map, String key, boolean fallback) {
        Object val = map.get(key);
        if (val instanceof Boolean b) return b;
        if (val instanceof String s) return Boolean.parseBoolean(s);
        return fallback;
    }

    private int intSetting(Map<String, Object> map, String key, int fallback) {
        Object val = map.get(key);
        if (val instanceof Number n) return n.intValue();
        if (val instanceof String s) {
            try { return Integer.parseInt(s); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    private double doubleSetting(Map<String, Object> map, String key, double fallback) {
        Object val = map.get(key);
        if (val instanceof Number n) return n.doubleValue();
        if (val instanceof String s) {
            try { return Double.parseDouble(s); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    private String stringSetting(Map<String, Object> map, String key, String fallback) {
        Object val = map.get(key);
        return val != null ? val.toString().trim() : fallback;
    }
}

