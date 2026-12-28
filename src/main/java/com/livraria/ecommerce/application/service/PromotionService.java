package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.application.dto.catalog.PromotionDto;
import com.livraria.ecommerce.application.dto.catalog.PromotionDto.ImportAction;
import com.livraria.ecommerce.application.dto.catalog.SkuPromotionRow;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.ItemValidationException;
import com.livraria.ecommerce.domain.model.catalog.IsbnValidator;
import com.livraria.ecommerce.domain.model.catalog.Promotion;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.PromotionUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Central de Promoções: preço promocional de várias variações de uma vez, pela tabela ou por planilha.
 * A situação de cada variação vem de {@link Promotion}, a mesma regra da cobrança. Por isso a lista é filtrada aqui,
 * e não no SQL: repetir a regra na consulta abriria espaço para a tela e o caixa discordarem.
 */
@Service
public class PromotionService implements PromotionUseCase {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int MAX_IMPORT_ROWS = 10_000;

    private final SpringDataSkuRepository skuRepository;
    private final AuditUseCase auditUseCase;

    public PromotionService(SpringDataSkuRepository skuRepository, AuditUseCase auditUseCase) {
        this.skuRepository = skuRepository;
        this.auditUseCase = auditUseCase;
    }

    @Override
    @Transactional(readOnly = true)
    public PromotionDto.ItemPage list(UUID tenantId, PromotionDto.Filter filter, int page, int size) {
        LocalDate today = Promotion.today();
        List<SkuPromotionRow> rows = findRows(tenantId, filter);
        Map<Promotion.Status, Long> counts = new EnumMap<>(Promotion.Status.class);
        rows.forEach(row -> counts.merge(statusOf(row, today), 1L, Long::sum));

        List<SkuPromotionRow> filtered = withStatus(rows, filter.status(), today);
        int safeSize = Math.clamp(size, 1, 200);
        int safePage = Math.max(0, page);
        List<PromotionDto.Item> items = filtered.stream()
                .skip((long) safePage * safeSize)
                .limit(safeSize)
                .map(row -> toItem(row, today))
                .toList();
        return new PromotionDto.ItemPage(items, filtered.size(), safePage, safeSize, counts);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> listIds(UUID tenantId, PromotionDto.Filter filter) {
        return withStatus(findRows(tenantId, filter), filter.status(), Promotion.today()).stream()
                .map(SkuPromotionRow::skuId).toList();
    }

    @Override
    @Transactional
    public PromotionDto.UpdateResult update(UUID tenantId, List<PromotionDto.Change> changes) {
        LocalDate today = Promotion.today();
        Map<UUID, SkuPromotionRow> rows = skuRepository.findPromotionRows(tenantId).stream()
                .collect(Collectors.toMap(SkuPromotionRow::skuId, Function.identity()));
        Map<UUID, Promotion> resolved = new LinkedHashMap<>();
        Map<String, List<String>> errors = new LinkedHashMap<>();

        for (PromotionDto.Change change : changes) {
            SkuPromotionRow row = rows.get(change.skuId());
            String label = row != null ? row.title() + " (" + row.skuCode() + ")" : "Variação " + change.skuId();
            try {
                if (row == null) {
                    throw new BusinessException("não encontrada no catálogo.");
                }
                if (resolved.containsKey(row.skuId())) {
                    throw new BusinessException("aparece mais de uma vez no pedido.");
                }
                resolved.put(row.skuId(), resolve(row, change, today));
            } catch (BusinessException e) {
                errors.computeIfAbsent(change.skuId().toString(), id -> new ArrayList<>())
                        .add(label + ": " + e.getMessage());
            }
        }
        if (!errors.isEmpty()) {
            throw new ItemValidationException("Nada foi gravado: "
                    + (errors.size() == 1 ? "1 item tem erro." : errors.size() + " itens têm erro."), errors);
        }

        resolved.entrySet().removeIf(e -> e.getValue().sameAs(rows.get(e.getKey()).promotion()));
        resolved.forEach((skuId, promotion) -> skuRepository.updatePromotion(
                tenantId, skuId, promotion.price(), promotion.startsOn(), promotion.endsOn()));
        resolved.forEach((skuId, promotion) -> audit(rows.get(skuId), promotion));
        return new PromotionDto.UpdateResult(resolved.size(), changes.size() - resolved.size());
    }

    @Override
    @Transactional(readOnly = true)
    public PromotionDto.ExportFile export(UUID tenantId, PromotionDto.Filter filter, String format) {
        List<SkuPromotionRow> rows = withStatus(findRows(tenantId, filter), filter.status(), Promotion.today());
        return PromotionSpreadsheet.write(rows, format);
    }

    @Override
    @Transactional(readOnly = true)
    public PromotionDto.ImportPreview previewImport(UUID tenantId, InputStream file, String fileName) {
        List<PromotionSpreadsheet.Line> lines = PromotionSpreadsheet.read(file, fileName);
        if (lines.isEmpty()) {
            throw new BusinessException("A planilha não tem nenhuma linha preenchida.");
        }
        if (lines.size() > MAX_IMPORT_ROWS) {
            throw new BusinessException("A planilha tem " + lines.size() + " linhas. O limite é de "
                    + MAX_IMPORT_ROWS + " por vez: divida em arquivos menores.");
        }

        LocalDate today = Promotion.today();
        SkuLookup lookup = new SkuLookup(skuRepository.findPromotionRows(tenantId));
        Map<UUID, Integer> lineBySku = new HashMap<>();
        List<PromotionDto.ImportRow> rows = lines.stream()
                .map(line -> previewLine(line, lookup, lineBySku, today)).toList();

        int errors = (int) rows.stream().filter(r -> r.error() != null).count();
        int unchanged = (int) rows.stream()
                .filter(r -> r.error() == null && r.action() == ImportAction.SEM_MUDANCA).count();
        return new PromotionDto.ImportPreview(rows.size(), rows.size() - errors - unchanged, unchanged, errors, rows);
    }

    private PromotionDto.ImportRow previewLine(PromotionSpreadsheet.Line line, SkuLookup lookup,
                                               Map<UUID, Integer> lineBySku, LocalDate today) {
        SkuPromotionRow row = null;
        try {
            row = lookup.find(line.code(), line.isbn());
            Integer previousLine = lineBySku.putIfAbsent(row.skuId(), line.number());
            if (previousLine != null) {
                throw new BusinessException("Repetida: a linha " + previousLine + " já trata desta variação.");
            }
            BigDecimal price = PromotionSpreadsheet.parseMoney("Preço Promocional", line.promotionalPrice());
            LocalDate startsOn = PromotionSpreadsheet.parseDate("Início", line.startsOn());
            LocalDate endsOn = PromotionSpreadsheet.parseDate("Fim", line.endsOn());
            Promotion current = row.promotion();
            Promotion next = resolve(row, new PromotionDto.Change(row.skuId(), price, null, startsOn, endsOn), today);
            ImportAction action = next.sameAs(current) ? ImportAction.SEM_MUDANCA
                    : next.price() == null ? ImportAction.ENCERRAR : ImportAction.DEFINIR;
            return importRow(line, row, next, action, coverPriceWarning(line, row), null);
        } catch (BusinessException e) {
            return importRow(line, row, Promotion.NONE, null, null, e.getMessage());
        }
    }

    private static PromotionDto.ImportRow importRow(PromotionSpreadsheet.Line line, SkuPromotionRow row, Promotion next,
                                                    ImportAction action, String warning, String error) {
        String code = line.code() != null ? line.code() : line.isbn();
        return new PromotionDto.ImportRow(
                line.number(),
                row != null ? row.skuId() : null,
                row != null ? row.skuCode() : code,
                row != null ? row.title() : line.title(),
                row != null ? row.price() : null,
                row != null ? row.promotionalPrice() : null,
                row != null ? row.startsOn() : null,
                row != null ? row.endsOn() : null,
                next.price(), next.startsOn(), next.endsOn(),
                action, warning, error);
    }

    /** Alterar o Preço de Capa na planilha não tem efeito aqui; melhor avisar do que deixar o dono achar que mudou. */
    private static String coverPriceWarning(PromotionSpreadsheet.Line line, SkuPromotionRow row) {
        try {
            BigDecimal informed = PromotionSpreadsheet.parseMoney("Preço de Capa", line.price());
            return informed == null || informed.compareTo(row.price()) == 0 ? null
                    : "O Preço de Capa da planilha é diferente e não será alterado. Vale o do Catálogo: "
                            + PromotionSpreadsheet.formatMoney(row.price()) + ".";
        } catch (BusinessException e) {
            return "Preço de Capa ilegível na planilha. Vale o do Catálogo: "
                    + PromotionSpreadsheet.formatMoney(row.price()) + ".";
        }
    }

    /** Confere o pedido e devolve a promoção que ficará gravada. O que não muda não é conferido de novo. */
    private static Promotion resolve(SkuPromotionRow row, PromotionDto.Change change, LocalDate today) {
        BigDecimal cover = row.price();
        BigDecimal percentage = change.discountPercentage();
        BigDecimal price = change.promotionalPrice();
        LocalDate startsOn = change.startsOn();
        LocalDate endsOn = change.endsOn();

        if (price == null && percentage == null) {
            if (startsOn != null || endsOn != null) {
                throw new BusinessException("Há datas sem Preço Promocional. Informe o preço ou apague as datas.");
            }
            return Promotion.NONE;
        }
        if (price != null && percentage != null) {
            throw new BusinessException("Informe o Preço Promocional ou o desconto, não os dois.");
        }
        if (percentage != null) {
            if (percentage.signum() <= 0 || percentage.compareTo(HUNDRED) >= 0) {
                throw new BusinessException("O desconto precisa ser maior que 0% e menor que 100%.");
            }
            price = cover.multiply(HUNDRED.subtract(percentage)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        }

        Promotion next = new Promotion(price, startsOn, endsOn);
        if (next.sameAs(row.promotion())) {
            return row.promotion();
        }
        if (cover.signum() <= 0) {
            throw new BusinessException("O Preço de Capa é zero; não há o que descontar.");
        }
        if (price.signum() <= 0) {
            throw new BusinessException("O Preço Promocional precisa ser maior que zero.");
        }
        if (price.stripTrailingZeros().scale() > 2) {
            throw new BusinessException("Use no máximo duas casas decimais no Preço Promocional.");
        }
        if (price.compareTo(cover) >= 0) {
            throw new BusinessException("O Preço Promocional (" + PromotionSpreadsheet.formatMoney(price)
                    + ") precisa ser menor que o Preço de Capa (" + PromotionSpreadsheet.formatMoney(cover) + ").");
        }
        if (startsOn != null && endsOn != null && endsOn.isBefore(startsOn)) {
            throw new BusinessException("O fim da promoção vem antes do início.");
        }
        if (endsOn != null && endsOn.isBefore(today)) {
            throw new BusinessException("O fim da promoção (" + PromotionSpreadsheet.formatDate(endsOn) + ") já passou.");
        }
        return new Promotion(price.setScale(2, RoundingMode.UNNECESSARY), startsOn, endsOn);
    }

    private List<SkuPromotionRow> findRows(UUID tenantId, PromotionDto.Filter filter) {
        String text = searchable(filter.query());
        String digits = IsbnValidator.clean(filter.query());
        return skuRepository.findPromotionRows(tenantId).stream()
                .filter(row -> filter.categoryId() == null || filter.categoryId().equals(row.categoryId()))
                .filter(row -> filter.publisherId() == null || filter.publisherId().equals(row.publisherId()))
                .filter(row -> text.isEmpty()
                        || searchable(row.title()).contains(text)
                        || searchable(row.skuCode()).contains(text)
                        || contains(row.isbn(), digits)
                        || contains(row.barcode(), digits))
                .toList();
    }

    private static boolean contains(String value, String part) {
        return value != null && part != null && !part.isBlank() && value.contains(part);
    }

    private static String searchable(String text) {
        return text == null ? "" : Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private static List<SkuPromotionRow> withStatus(List<SkuPromotionRow> rows, Promotion.Status status, LocalDate today) {
        return status == null ? rows : rows.stream().filter(row -> statusOf(row, today) == status).toList();
    }

    private static Promotion.Status statusOf(SkuPromotionRow row, LocalDate today) {
        return row.promotion().status(row.price(), today);
    }

    private static PromotionDto.Item toItem(SkuPromotionRow row, LocalDate today) {
        Promotion.Status status = statusOf(row, today);
        boolean hasDiscount = status != Promotion.Status.SEM_PROMOCAO && row.price().signum() > 0
                && row.promotionalPrice().compareTo(row.price()) < 0;
        BigDecimal discount = hasDiscount
                ? HUNDRED.subtract(row.promotionalPrice().multiply(HUNDRED).divide(row.price(), 1, RoundingMode.HALF_UP))
                : null;
        return new PromotionDto.Item(
                row.skuId(), row.productId(), row.title(), row.skuCode(), row.isbn(), row.bindingType(), row.volume(),
                row.categoryName(), row.publisherName(), row.price(), row.promotionalPrice(), discount,
                row.startsOn(), row.endsOn(), status, row.skuActive() && row.productActive());
    }

    private void audit(SkuPromotionRow row, Promotion next) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("origin", "CENTRAL_DE_PROMOCOES");
        details.put("skuCode", row.skuCode());
        details.put("isbn", row.isbn());
        details.put("price", row.price());
        details.put("oldPromotionalPrice", row.promotionalPrice());
        details.put("newPromotionalPrice", next.price());
        details.put("oldStartsOn", row.startsOn());
        details.put("newStartsOn", next.startsOn());
        details.put("oldEndsOn", row.endsOn());
        details.put("newEndsOn", next.endsOn());
        auditUseCase.recordEvent("PRICE_UPDATE", "SKU", row.skuId().toString(), details);
    }

    /** Acha a variação da linha pelo código ou, na falta dele, pelo ISBN ou código de barras. */
    private static final class SkuLookup {
        private final Map<String, Set<SkuPromotionRow>> byCode = new HashMap<>();
        private final Map<String, Set<SkuPromotionRow>> byIsbn = new HashMap<>();

        SkuLookup(List<SkuPromotionRow> rows) {
            for (SkuPromotionRow row : rows) {
                add(byCode, row.skuCode().trim().toUpperCase(Locale.ROOT), row);
                add(byIsbn, IsbnValidator.clean(row.isbn()), row);
                add(byIsbn, IsbnValidator.clean(row.barcode()), row);
            }
        }

        private static void add(Map<String, Set<SkuPromotionRow>> index, String key, SkuPromotionRow row) {
            if (key != null && !key.isBlank()) {
                index.computeIfAbsent(key, k -> new HashSet<>()).add(row);
            }
        }

        SkuPromotionRow find(String code, String isbn) {
            if (code == null && isbn == null) {
                throw new BusinessException("Informe o Código ou o ISBN.");
            }
            Set<SkuPromotionRow> found = Set.of();
            if (code != null) {
                found = byCode.getOrDefault(code.toUpperCase(Locale.ROOT), Set.of());
                // Planilha só com ISBN, digitado na coluna do código
                if (found.isEmpty()) found = byIsbn.getOrDefault(IsbnValidator.clean(code), Set.of());
            } else {
                found = byIsbn.getOrDefault(IsbnValidator.clean(isbn), Set.of());
            }
            if (found.isEmpty()) {
                throw new BusinessException("Nenhuma variação no Catálogo com " + (code != null ? "o código " + code : "o ISBN " + isbn) + ".");
            }
            if (found.size() > 1) {
                throw new BusinessException("Há mais de uma variação com este ISBN. Informe o Código.");
            }
            return found.iterator().next();
        }
    }
}
