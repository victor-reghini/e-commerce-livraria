package com.livraria.ecommerce.domain.port.out;

import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.BudgetStatus;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CorporateBudgetRepositoryPort {
    Optional<CorporateBudget> findById(UUID id);

    /** Como {@link #findById}, travando o orçamento até o fim da transação em curso. */
    Optional<CorporateBudget> findByIdForUpdate(UUID id);
    /** Orçamento dono do link enviado ao comprador, travado até o fim da transação em curso. */
    Optional<CorporateBudget> findByApprovalTokenHashForUpdate(UUID tenantId, String tokenHash);

    Optional<CorporateBudget> findByTenantIdAndBudgetNumber(UUID tenantId, String budgetNumber);
    List<CorporateBudget> findAllByTenantId(UUID tenantId, int page, int size);

    /** Só os orçamentos das filiais informadas (os antigos, sem filial, entram se includeUnassigned). */
    List<CorporateBudget> findAllByCompanies(UUID tenantId, Collection<UUID> companyIds, boolean includeUnassigned, int page, int size);
    List<CorporateBudget> findAllByTenantIdAndCnpj(UUID tenantId, String cnpj);
    List<CorporateBudget> findAllByIds(UUID tenantId, Collection<UUID> ids);

    /**
     * Orçamentos do período, do mais novo para o mais antigo.
     *
     * @param text       número, razão social ou CPF/CNPJ; nulo = todos
     * @param status     nulo = todos
     * @param companyIds filiais permitidas; nulo = todas
     */
    HistoryPage<CorporateBudget, BudgetStatus> search(UUID tenantId, DateRange period, String text, BudgetStatus status,
                                                      Collection<UUID> companyIds, boolean includeUnassigned, PageSlice slice);
    CorporateBudget save(CorporateBudget budget);
}

