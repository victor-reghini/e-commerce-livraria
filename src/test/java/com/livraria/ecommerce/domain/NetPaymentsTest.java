package com.livraria.ecommerce.domain;

import com.livraria.ecommerce.domain.model.pos.NetPayments;
import com.livraria.ecommerce.domain.model.pos.PaymentMethod;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NetPaymentsTest {

    @Test
    void trocoSaiDoDinheiroENaoDoCartao() {
        Map<PaymentMethod, BigDecimal> net = NetPayments.of(new BigDecimal("120.00"), Map.of(
                PaymentMethod.DINHEIRO, new BigDecimal("100.00"),
                PaymentMethod.CARTAO_CREDITO, new BigDecimal("50.00")));

        assertEquals(new BigDecimal("50.00"), net.get(PaymentMethod.CARTAO_CREDITO));
        assertEquals(new BigDecimal("70.00"), net.get(PaymentMethod.DINHEIRO));
    }

    @Test
    void doacaoNaoEntraNoCaixa() {
        assertEquals(0, NetPayments.of(BigDecimal.ZERO, Map.of(PaymentMethod.DINHEIRO, new BigDecimal("10.00")))
                .get(PaymentMethod.DINHEIRO).signum());
    }
}
