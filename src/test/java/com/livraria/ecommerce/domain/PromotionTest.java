package com.livraria.ecommerce.domain;

import com.livraria.ecommerce.domain.model.catalog.Promotion;
import com.livraria.ecommerce.domain.model.catalog.Promotion.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Testes Unitários - Promotion (preço vigente no dia)")
class PromotionTest {

    private static final BigDecimal COVER = new BigDecimal("50.00");
    private static final BigDecimal PROMO = new BigDecimal("30.00");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    private static void check(Promotion promotion, LocalDate day, Status status, BigDecimal price) {
        assertThat(promotion.status(COVER, day)).isEqualTo(status);
        assertThat(promotion.effectivePrice(COVER, day)).isEqualByComparingTo(price);
    }

    @Test
    @DisplayName("Sem datas, como grava a versão anterior, a promoção não tem prazo")
    void withoutDatesIsAlwaysOn() {
        check(Promotion.withoutDeadline(PROMO), DAY, Status.EM_VIGOR, PROMO);
        check(Promotion.withoutDeadline(PROMO), DAY.plusYears(30), Status.EM_VIGOR, PROMO);
        check(Promotion.NONE, DAY, Status.SEM_PROMOCAO, COVER);
    }

    @Test
    @DisplayName("Vale do primeiro ao último dia, inclusive; fora disso vale o Preço de Capa")
    void appliesOnlyWithinPeriod() {
        Promotion promotion = new Promotion(PROMO, DAY, DAY.plusDays(2));
        check(promotion, DAY.minusDays(1), Status.AGENDADA, COVER);
        check(promotion, DAY, Status.EM_VIGOR, PROMO);
        check(promotion, DAY.plusDays(2), Status.EM_VIGOR, PROMO);
        check(promotion, DAY.plusDays(3), Status.ENCERRADA, COVER);
    }

    @Test
    @DisplayName("Preço Promocional que não é menor que o de Capa não é aplicado")
    void ignoresPromotionNotBelowCover() {
        check(Promotion.withoutDeadline(COVER), DAY, Status.SEM_EFEITO, COVER);
        check(Promotion.withoutDeadline(new BigDecimal("80.00")), DAY, Status.SEM_EFEITO, COVER);
        check(Promotion.withoutDeadline(BigDecimal.ZERO), DAY, Status.SEM_PROMOCAO, COVER);
    }

    @Test
    @DisplayName("O dia vira à meia-noite de Brasília, não à do servidor (UTC)")
    void dayTurnsAtBrasiliaMidnight() {
        assertThat(Promotion.dayOf(Instant.parse("2026-12-29T02:59:59Z"))).isEqualTo(DAY);
        assertThat(Promotion.dayOf(Instant.parse("2026-12-29T03:00:00Z"))).isEqualTo(DAY.plusDays(1));
    }
}
