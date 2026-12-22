package com.livraria.ecommerce.infrastructure.adapters.in.web.exception;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Erros do CLIENTE (parâmetro ausente, método errado, JSON inválido...) devem ser 4xx, nunca 500. */
@DisplayName("GlobalExceptionHandler - erros de requisição respondem 4xx")
class GlobalExceptionHandlerTest {

    @RestController
    static class DummyController {
        @GetMapping("/dummy/stock")
        Map<String, Object> stock(@RequestParam UUID companyId) { return Map.of("ok", companyId); }

        @GetMapping("/dummy/header")
        Map<String, Object> header(@RequestHeader("X-Obrigatorio") String h) { return Map.of("ok", h); }

        @PostMapping("/dummy/body")
        Map<String, Object> body(@RequestBody Map<String, Object> body) { return body; }

        @GetMapping("/dummy/boom")
        Map<String, Object> boom() { throw new IllegalStateException("falha inesperada"); }
    }

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new DummyController())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    @DisplayName("Parâmetro obrigatório ausente -> 400 com mensagem clara")
    void missingParameter() throws Exception {
        mockMvc.perform(get("/dummy/stock"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("companyId")));
    }

    @Test
    @DisplayName("Parâmetro com tipo inválido (UUID) -> 400")
    void invalidParameterType() throws Exception {
        mockMvc.perform(get("/dummy/stock").param("companyId", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("companyId")));
    }

    @Test
    @DisplayName("Cabeçalho obrigatório ausente -> 400")
    void missingHeader() throws Exception {
        mockMvc.perform(get("/dummy/header")).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Método HTTP não permitido -> 405 com cabeçalho Allow")
    void methodNotAllowed() throws Exception {
        mockMvc.perform(put("/dummy/stock"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow"));
    }

    @Test
    @DisplayName("Corpo JSON inválido -> 400")
    void unreadableBody() throws Exception {
        mockMvc.perform(post("/dummy/body").contentType(MediaType.APPLICATION_JSON).content("{nao-json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Tipo de mídia não suportado -> 415")
    void unsupportedMediaType() throws Exception {
        mockMvc.perform(post("/dummy/body").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    @DisplayName("Falha inesperada continua sendo 500 genérico, sem vazar detalhes")
    void unexpectedErrorStays500() throws Exception {
        mockMvc.perform(get("/dummy/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("falha inesperada"))));
    }
}
