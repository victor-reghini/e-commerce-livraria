package com.livraria.ecommerce.infrastructure.adapters.out.payment;

import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentTransactionResult;

import java.time.LocalDate;
import java.util.UUID;

/** Pagamentos de mentira do modo simulado: PIX e boleto inventados, cartão sempre aprovado. Nada é cobrado. */
final class PagarmeSimulator {

    private PagarmeSimulator() {
    }

    static PaymentTransactionResult charge(OrderPayment payment, String customerName, String cardToken, LocalDate boletoDueDate) {
        String txId = "sim_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return switch (payment.getPaymentMethod()) {
            case PIX -> PaymentTransactionResult.pix(txId, payment.getAmount(),
                    "https://pagamento-simulado.invalid/" + txId + "/qrcode",
                    "PIX-SIMULADO-NAO-PAGAR-" + txId + "-" + customerName);
            case CREDIT_CARD -> creditCard(txId, payment, cardToken == null ? "" : cardToken.toLowerCase());
            default -> PaymentTransactionResult.boleto(txId, payment.getAmount(),
                    "BOLETO-SIMULADO-NAO-PAGAR-" + txId,
                    "https://pagamento-simulado.invalid/" + txId + "/boleto.pdf", boletoDueDate);
        };
    }

    private static PaymentTransactionResult creditCard(String txId, OrderPayment payment, String token) {
        String brand = token.contains("visa") ? "VISA" : token.contains("elo") ? "ELO" : "MASTERCARD";
        String lastFour = token.contains("visa") ? "1234" : token.contains("elo") ? "8888" : "4242";
        return PaymentTransactionResult.creditCard(txId, PaymentStatus.PAGO, payment.getAmount(),
                payment.getInstallments(), brand, lastFour);
    }
}
