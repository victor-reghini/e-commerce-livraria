package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.application.dto.catalog.PromotionDto;
import com.livraria.ecommerce.application.dto.catalog.SkuPromotionRow;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.catalog.Promotion;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Planilha da Central de Promoções: a exportada pode ser editada e importada de volta. */
final class PromotionSpreadsheet {

    private static final String[] HEADERS =
            {"Código", "ISBN", "Título", "Preço de Capa", "Preço Promocional", "Início", "Fim"};
    private static final int[] WIDTHS = {22, 18, 50, 16, 19, 13, 13};
    private static final DateTimeFormatter BR_DATE =
            DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter BR_DATE_OUT = DateTimeFormatter.ofPattern("dd/MM/uuuu");

    /** Linha ainda como texto: a conferência é de quem importa, para o erro sair ao lado da linha. */
    record Line(int number, String code, String isbn, String title, String price, String promotionalPrice,
                String startsOn, String endsOn) {}

    private PromotionSpreadsheet() {}

    static List<Line> read(InputStream file, String fileName) {
        SpreadsheetReader.Table table = SpreadsheetReader.read(file, fileName);
        // Sem a coluna do preço, todas as linhas pareceriam pedir o fim da promoção
        if (Collections.disjoint(table.columns(), List.of("codigo", "sku", "isbn"))
                || !table.columns().contains("preco_promocional")) {
            throw new BusinessException("A planilha precisa das colunas Código (ou ISBN) e Preço Promocional, com os "
                    + "nomes na primeira linha. Exporte uma planilha para usar de modelo.");
        }
        return table.rows().stream().map(r -> {
            Map<String, String> v = r.values();
            if (v.containsKey(SpreadsheetReader.ROW_ERROR_KEY)) {
                throw new BusinessException("Linha " + r.line() + ": " + v.get(SpreadsheetReader.ROW_ERROR_KEY));
            }
            return new Line(r.line(), text(v.getOrDefault("codigo", v.get("sku"))), text(v.get("isbn")),
                    text(v.get("titulo")), text(v.get("preco_de_capa")), text(v.get("preco_promocional")),
                    text(v.get("inicio")), text(v.get("fim")));
        }).toList();
    }

    static PromotionDto.ExportFile write(List<SkuPromotionRow> rows, String format) {
        String name = "promocoes-" + Promotion.today();
        try {
            return "csv".equalsIgnoreCase(format)
                    ? new PromotionDto.ExportFile(name + ".csv", "text/csv;charset=UTF-8", csv(rows))
                    : new PromotionDto.ExportFile(name + ".xlsx",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx(rows));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] csv(List<SkuPromotionRow> rows) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
            writer.write('\uFEFF'); // sem esta marca o Excel troca os acentos
            CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT.withDelimiter(';').withHeader(HEADERS));
            for (SkuPromotionRow row : rows) {
                printer.printRecord(safe(row.skuCode()), safe(row.isbn()), safe(row.title()), decimal(row.price()),
                        decimal(row.promotionalPrice()), formatDate(row.startsOn()), formatDate(row.endsOn()));
            }
        }
        return out.toByteArray();
    }

    private static byte[] xlsx(List<SkuPromotionRow> rows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            CreationHelper helper = workbook.getCreationHelper();
            CellStyle header = workbook.createCellStyle();
            Font bold = workbook.createFont();
            bold.setBold(true);
            header.setFont(bold);
            CellStyle money = workbook.createCellStyle();
            money.setDataFormat(helper.createDataFormat().getFormat("#,##0.00"));
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(helper.createDataFormat().getFormat("dd/mm/yyyy"));

            Sheet sheet = workbook.createSheet("Promoções");
            sheet.createFreezePane(0, 1);
            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(HEADERS[i]);
                cell.setCellStyle(header);
                sheet.setColumnWidth(i, WIDTHS[i] * 256);
            }
            int index = 1;
            for (SkuPromotionRow row : rows) {
                Row line = sheet.createRow(index++);
                line.createCell(0).setCellValue(row.skuCode());
                line.createCell(1).setCellValue(row.isbn());
                line.createCell(2).setCellValue(row.title());
                // Células vazias já vão formatadas, para o que for digitado nelas sair como dinheiro e data
                number(line, 3, row.price(), money);
                number(line, 4, row.promotionalPrice(), money);
                day(line, 5, row.startsOn(), date);
                day(line, 6, row.endsOn(), date);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static void number(Row row, int column, BigDecimal value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellStyle(style);
        if (value != null) cell.setCellValue(value.doubleValue());
    }

    private static void day(Row row, int column, LocalDate value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellStyle(style);
        if (value != null) cell.setCellValue(value);
    }

    /** Aceita "29,90", "1.234,56", "R$ 29,90" e também "29.90". Vazio = sem valor. */
    static BigDecimal parseMoney(String field, String raw) {
        if (raw == null) return null;
        String value = raw.replaceAll("(?i)r\\$|[\\s\\u00A0]", "");
        String plain;
        if (value.matches("(\\d+|\\d{1,3}(\\.\\d{3})+)(,\\d{1,2})?")) {
            plain = value.replace(".", "").replace(',', '.');
        } else if (value.matches("\\d+\\.\\d{1,2}")) {
            plain = value;
        } else {
            throw new BusinessException(field + " inválido: \"" + raw + "\". Escreva como 29,90.");
        }
        return new BigDecimal(plain);
    }

    static LocalDate parseDate(String field, String raw) {
        if (raw == null) return null;
        try {
            return raw.contains("/") ? LocalDate.parse(raw, BR_DATE) : LocalDate.parse(raw);
        } catch (DateTimeParseException e) {
            throw new BusinessException(field + " inválido: \"" + raw + "\". Escreva como 25/12/2026.");
        }
    }

    static String formatMoney(BigDecimal value) {
        return "R$ " + decimal(value);
    }

    static String formatDate(LocalDate value) {
        return value == null ? "" : value.format(BR_DATE_OUT);
    }

    private static String decimal(BigDecimal value) {
        return value == null ? "" : value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }

    /** O Excel executaria como fórmula um texto que começa com estes sinais; o apóstrofo é retirado na importação. */
    private static String safe(String value) {
        return value != null && value.matches("(?s)[=+\\-@\\t\\r].*") ? "'" + value : value;
    }

    private static String text(String value) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        return trimmed.matches("(?s)'[=+\\-@].*") ? trimmed.substring(1) : trimmed;
    }
}
