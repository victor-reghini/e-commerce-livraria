package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudgetItem;
import com.livraria.ecommerce.domain.model.tenant.Tenant;
import com.livraria.ecommerce.domain.port.in.CorporateBudgetUseCase;
import com.livraria.ecommerce.domain.port.in.TenantUseCase;
import com.livraria.ecommerce.domain.port.out.EmailSenderPort;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.UUID;

/**
 * E-mails da venda a prazo. Fica fora das transações de negócio: um servidor de e-mail lento ou fora do ar não segura
 * nem desfaz a venda. O texto sempre volta para a tela, para ser copiado quando o e-mail não sai.
 */
@Service
public class BudgetMailService {

    private final CorporateBudgetUseCase budgetUseCase;
    private final TenantUseCase tenantUseCase;
    private final EmailSenderPort emailSender;

    public BudgetMailService(CorporateBudgetUseCase budgetUseCase, TenantUseCase tenantUseCase, EmailSenderPort emailSender) {
        this.budgetUseCase = budgetUseCase;
        this.tenantUseCase = tenantUseCase;
        this.emailSender = emailSender;
    }

    /** Envia o espelho do orçamento ao comprador. */
    public CorporateBudgetDto.EmailResponse sendMirror(UUID tenantId, UUID budgetId) {
        CorporateBudget budget = budgetUseCase.getBudget(tenantId, budgetId);
        String store = storeName(tenantId);
        String body = "Olá, " + budget.getContactName() + ".\n\n"
                + "Segue o orçamento preparado por " + store + ".\n\n"
                + mirror(budget)
                + "\nAtenciosamente,\n" + store + "\n";
        CorporateBudgetDto.EmailResponse response =
                send(store, budget.getContactEmail(), "Orçamento " + budget.getBudgetNumber() + " - " + store, body);
        if (response.sent()) {
            budgetUseCase.markMirrorSent(tenantId, budgetId);
        }
        return response;
    }

    private CorporateBudgetDto.EmailResponse send(String store, String to, String subject, String body) {
        EmailSenderPort.Result result = emailSender.send(store, to, subject, body);
        String message = result.sent()
                ? "E-mail enviado para " + to + "."
                : "O e-mail NÃO foi enviado. " + result.problem() + " Copie o texto e envie ao cliente.";
        return new CorporateBudgetDto.EmailResponse(result.sent(), to, message, subject, body);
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

    private String storeName(UUID tenantId) {
        Tenant tenant = tenantUseCase.getTenantById(tenantId);
        return tenant.getTradeName() != null && !tenant.getTradeName().isBlank() ? tenant.getTradeName() : tenant.getName();
    }

    private static String money(BigDecimal value) {
        // O NumberFormat usa espaço inseparável, que alguns leitores de e-mail mostram como símbolo
        return NumberFormat.getCurrencyInstance(Locale.of("pt", "BR")).format(value).replace('\u00A0', ' ');
    }
}
