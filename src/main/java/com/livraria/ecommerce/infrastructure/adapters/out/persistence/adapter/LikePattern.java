package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import java.util.regex.Pattern;

/** Texto digitado em uma busca, pronto para o LIKE: % e _ digitados valem como eles mesmos. */
final class LikePattern {

    /** Um único conjunto repetido: o tempo cresce em linha reta com o tamanho do texto. */
    private static final Pattern DOCUMENT_CHARS = Pattern.compile("[\\d./\\-\\s]+");

    private LikePattern() {}

    static String contains(String text) {
        String escaped = text == null ? "" : text.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    /** Só os dígitos, quando a busca é um CPF ou CNPJ, inteiro ou não, com ou sem pontuação; senão, não acha nada. */
    static String document(String text) {
        if (text == null || !DOCUMENT_CHARS.matcher(text).matches()) {
            return "";
        }
        String digits = text.replaceAll("\\D", "");
        return digits.isEmpty() ? "" : "%" + digits + "%";
    }
}
