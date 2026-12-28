package com.livraria.ecommerce.domain.model.ecommerce;

/** De onde vem a resposta quando a loja cobra um cliente. */
public enum PaymentMode {
    /** Nada chega ao Pagar.me: PIX e boleto são inventados e todo cartão é aprovado. */
    SIMULADO,
    /** Pagar.me com chave de teste (sk_test_...): sem dinheiro de verdade. */
    SANDBOX,
    PRODUCAO,
    /** Sem chave (com a simulação desligada) ou gateway desativado no painel: a loja não cobra. */
    INDISPONIVEL
}
