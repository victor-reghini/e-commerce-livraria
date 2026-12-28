package com.livraria.ecommerce.domain.port.out;

import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.fiscal.FiscalInvoice;
import com.livraria.ecommerce.domain.model.fiscal.FiscalModel;
import com.livraria.ecommerce.domain.model.fiscal.FiscalStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FiscalRepositoryPort {

    FiscalInvoice save(FiscalInvoice invoice);

    Optional<FiscalInvoice> findById(UUID id);

    Optional<FiscalInvoice> findByAccessKey(String accessKey);

    /** A nota mais recente do pedido. */
    Optional<FiscalInvoice> findByOrderId(UUID orderId);

    Optional<FiscalInvoice> findBySaleId(UUID saleId);

    /** Nota ativa (não cancelada) de cada pedido. */
    List<FiscalInvoice> findActiveByOrderIds(UUID tenantId, Collection<UUID> orderIds);

    long getNextInvoiceNumber(UUID tenantId, UUID companyId, String model, int series);

    List<FiscalInvoice> findAllByTenant(UUID tenantId, int page, int size);

    List<FiscalInvoice> findAllByCompanies(UUID tenantId, Collection<UUID> companyIds, int page, int size);

    /**
     * Notas do período, da mais nova para a mais antiga.
     *
     * @param model      nulo = todos
     * @param status     nulo = todas
     * @param companyIds filiais permitidas; nulo = todas
     */
    HistoryPage<FiscalInvoice, FiscalStatus> search(UUID tenantId, DateRange period, FiscalModel model, FiscalStatus status,
                                                    Collection<UUID> companyIds, PageSlice slice);
}
