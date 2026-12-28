package com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Foto de um fechamento do dia. Só os campos de reabertura mudam depois de gravada (garantido também no banco). */
@Entity
@Table(name = "fair_event_day_closings")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FairEventDayClosingJpaEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "closing_date", nullable = false, updatable = false)
    private LocalDate closingDate;

    @Column(nullable = false, updatable = false, length = 32)
    private String status;

    @Column(name = "sales_count", nullable = false, updatable = false)
    private int salesCount;

    @Column(name = "cancelled_count", nullable = false, updatable = false)
    private int cancelledCount;

    @Column(name = "expected_total", nullable = false, updatable = false, precision = 15, scale = 2)
    private BigDecimal expectedTotal;

    @Column(name = "counted_total", nullable = false, updatable = false, precision = 15, scale = 2)
    private BigDecimal countedTotal;

    @Column(name = "difference_total", nullable = false, updatable = false, precision = 15, scale = 2)
    private BigDecimal differenceTotal;

    @Column(name = "items_with_difference", nullable = false, updatable = false)
    private int itemsWithDifference;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payments_json", nullable = false, updatable = false, columnDefinition = "jsonb")
    private String paymentsJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "items_json", nullable = false, updatable = false, columnDefinition = "jsonb")
    private String itemsJson;

    @Column(updatable = false, length = 1000)
    private String justification;

    @Column(updatable = false, length = 1000)
    private String notes;

    @Column(name = "closed_by", nullable = false, updatable = false)
    private UUID closedBy;

    @Column(name = "closed_by_name", nullable = false, updatable = false)
    private String closedByName;

    @Column(name = "closed_at", nullable = false, updatable = false)
    private Instant closedAt;

    @Column(name = "reopened_by")
    private UUID reopenedBy;

    @Column(name = "reopened_by_name")
    private String reopenedByName;

    @Column(name = "reopened_at")
    private Instant reopenedAt;

    @Column(name = "reopen_reason", length = 1000)
    private String reopenReason;
}
