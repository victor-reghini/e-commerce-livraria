package com.livraria.ecommerce.domain.port.out;

import com.livraria.ecommerce.domain.model.pos.CashShift;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CashShiftRepositoryPort {
    CashShift save(CashShift shift);
    Optional<CashShift> findById(UUID id);
    /**
     * Reserva o turno até o fim da transação, para que venda, sangria, cancelamento e fechamento não se atropelem.
     * Chame antes de ler o turno. {@code false} se ele não está aberto.
     */
    boolean lockIfOpen(UUID tenantId, UUID shiftId);
    Optional<CashShift> findCurrentOpenShift(UUID tenantId, UUID companyId, UUID cashierId);
    List<CashShift> findAllByCompanyId(UUID tenantId, UUID companyId, int page, int size);
}

