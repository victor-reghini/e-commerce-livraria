package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.StockItemJpaEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;

import java.util.Collection;
import java.util.UUID;

class StockItemLockingImpl implements StockItemLocking {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void lockForUpdate(UUID tenantId, Collection<UUID> companyIds, Collection<UUID> skuIds) {
        if (companyIds.isEmpty() || skuIds.isEmpty()) {
            return;
        }
        // Sempre na mesma ordem: duas vendas com os mesmos livros em ordem trocada não travam uma à outra
        entityManager.createQuery("""
                        SELECT s FROM StockItemJpaEntity s
                        WHERE s.tenantId = :tenantId AND s.companyId IN :companyIds AND s.skuId IN :skuIds
                        ORDER BY s.companyId, s.skuId""", StockItemJpaEntity.class)
                .setParameter("tenantId", tenantId)
                .setParameter("companyIds", companyIds)
                .setParameter("skuIds", skuIds)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList()
                .forEach(entityManager::refresh); // o Hibernate não atualiza o que já tinha lido antes da espera
    }
}
