package com.livraria.ecommerce.domain.port.out;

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
    CorporateBudget save(CorporateBudget budget);
}

