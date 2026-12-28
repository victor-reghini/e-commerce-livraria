package com.livraria.ecommerce.domain.port.out;

import java.util.UUID;

public interface OrderNumberPort {

    /**
     * Próximo número da loja no dia, como {@code PED-20261228-00001}. Faz parte da transação em curso: se ela for
     * desfeita, o número volta a ficar livre; até ela terminar, outro pedido da loja com o mesmo prefixo espera.
     */
    String next(UUID tenantId, String prefix);
}
