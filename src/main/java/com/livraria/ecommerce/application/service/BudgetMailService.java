package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.domain.model.ecommerce.DonationRequest;
import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.domain.model.ecommerce.BudgetStatus;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudgetItem;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.CorporateBudgetUseCase;
import com.livraria.ecommerce.domain.port.in.TenantUseCase;
import com.livraria.ecommerce.domain.port.out.EmailSenderPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * E-mails da venda a prazo e das doações. Fica fora das transações de negócio: um servidor de e-mail lento ou fora do ar não segura
 * nem desfaz a venda. O texto sempre volta para a tela, para ser copiado quando o e-mail não sai.
 */
@Service
public class BudgetMailService {

    private final CorporateBudgetUseCase budgetUseCase;
    private final TenantUseCase tenantUseCase;
    private final EmailSenderPort emailSender;
    private final AuditUseCase auditUseCase;
    private final String publicUrl;

    /** O endereço do site é o STORE_PUBLIC_URL ou, sem ele, a primeira origem liberada no CORS, que já é o site. */
    public BudgetMailService(CorporateBudgetUseCase budgetUseCase, TenantUseCase tenantUseCase, EmailSenderPort emailSender,
                             AuditUseCase auditUseCase,
                             @Value("${app.store.public-url:}") String publicUrl,
                             @Value("${app.security.cors.allowed-origins:}") String corsOrigins) {
        this.budgetUseCase = budgetUseCase;
        this.tenantUseCase = tenantUseCase;
        this.emailSender = emailSender;
        this.auditUseCase = auditUseCase;
        this.publicUrl = (publicUrl.isBlank() ? corsOrigins.split(",")[0] : publicUrl).trim().replaceAll("/+$", "");
    }

    /** Envia o espelho ao comprador, com o link de aprovação se o orçamento ainda não foi respondido. */
    public CorporateBudgetDto.EmailResponse sendMirror(UUID tenantId, UUID budgetId) {
        CorporateBudget budget = budgetUseCase.getBudget(tenantId, budgetId);
        String store = storeName(tenantId);
        String link = budget.getStatus() == BudgetStatus.RASCUNHO || budget.getStatus() == BudgetStatus.AGUARDANDO_APROVACAO
                // O token vai depois do #, que o navegador não envia a servidor nenhum (não fica em logs)
                ? publicUrl + "/orcamento?loja=" + tenantId + "#" + budgetUseCase.issueApprovalToken(tenantId, budgetId)
                : null;
        String body = "Olá, " + budget.getContactName() + ".\n\n"
                + "Segue o orçamento preparado por " + store + ".\n\n"
                + mirror(budget)
                + (link == null ? "" : "\nPara aprovar ou recusar, abra o link abaixo (vale por 15 dias e só pode ser usado uma vez):\n"
                        + link + "\n")
                + "\nAtenciosamente,\n" + store + "\n";
        CorporateBudgetDto.EmailResponse response =
                send(store, budget.getContactEmail(), "Orçamento " + budget.getBudgetNumber() + " - " + store, body, link);
        if (response.sent()) {
            budgetUseCase.markMirrorSent(tenantId, budgetId);
        }
        return response;
    }

    /** Envia ao cliente o boleto de uma venda a prazo ainda não quitada; nulo se não há boleto a enviar. */
    public CorporateBudgetDto.EmailResponse sendBoleto(UUID tenantId, Order order) {
        OrderPayment boleto = !order.hasOpenTermInvoice() ? null : order.getPayments().stream()
                .filter(p -> p.getPaymentMethod() == EcommercePaymentMethod.FATURAMENTO_A_PRAZO
                        && p.getStatus() == PaymentStatus.PENDENTE)
                .findFirst().orElse(null);
        if (boleto == null) {
            return null;
        }
        String store = storeName(tenantId);
        StringBuilder body = new StringBuilder("Olá, " + order.getCustomerName() + ".\n\n");
        if (order.getTrackingCode() != null) {
            body.append("O pedido ").append(order.getOrderNumber()).append(" foi enviado. Rastreio: ").append(order.getTrackingCode());
            if (order.getTrackingUrl() != null && !order.getTrackingUrl().isBlank()) {
                body.append(" (").append(order.getTrackingUrl()).append(')');
            }
            body.append("\n\n");
        }
        body.append("BOLETO DO PEDIDO ").append(order.getOrderNumber()).append('\n');
        appendBoleto(body, boleto);
        body.append("\nNovos pedidos dependem da quitação deste boleto.\n\nAtenciosamente,\n").append(store).append('\n');

        CorporateBudgetDto.EmailResponse response = send(store, order.getCustomerEmail(),
                "Boleto do pedido " + order.getOrderNumber() + " - " + store, body.toString(), null);
        auditUseCase.recordEvent("ORDER_BOLETO_EMAIL", "ORDER", order.getId().toString(),
                Map.of("orderNumber", order.getOrderNumber(), "email", order.getCustomerEmail(), "sent", response.sent()));
        return response;
    }

    /** Conta ao cliente o que a loja decidiu sobre a doação. O pedido é nulo quando ela foi recusada. */
    public CorporateBudgetDto.EmailResponse sendDonationAnswer(UUID tenantId, DonationRequest donation, Order order) {
        String store = storeName(tenantId);
        StringBuilder body = new StringBuilder("Olá, " + donation.customerName() + ".\n\n");
        String book = donation.quantity() + " x " + donation.productTitle();
        if (order == null) {
            body.append("Não foi possível atender a sua solicitação de doação (").append(book).append(").\nMotivo: ")
                    .append(donation.rejectionReason()).append('\n');
        } else {
            body.append("A sua solicitação de doação foi aprovada: ").append(book).append(".\nPedido: ")
                    .append(order.getOrderNumber()).append("\n\n");
            OrderPayment freight = order.getPayments().stream()
                    .filter(p -> p.getStatus() == PaymentStatus.PENDENTE).findFirst().orElse(null);
            if (donation.digital()) {
                body.append("O arquivo já está liberado em Minha Conta: ").append(publicUrl).append("/store/account\n");
            } else if (freight == null) {
                body.append("Não há frete a pagar. A loja já vai preparar o seu livro.\n");
            } else {
                body.append("O livro é gratuito. O envio depende do pagamento do frete:\n");
                appendBoleto(body, freight);
            }
        }
        body.append("\nAtenciosamente,\n").append(store).append('\n');
        return send(store, donation.customerEmail(), "Solicitação de doação - " + store, body.toString(), null);
    }

    private static void appendBoleto(StringBuilder body, OrderPayment boleto) {
        body.append("Valor: ").append(money(boleto.getAmount())).append('\n');
        if (boleto.getBoletoDueDate() != null) {
            body.append("Vencimento: ").append(boleto.getBoletoDueDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))).append('\n');
        }
        if (boleto.getBoletoBarcode() != null) {
            body.append("Linha digitável: ").append(boleto.getBoletoBarcode()).append('\n');
        }
        if (boleto.getBoletoUrl() != null) {
            body.append("Boleto: ").append(boleto.getBoletoUrl()).append('\n');
        }
    }

    private CorporateBudgetDto.EmailResponse send(String store, String to, String subject, String body, String link) {
        EmailSenderPort.Result result = emailSender.send(store, to, subject, body);
        String message = result.sent()
                ? "E-mail enviado para " + to + "."
                : "O e-mail NÃO foi enviado. " + result.problem() + " Copie o texto e envie ao cliente.";
        return new CorporateBudgetDto.EmailResponse(result.sent(), to, message, subject, body, link);
    }

    private String mirror(CorporateBudget budget) {
        StringBuilder text = new StringBuilder("ORÇAMENTO " + budget.getBudgetNumber() + "\n"
                + "Cliente: " + budget.getCorporateName() + "\n\n");
        for (CorporateBudgetItem item : budget.getItems()) {
            text.append("- ").append(item.getQuantity()).append(" x ").append(item.getProductTitle())
                    .append(" (").append(item.getSkuCode()).append("): ").append(money(item.getUnitPrice())).append(" cada");
            if (item.getDiscount().signum() > 0) {
                text.append(", desconto de ").append(money(item.getDiscount()));
            }
            text.append(" = ").append(money(item.getTotal())).append('\n');
        }
        text.append("\nSubtotal: ").append(money(budget.getSubtotal())).append('\n');
        if (budget.getDiscount().signum() > 0) {
            text.append("Desconto: ").append(money(budget.getDiscount())).append('\n');
        }
        text.append("Frete: ").append(money(budget.getShippingAmount())).append('\n')
                .append("TOTAL: ").append(money(budget.getTotalAmount())).append('\n')
                .append("Pagamento: boleto com prazo de ").append(budget.getPaymentTermsDays()).append(" dias\n");
        if (budget.getShippingAddress() != null) {
            text.append("Entrega: ").append(budget.getShippingAddress().formatted()).append('\n');
        }
        return text.toString();
    }

    public String storeName(UUID tenantId) {
        Tenant tenant = tenantUseCase.getTenantById(tenantId);
        return tenant.getTradeName() != null && !tenant.getTradeName().isBlank() ? tenant.getTradeName() : tenant.getName();
    }

    private static String money(BigDecimal value) {
        // O NumberFormat usa espaço inseparável, que alguns leitores de e-mail mostram como símbolo
        return NumberFormat.getCurrencyInstance(Locale.of("pt", "BR")).format(value).replace('\u00A0', ' ');
    }
}
