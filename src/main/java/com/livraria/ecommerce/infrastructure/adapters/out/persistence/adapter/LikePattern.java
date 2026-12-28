package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

/** Texto digitado em uma busca, pronto para o LIKE: % e _ digitados valem como eles mesmos. */
final class LikePattern {

    private LikePattern() {}

    static String contains(String text) {
        String escaped = text == null ? "" : text.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    /** Só os dígitos, quando a busca é um CPF ou CNPJ, inteiro ou não, com ou sem pontuação; senão, não acha nada. */
    static String document(String text) {
        String trimmed = text == null ? "" : text.trim();
        return trimmed.matches("[\\d./\\-\\s]*\\d[\\d./\\-\\s]*") ? "%" + trimmed.replaceAll("\\D", "") + "%" : "";
    }
}
