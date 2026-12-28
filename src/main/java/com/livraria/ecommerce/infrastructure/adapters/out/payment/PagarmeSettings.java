package com.livraria.ecommerce.infrastructure.adapters.out.payment;

import java.util.Map;

/** Configuração do Pagar.me da loja (Admin > Pagamentos), com os padrões da tela. */
record PagarmeSettings(Map<?, ?> values) {

    String secretKey() {
        return text("apiKey");
    }

    boolean hasSecretKey() {
        return !secretKey().isEmpty();
    }

    boolean isTestKey() {
        return secretKey().startsWith("sk_test_");
    }

    String text(String key) {
        Object value = values.get(key);
        return value != null ? value.toString().trim() : "";
    }

    /** Desligado só quando a loja desmarcou; o que nunca foi configurado vale como ligado. */
    boolean isOn(String key) {
        return !"false".equalsIgnoreCase(text(key));
    }

    int number(String key, int fallback) {
        try {
            int value = Integer.parseInt(text(key));
            return value > 0 ? value : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
