package com.livraria.ecommerce.domain.port.in;

import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.BudgetStatus;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice;
import com.livraria.ecommerce.domain.model.ecommerce.Order;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface CorporateBudgetUseCase {

    CorporateBudget createBudget(UUID tenantId, CorporateBudgetDto.CreateBudgetRequest request);

    CorporateBudget getBudget(UUID tenantId, UUID budgetId);

    List<CorporateBudget> listBudgets(UUID tenantId, int page, int size);

    /** Orçamentos das filiais do usuário no período. Texto e situação nulos trazem todos. */
    HistoryPage<CorporateBudget, BudgetStatus> searchBudgets(UUID tenantId, DateRange period, String text, BudgetStatus status,
                                                             PageSlice slice);

    /** Boletos a prazo em aberto do CPF/CNPJ (trava de inadimplência). */
    List<OpenInvoice> findOpenInvoices(UUID tenantId, String document);

    /** Liberação excepcional: este orçamento segue mesmo com boleto anterior em aberto. */
    CorporateBudget releaseLock(UUID tenantId, UUID budgetId, UUID releasedBy, String reason);

    /** Deixa o orçamento aguardando o comprador e devolve o token do link (a única vez em que ele existe em claro). */
    String issueApprovalToken(UUID tenantId, UUID budgetId);

    /** Orçamento do link, se o token existe, está no prazo e ainda não foi usado. */
    CorporateBudget findByApprovalToken(UUID tenantId, String token);

    /** Aprovação pelo comprador, sujeita à trava de inadimplência. O link só se gasta quando a resposta é aceita. */
    CorporateBudget approveByBuyer(UUID tenantId, String token, String buyerName);

    CorporateBudget rejectByBuyer(UUID tenantId, String token, String buyerName, String reason);

    /** Registra que o espelho saiu por e-mail. */
    CorporateBudget markMirrorSent(UUID tenantId, UUID budgetId);

    CorporateBudget submitForApproval(UUID tenantId, UUID budgetId);

    /**
     * Aprova o orçamento aplicando a Trava de Inadimplência automática.
     */
    CorporateBudget approveBudget(UUID tenantId, UUID budgetId);

    CorporateBudget rejectBudget(UUID tenantId, UUID budgetId, String reason);

    /**
     * Converte o orçamento aprovado em um pedido faturado a prazo (ex.: 30 dias),
     * debitando o estoque e gerando o boleto faturado.
     */
    Order invoiceBudget(UUID tenantId, UUID budgetId);

    Order invoiceBudget(UUID tenantId, UUID budgetId, Integer dueDays, LocalDate dueDate);
}

