package com.livraria.ecommerce.domain.model.common;

/** Página pedida pela tela, começando em zero, com um teto para uma chamada só não carregar o histórico inteiro. */
public record PageSlice(int page, int size) {

    public static final int MAX_SIZE = 200;

    public PageSlice {
        page = Math.max(0, page);
        size = Math.clamp(size, 1, MAX_SIZE);
    }

    public long offset() {
        return (long) page * size;
    }
}
