package com.livraria.ecommerce.infrastructure.adapters.out.email;

import com.livraria.ecommerce.domain.port.out.EmailSenderPort;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.io.UnsupportedEncodingException;

/** Envio por SMTP (MAIL_HOST e MAIL_FROM). Sem essa configuração nada é enviado e o motivo volta para a tela. */
@Component
public class SmtpEmailSender implements EmailSenderPort {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);

    private final ObjectProvider<JavaMailSender> mailSender;
    private final String host;
    private final String from;

    public SmtpEmailSender(ObjectProvider<JavaMailSender> mailSender,
                           @Value("${spring.mail.host:}") String host,
                           @Value("${app.mail.from:}") String from) {
        this.mailSender = mailSender;
        this.host = host;
        this.from = from;
    }

    @Override
    public Result send(String fromName, String to, String subject, String body) {
        JavaMailSender sender = host.isBlank() || from.isBlank() ? null : mailSender.getIfAvailable();
        if (sender == null) {
            return new Result(false, "O envio de e-mail ainda não foi configurado nesta loja.");
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, "UTF-8");
            helper.setValidateAddresses(true);
            helper.setFrom(from, fromName);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(body);
            sender.send(message);
            return new Result(true, null);
        } catch (MessagingException | UnsupportedEncodingException | MailException e) {
            log.error("E-mail \"{}\" não saiu: {}", subject, e.getMessage());
            return new Result(false, "O servidor de e-mail não aceitou a mensagem.");
        }
    }
}
