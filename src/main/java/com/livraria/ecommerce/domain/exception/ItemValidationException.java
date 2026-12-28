package com.livraria.ecommerce.domain.exception;

import java.util.List;
import java.util.Map;

/** Operação em lote recusada por inteiro, com os motivos de cada item (chave: identificador do item). */
public class ItemValidationException extends BusinessException {

    private final Map<String, List<String>> errors;

    public ItemValidationException(String message, Map<String, List<String>> errors) {
        super(message);
        this.errors = Map.copyOf(errors);
    }

    public Map<String, List<String>> getErrors() {
        return errors;
    }
}
