package com.livraria.ecommerce.domain.port.out;

import com.livraria.ecommerce.domain.model.ecommerce.ChargeCancellation;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentMode;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentTransactionResult;

import java.util.Optional;
import java.util.UUID;

/** Cobrança pelo Pagar.me. Exceto {@link #mode} e {@link #validate}, tudo aqui faz chamada HTTP. */
public interface PagarmeGatewayPort {

    PaymentMode mode(UUID tenantId);

    /** Recusa (BusinessException) o que o gateway não aceitaria, sem chamá-lo: use antes de gravar o pedido. */
    void validate(Order order, OrderPayment payment, String cardToken);

    /**
     * Cobra. O id do pagamento é a chave de idempotência: repetir com o mesmo pagamento nunca cobra duas vezes.
     * Recusa volta como RECUSADO; se não deu para saber o que aconteceu, volta PENDENTE e sem id do gateway
     * ({@link PaymentTransactionResult#isUnconfirmed()}).
     */
    PaymentTransactionResult charge(Order order, OrderPayment payment, String cardToken);

    /** Procura no gateway a cobrança deste pagamento. Vazio: ela não existe. BusinessException: não deu para consultar. */
    Optional<PaymentTransactionResult> find(Order order, OrderPayment payment);

    /** Cancela a cobrança ou, se já foi paga, devolve o valor inteiro. Pode ser repetido. BusinessException se não der. */
    ChargeCancellation cancelCharge(UUID tenantId, String chargeId);
}
