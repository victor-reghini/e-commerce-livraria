package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.dto.catalog.PromotionDto;
import com.livraria.ecommerce.application.dto.catalog.PromotionDto.Change;
import com.livraria.ecommerce.application.dto.catalog.PromotionDto.ImportAction;
import com.livraria.ecommerce.application.dto.catalog.SkuPromotionRow;
import com.livraria.ecommerce.application.service.PromotionService;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.ItemValidationException;
import com.livraria.ecommerce.domain.model.catalog.Promotion;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Testes Unitários - PromotionService (Central de Promoções)")
class PromotionServiceTest {

    @Mock
    private SpringDataSkuRepository skuRepository;
    @Mock
    private AuditUseCase auditUseCase;

    private PromotionService service;

    private final UUID tenantId = UUID.randomUUID();
    private final LocalDate today = Promotion.today();
    private final SkuPromotionRow plain = row("Crônicas da Casa", "LIV-01", "9788535902778", "100.00", null, null, null);
    private final SkuPromotionRow running = row("Dom Casmurro", "LIV-02", null, "50.00", "30.00", null, null);
    private final SkuPromotionRow scheduled = row("Iracema", "LIV-03", null, "40.00", "20.00", today.plusDays(5), null);
    private final SkuPromotionRow ended = row("O Guarani", "LIV-04", null, "40.00", "20.00", null, today.minusDays(1));

    private static SkuPromotionRow row(String title, String code, String isbn, String price, String promo,
                                       LocalDate startsOn, LocalDate endsOn) {
        return new SkuPromotionRow(UUID.randomUUID(), UUID.randomUUID(), title, code, isbn, null, "BROCHURA", null,
                null, null, null, null, new BigDecimal(price), promo != null ? new BigDecimal(promo) : null,
                startsOn, endsOn, true, true);
    }

    @BeforeEach
    void setUp() {
        service = new PromotionService(skuRepository, auditUseCase);
        when(skuRepository.findPromotionRows(tenantId)).thenReturn(List.of(plain, running, scheduled, ended));
    }

    private PromotionDto.ItemPage list(String query, Promotion.Status status) {
        return service.list(tenantId, new PromotionDto.Filter(query, status, null, null), 0, 50);
    }

    private PromotionDto.ImportPreview preview(String csv) {
        return service.previewImport(tenantId, new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "p.csv");
    }

    @Test
    @DisplayName("Lista com situação e desconto, filtra e busca sem depender de acentos")
    void listsAndFilters() {
        assertThat(list(null, null).items()).extracting(PromotionDto.Item::status).containsExactly(
                Promotion.Status.SEM_PROMOCAO, Promotion.Status.EM_VIGOR, Promotion.Status.AGENDADA, Promotion.Status.ENCERRADA);
        PromotionDto.ItemPage active = list(null, Promotion.Status.EM_VIGOR);
        assertThat(active.items()).extracting(PromotionDto.Item::skuCode).containsExactly("LIV-02");
        assertThat(active.items().getFirst().discountPercentage()).isEqualByComparingTo("40");
        assertThat(active.counts()).containsEntry(Promotion.Status.AGENDADA, 1L);
        assertThat(list("cronicas", null).items()).extracting(PromotionDto.Item::skuCode).containsExactly("LIV-01");
        assertThat(list("978-85-359-0277-8", null).items()).hasSize(1);
        assertThat(list("inexistente", null).totalItems()).isZero();
    }

    @Test
    @DisplayName("Lote com percentual, valor fixo e encerramento grava e registra na auditoria")
    void updatesBatch() {
        PromotionDto.UpdateResult result = service.update(tenantId, List.of(
                new Change(plain.skuId(), null, new BigDecimal("33.33"), today, today.plusDays(3)),
                new Change(scheduled.skuId(), new BigDecimal("19.9"), null, null, null),
                new Change(running.skuId(), null, null, null, null)));

        assertThat(result.updated()).isEqualTo(3);
        verify(skuRepository).updatePromotion(tenantId, plain.skuId(), new BigDecimal("66.67"), today, today.plusDays(3));
        verify(skuRepository).updatePromotion(tenantId, scheduled.skuId(), new BigDecimal("19.90"), null, null);
        verify(skuRepository).updatePromotion(tenantId, running.skuId(), null, null, null);
        verify(auditUseCase).recordEvent(eq("PRICE_UPDATE"), eq("SKU"), eq(running.skuId().toString()), any());
    }

    @Test
    @DisplayName("Um item errado recusa o lote inteiro, com o motivo de cada um")
    void refusesWholeBatch() {
        UUID unknown = UUID.randomUUID();
        ItemValidationException ex = catchThrowableOfType(ItemValidationException.class, () -> service.update(tenantId, List.of(
                new Change(plain.skuId(), new BigDecimal("10.00"), null, null, null),
                new Change(running.skuId(), new BigDecimal("50.00"), null, null, null),
                new Change(scheduled.skuId(), new BigDecimal("10"), null, today, today.minusDays(1)),
                new Change(unknown, BigDecimal.TEN, null, null, null))));

        assertThat(ex.getErrors()).containsOnlyKeys(
                running.skuId().toString(), scheduled.skuId().toString(), unknown.toString());
        assertThat(ex.getErrors().get(running.skuId().toString()).getFirst())
                .contains("Dom Casmurro (LIV-02)", "menor que o Preço de Capa (R$ 50,00)");
        verify(skuRepository, never()).updatePromotion(any(), any(), any(), any(), any());
        verify(auditUseCase, never()).recordEvent(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Recusa preço zero, percentual fora de 0 a 100 e prazo já vencido")
    void refusesInvalidValues() {
        for (Change change : List.of(
                new Change(plain.skuId(), BigDecimal.ZERO, null, null, null),
                new Change(plain.skuId(), new BigDecimal("-1"), null, null, null),
                new Change(plain.skuId(), new BigDecimal("10.999"), null, null, null),
                new Change(plain.skuId(), null, new BigDecimal("100"), null, null),
                new Change(plain.skuId(), null, BigDecimal.ZERO, null, null),
                new Change(plain.skuId(), BigDecimal.TEN, BigDecimal.TEN, null, null),
                new Change(plain.skuId(), null, null, today, null),
                new Change(plain.skuId(), BigDecimal.TEN, null, null, today.minusDays(1)))) {
            assertThatThrownBy(() -> service.update(tenantId, List.of(change)))
                    .as(change.toString()).isInstanceOf(ItemValidationException.class);
        }
    }

    @Test
    @DisplayName("Prévia: vírgula decimal, efeito de cada linha e erros com o número da linha")
    void previewsImport() {
        String end = today.plusDays(10).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        PromotionDto.ImportPreview preview = preview("""
                Código;ISBN;Título;Preço de Capa;Preço Promocional;Início;Fim
                LIV-01;;Crônicas;100,00;R$ 79,90;;%s
                LIV-02;;Dom Casmurro;50,00;;;

                LIV-03;;Iracema;99,00;20,00;%s;
                LIV-04;;O Guarani;40,00;45,00;;
                LIV-99;;Não existe;10,00;5,00;;
                LIV-04;;O Guarani;40,00;abc;;
                """.formatted(end, today.plusDays(5)));

        assertThat(preview.rows()).extracting(PromotionDto.ImportRow::line).containsExactly(2, 3, 5, 6, 7, 8);
        assertThat(preview.rows()).extracting(PromotionDto.ImportRow::action).containsExactly(
                ImportAction.DEFINIR, ImportAction.ENCERRAR, ImportAction.SEM_MUDANCA, null, null, null);
        PromotionDto.ImportRow first = preview.rows().getFirst();
        assertThat(first.promotionalPrice()).isEqualByComparingTo("79.90");
        assertThat(first.endsOn()).isEqualTo(today.plusDays(10));
        assertThat(preview.rows().get(2).warning()).contains("não será alterado");
        assertThat(preview.rows().get(3).error()).contains("menor que o Preço de Capa");
        assertThat(preview.rows().get(4).error()).contains("LIV-99");
        assertThat(preview.rows().get(5).error()).contains("Repetida: a linha 6");
        assertThat(preview.errors()).isEqualTo(3);
        verify(skuRepository, never()).updatePromotion(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Lê dinheiro no formato brasileiro e recusa o que é ambíguo")
    void parsesBrazilianMoney() {
        assertThat(previewPrice("79,9")).isEqualByComparingTo("79.90");
        assertThat(previewPrice("79.90")).isEqualByComparingTo("79.90");
        assertThat(preview("Código;Preço Promocional\nLIV-01;1.079,90\n").rows().getFirst().error()).contains("R$ 1079,90");
        assertThat(preview("Código;Preço Promocional\nLIV-01;79,999\n").rows().getFirst().error()).contains("inválido");
        assertThat(preview("Código;Preço Promocional\nLIV-01;10%\n").rows().getFirst().error()).contains("inválido");
    }

    private BigDecimal previewPrice(String text) {
        return preview("Código;Preço Promocional\nLIV-01;" + text + "\n").rows().getFirst().promotionalPrice();
    }

    @Test
    @DisplayName("Sem a coluna Preço Promocional a planilha é recusada, em vez de encerrar tudo")
    void refusesSheetWithoutPriceColumn() {
        assertThatThrownBy(() -> preview("Código;Título\nLIV-02;Dom Casmurro\n"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Preço Promocional");
    }

    @Test
    @DisplayName("CSV salvo pelo Excel em Windows-1252 é lido com os acentos certos")
    void readsWindows1252() {
        byte[] csv = "Código;Preço Promocional\r\nLIV-01;80,00\r\n".getBytes(Charset.forName("windows-1252"));
        assertThat(service.previewImport(tenantId, new ByteArrayInputStream(csv), "P.CSV").changes()).isEqualTo(1);
    }

    @Test
    @DisplayName("Exportar e importar de volta não muda nada, em CSV e em XLSX")
    void exportedFileRoundTrips() {
        for (String format : List.of("csv", "xlsx")) {
            PromotionDto.ExportFile file = service.export(tenantId, new PromotionDto.Filter(null, null, null, null), format);
            PromotionDto.ImportPreview preview = service.previewImport(
                    tenantId, new ByteArrayInputStream(file.content()), file.fileName());
            assertThat(preview.unchanged()).as(format).isEqualTo(4);
            assertThat(preview.errors()).isZero();
        }
    }

    @Test
    @DisplayName("Fórmula no Excel vale pelo resultado; fórmula com erro não encerra a promoção")
    void readsExcelFormulas() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet();
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("Código");
            header.createCell(1).setCellValue("Preço Promocional");
            var first = sheet.createRow(1);
            first.createCell(0).setCellValue("LIV-01");
            first.createCell(1).setCellFormula("33.915*2");
            var second = sheet.createRow(2);
            second.createCell(0).setCellValue("LIV-02");
            second.createCell(1).setCellFormula("1/0");
            workbook.getCreationHelper().createFormulaEvaluator().evaluateAll();
            workbook.write(out);
        }
        PromotionDto.ImportPreview preview = service.previewImport(
                tenantId, new ByteArrayInputStream(out.toByteArray()), "p.xlsx");
        assertThat(preview.rows().get(0).promotionalPrice()).isEqualByComparingTo("67.83");
        assertThat(preview.rows().get(1).error()).contains("inválido");
    }
}
