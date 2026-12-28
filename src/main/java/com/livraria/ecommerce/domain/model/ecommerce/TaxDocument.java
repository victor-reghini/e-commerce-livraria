package com.livraria.ecommerce.domain.model.ecommerce;

/** CPF ou CNPJ numérico. A trava de inadimplência compara documentos, por isso um dígito errado não pode passar. */
public final class TaxDocument {

    private TaxDocument() {}

    public static String normalize(String document) {
        return document == null ? "" : document.replaceAll("\\D", "");
    }

    public static boolean isValid(String document) {
        String digits = normalize(document);
        if (digits.chars().distinct().count() <= 1) {
            return false;
        }
        return switch (digits.length()) {
            case 11 -> checkDigit(digits, 9, 11) && checkDigit(digits, 10, 11);
            case 14 -> checkDigit(digits, 12, 9) && checkDigit(digits, 13, 9);
            default -> false;
        };
    }

    /** Módulo 11 com pesos de 2 até maxWeight, da direita para a esquerda, sobre os dígitos antes de position. */
    private static boolean checkDigit(String digits, int position, int maxWeight) {
        int sum = 0;
        int weight = 2;
        for (int i = position - 1; i >= 0; i--) {
            sum += (digits.charAt(i) - '0') * weight;
            weight = weight == maxWeight ? 2 : weight + 1;
        }
        int rest = sum % 11;
        return digits.charAt(position) - '0' == (rest < 2 ? 0 : 11 - rest);
    }
}
