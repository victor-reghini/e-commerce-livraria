package com.livraria.ecommerce.domain.model.pos;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

public final class NetPayments {

    private NetPayments() {}

    /** Quanto ficou na loja por forma de pagamento. O troco sai do dinheiro; por isso ele é o último a ser considerado. */
    public static Map<PaymentMethod, BigDecimal> of(BigDecimal saleTotal, Map<PaymentMethod, BigDecimal> paid) {
        Map<PaymentMethod, BigDecimal> net = new EnumMap<>(PaymentMethod.class);
        BigDecimal remaining = saleTotal.max(BigDecimal.ZERO);
        for (PaymentMethod method : PaymentMethod.values()) {
            if (method != PaymentMethod.DINHEIRO && paid.containsKey(method)) {
                BigDecimal amount = paid.get(method).min(remaining);
                net.put(method, amount);
                remaining = remaining.subtract(amount);
            }
        }
        if (paid.containsKey(PaymentMethod.DINHEIRO)) {
            net.put(PaymentMethod.DINHEIRO, paid.get(PaymentMethod.DINHEIRO).min(remaining));
        }
        return net;
    }
}
