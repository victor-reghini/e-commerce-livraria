package com.livraria.ecommerce.domain.model.ecommerce;

/** De onde vem o pedido e que caminho ele segue. Vendas de balcão e de eventos não são pedidos: já nascem concluídas. */
public enum OrderType {
    /** Compra na loja: paga antes do envio, com nota fiscal e etiqueta. */
    LOJA_ONLINE,
    /** Orçamento faturado pela equipe, que escolhe o vencimento do boleto. */
    VENDA_A_PRAZO,
    /** O comprador aprova o orçamento e o pedido segue direto para envio; o boleto vai por e-mail no despacho. */
    CONSIGNADA,
    /** Solicitação de doação aprovada pela equipe: o livro sai de graça e o cliente normalmente paga só o frete. */
    DOACAO
}
