package com.livraria.ecommerce.domain.model.ecommerce;

/** Situação da cobrança depois de um pedido de cancelamento ao gateway. */
public enum ChargeCancellation {
    /** Ainda não tinha sido paga; não dá mais para pagar. */
    CANCELADA,
    /** Já tinha sido paga e o valor foi devolvido. */
    ESTORNADA,
    /** Estorno aceito pelo gateway, ainda não concluído. */
    EM_PROCESSAMENTO
}
