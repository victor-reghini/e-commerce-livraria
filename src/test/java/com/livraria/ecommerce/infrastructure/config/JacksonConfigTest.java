package com.livraria.ecommerce.infrastructure.config;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Trava o contrato JSON da API: os padrões do Jackson 3 puro quebrariam estes casos. */
class JacksonConfigTest {

    private final JsonMapper mapper = new JacksonConfig().objectMapper();

    record Exemplo(String nome, int quantidade, boolean ativo, LocalDate dia, Instant criadoEm) {}

    @Test
    void campoPrimitivoOmitidoOuNuloUsaValorPadrao() {
        Exemplo e = mapper.readValue("{\"nome\":\"x\",\"quantidade\":null,\"campoDesconhecido\":1}", Exemplo.class);

        assertEquals(0, e.quantidade());
        assertFalse(e.ativo());
    }

    @Test
    void datasEmIsoEPropriedadesNaOrdemDeDeclaracao() {
        Exemplo e = new Exemplo("x", 1, true, LocalDate.of(2027, 1, 2), Instant.parse("2027-01-02T03:04:05Z"));

        assertEquals("{\"nome\":\"x\",\"quantidade\":1,\"ativo\":true,\"dia\":\"2027-01-02\",\"criadoEm\":\"2027-01-02T03:04:05Z\"}",
                mapper.writeValueAsString(e));
    }
}
