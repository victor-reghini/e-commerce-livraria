package com.livraria.ecommerce.domain.model.catalog;

/** Como a loja entrega a variação ao cliente. */
public enum SkuDistribution {
    VENDA,
    /** O cliente solicita e a equipe aprova antes de virar pedido. */
    DOACAO,
    /** Arquivo digital liberado, sem compra, para quem tem conta na loja. */
    DOWNLOAD_GRATUITO
}
