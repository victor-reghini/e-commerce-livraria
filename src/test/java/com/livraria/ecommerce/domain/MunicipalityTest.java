package com.livraria.ecommerce.domain;

import com.livraria.ecommerce.domain.model.company.Municipality;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Código do município no IBGE")
class MunicipalityTest {

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '"', value = {
            "São Paulo;SP;3550308",
            "sao paulo;sp;3550308",
            "Marialva';PR;4114807",
            "Campinas, São Paulo, Brasil;SP;3509502",
            "Alta Floresta D'Oeste;RO;1100015",
            "Palmas;PR;4117602",
            "Palmas;TO;1721000",
            "Taguatinga;DF;5300108"
    })
    void findsByNameAndState(String city, String state, String code) {
        assertEquals(code, Municipality.find(city, state).orElseThrow().code());
    }

    @Test
    void doesNotGuess() {
        assertTrue(Municipality.find("Tauá", "PR").isEmpty());
        assertTrue(Municipality.find("São Paulo", "São Paulo").isEmpty());
        assertTrue(Municipality.find(null, "SP").isEmpty());
    }
}
