package com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository;

import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.FairEventJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SpringDataFairEventRepository extends JpaRepository<FairEventJpaEntity, UUID> {
    List<FairEventJpaEntity> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<FairEventJpaEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    Optional<FairEventJpaEntity> findByTenantIdAndCompanyId(UUID tenantId, UUID companyId);

    /** Consulta o banco, e não o evento já carregado: depois de uma trava, vale o status de quem terminou antes. */
    boolean existsByIdAndStatus(UUID id, String status);

    /** Trava compartilhada: várias vendas ao mesmo tempo, mas nenhuma durante um fechamento do dia. Vazio se a filial não é evento. */
    @Query(value = "SELECT id FROM fair_events WHERE tenant_id = :tenantId AND company_id = :companyId FOR SHARE", nativeQuery = true)
    Optional<UUID> lockForSale(@Param("tenantId") UUID tenantId, @Param("companyId") UUID companyId);

    /**
     * Trava compartilhada: para mexer em estoque, vendas ou lançamentos do evento. Convive com as vendas, mas não com a finalização.
     * Quem vai gravar a própria linha do evento usa {@link #lockForClosing}: subir de compartilhada para exclusiva daria deadlock.
     */
    @Query(value = "SELECT id FROM fair_events WHERE tenant_id = :tenantId AND id = :eventId FOR SHARE", nativeQuery = true)
    Optional<UUID> lockForChange(@Param("tenantId") UUID tenantId, @Param("eventId") UUID eventId);

    /** Trava exclusiva: espera as vendas em andamento terminarem e segura as próximas até o fim da transação. */
    @Query(value = "SELECT id FROM fair_events WHERE tenant_id = :tenantId AND id = :eventId FOR UPDATE", nativeQuery = true)
    Optional<UUID> lockForClosing(@Param("tenantId") UUID tenantId, @Param("eventId") UUID eventId);
}
