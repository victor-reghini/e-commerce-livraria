package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import com.livraria.ecommerce.domain.port.out.OrderNumberPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Component
public class OrderNumberPersistenceAdapter implements OrderNumberPort {

    // O dia vem do banco: as réplicas da API podem estar com relógios diferentes na virada
    private static final String NEXT = """
            INSERT INTO order_numbering AS n (tenant_id, prefix, day, last_number)
            VALUES (?, ?, (now() AT TIME ZONE 'America/Sao_Paulo')::date, 1)
            ON CONFLICT (tenant_id, prefix, day) DO UPDATE SET last_number = n.last_number + 1
            RETURNING to_char(day, 'YYYYMMDD') AS day, last_number
            """;

    private final JdbcTemplate jdbcTemplate;

    public OrderNumberPersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(UUID tenantId, String prefix) {
        // Cinco dígitos ou mais: os números antigos, sorteados, têm sempre quatro
        return jdbcTemplate.queryForObject(NEXT,
                (rs, row) -> "%s-%s-%05d".formatted(prefix, rs.getString("day"), rs.getLong("last_number")),
                tenantId, prefix);
    }
}
