package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LikePatternTest {

    @Test
    @DisplayName("Curingas digitados na busca valem como texto")
    void escapesWildcards() {
        assertThat(LikePattern.contains(" 100%_a\\b ")).isEqualTo("%100\\%\\_a\\\\b%");
        assertThat(LikePattern.contains(null)).isEqualTo("%%");
    }

    @Test
    @DisplayName("CPF ou CNPJ é procurado só pelos dígitos; nome com número não é documento")
    void recognizesDocuments() {
        assertThat(LikePattern.document("12.345.678/0001-90")).isEqualTo("%12345678000190%");
        assertThat(LikePattern.document("12345")).isEqualTo("%12345%");
        assertThat(LikePattern.document("Escola 2")).isEmpty();
        assertThat(LikePattern.document("")).isEmpty();
        assertThat(LikePattern.document(null)).isEmpty();
    }
}
