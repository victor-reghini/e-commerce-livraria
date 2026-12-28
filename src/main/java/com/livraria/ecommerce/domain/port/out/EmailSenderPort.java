package com.livraria.ecommerce.domain.port.out;

public interface EmailSenderPort {

    /** Envia um e-mail de texto simples. Nunca lança: a falha volta no resultado, com o motivo. */
    Result send(String fromName, String to, String subject, String body);

    /** @param problem motivo de não ter saído; nulo quando o servidor de e-mail aceitou a mensagem */
    record Result(boolean sent, String problem) {}
}
