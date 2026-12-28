package com.livraria.ecommerce.domain.model.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Preço Promocional de uma variação e, opcionalmente, o período em que ele vale.
 * É o único lugar que decide o preço vigente: loja, carrinho, checkout, PDV, orçamentos e kits perguntam aqui na hora
 * de usar o preço, por isso a promoção começa e termina sozinha, sem rotina agendada.
 *
 * @param startsOn primeiro dia da promoção; nulo = já começou
 * @param endsOn   último dia da promoção, incluído; nulo = sem prazo
 */
public record Promotion(BigDecimal price, LocalDate startsOn, LocalDate endsOn) {

    /** Os dias da promoção viram à meia-noite de Brasília, qualquer que seja o fuso do servidor. */
    private static final ZoneId STORE_ZONE = ZoneId.of("America/Sao_Paulo");

    public static final Promotion NONE = new Promotion(null, null, null);

    public enum Status {
        SEM_PROMOCAO,
        AGENDADA,
        EM_VIGOR,
        ENCERRADA,
        /** Preço Promocional maior ou igual ao de Capa (ex.: o Preço de Capa baixou depois): não é aplicado. */
        SEM_EFEITO
    }

    public static LocalDate today() {
        return LocalDate.now(STORE_ZONE);
    }

    public static LocalDate dayOf(Instant instant) {
        return LocalDate.ofInstant(instant, STORE_ZONE);
    }

    public static Promotion withoutDeadline(BigDecimal price) {
        return new Promotion(price, null, null);
    }

    public Status status(BigDecimal coverPrice, LocalDate day) {
        if (price == null || price.signum() <= 0) return Status.SEM_PROMOCAO;
        if (endsOn != null && day.isAfter(endsOn)) return Status.ENCERRADA;
        if (coverPrice == null || price.compareTo(coverPrice) >= 0) return Status.SEM_EFEITO;
        if (startsOn != null && day.isBefore(startsOn)) return Status.AGENDADA;
        return Status.EM_VIGOR;
    }

    /** Preço cobrado no dia: o promocional, se estiver em vigor, ou o de capa. */
    public BigDecimal effectivePrice(BigDecimal coverPrice, LocalDate day) {
        return status(coverPrice, day) == Status.EM_VIGOR ? price : coverPrice;
    }

    /** Preço promocional em vigor hoje, ou nulo. É o que se mostra a quem compra. */
    public BigDecimal activePrice(BigDecimal coverPrice) {
        return status(coverPrice, today()) == Status.EM_VIGOR ? price : null;
    }

    public boolean samePriceAs(BigDecimal other) {
        return price == null ? other == null : other != null && price.compareTo(other) == 0;
    }

    public boolean sameAs(Promotion other) {
        return samePriceAs(other.price)
                && Objects.equals(startsOn, other.startsOn)
                && Objects.equals(endsOn, other.endsOn);
    }
}
