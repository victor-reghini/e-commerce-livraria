package com.livraria.ecommerce.domain.model.catalog;

import java.util.stream.Stream;

/** Código de barras aceito na nota fiscal. A SEFAZ recusa dígito errado e código interno da loja. */
public final class Gtin {

    public static final String NONE = "SEM GTIN";

    private Gtin() {}

    /** Kit não tem código próprio registrado; livro usa o ISBN-13. */
    public static String of(Sku sku) {
        if (sku == null || sku.isBundle()) {
            return NONE;
        }
        return Stream.of(sku.getIsbn(), sku.getBarcode())
                .map(IsbnValidator::clean)
                .filter(Gtin::isRegistered)
                .findFirst()
                .orElse(NONE);
    }

    /** Prefixos de livro (978 e 979) e do Brasil (789 e 790). */
    private static boolean isRegistered(String code) {
        if (code == null || !code.matches("(978|979|789|790)\\d{10}")) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 13; i++) {
            sum += (code.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return sum % 10 == 0;
    }
}
