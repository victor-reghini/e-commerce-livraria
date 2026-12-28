package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.catalog.Product;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Leitura de planilhas CSV e Excel com cabeçalho na primeira linha. Usada pela importação de livros e de promoções. */
final class SpreadsheetReader {

    /** Chave interna (nunca gerada por normalizeKey) com o motivo de a linha inteira ser recusada. */
    static final String ROW_ERROR_KEY = "#erro";

    /** @param line número da linha como aparece no arquivo, para as mensagens de erro */
    record SheetRow(int line, Map<String, String> values) {}

    /** @param columns nomes normalizados das colunas do cabeçalho, inclusive das que não têm nenhum valor */
    record Table(Set<String> columns, List<SheetRow> rows) {}

    private SpreadsheetReader() {}

    static Table read(InputStream inputStream, String fileName) {
        return fileName != null && fileName.toLowerCase().endsWith(".csv")
                ? readCsv(inputStream)
                : readExcel(inputStream);
    }

    static String normalizeKey(String key) {
        if (key == null) return "";
        return Product.generateSlug(key).replace("-", "_").toLowerCase();
    }

    private static Table readCsv(InputStream inputStream) {
        List<SheetRow> result = new ArrayList<>();
        Set<String> columns = new HashSet<>();
        try {
            String text = decode(inputStream.readAllBytes());
            CSVFormat format = CSVFormat.DEFAULT.withDelimiter(detectDelimiter(text))
                    .withFirstRecordAsHeader().withIgnoreHeaderCase().withTrim().withAllowMissingColumnNames();
            try (CSVParser parser = new CSVParser(new StringReader(text), format)) {
                parser.getHeaderNames().forEach(header -> columns.add(normalizeKey(header)));
                for (CSVRecord record : parser) {
                    Map<String, String> row = new HashMap<>();
                    for (String header : parser.getHeaderNames()) {
                        if (!header.isBlank() && record.isSet(header)) {
                            row.put(normalizeKey(header), record.get(header));
                        }
                    }
                    // Preço 49,90 sem aspas num CSV separado por vírgula vira duas colunas e desloca as seguintes.
                    for (int c = parser.getHeaderNames().size(); c < record.size(); c++) {
                        if (!record.get(c).isBlank()) {
                            row.put(ROW_ERROR_KEY, "A linha tem mais colunas que o cabeçalho. "
                                    + "Valores com vírgula precisam de aspas no CSV: \"49,90\".");
                            break;
                        }
                    }
                    if (row.values().stream().anyMatch(v -> !v.isBlank())) {
                        result.add(new SheetRow((int) parser.getCurrentLineNumber(), row));
                    }
                }
            }
        } catch (Exception e) {
            throw new BusinessException("Não foi possível ler o arquivo CSV. Confira se não há colunas com o mesmo nome.", e);
        }
        return new Table(columns, result);
    }

    /** O Excel em português salva CSV em Windows-1252; os demais programas, em UTF-8. */
    private static String decode(byte[] bytes) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            text = new String(bytes, Charset.forName("windows-1252"));
        }
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** O Excel em português separa por ponto e vírgula, porque a vírgula é a do decimal. */
    private static char detectDelimiter(String text) {
        String header = text.lines().findFirst().orElse("");
        return header.indexOf(';') >= 0 ? ';' : header.indexOf('\t') >= 0 ? '\t' : ',';
    }

    private static Table readExcel(InputStream inputStream) {
        List<SheetRow> result = new ArrayList<>();
        Set<String> columns = new HashSet<>();
        try (Workbook workbook = WorkbookFactory.create(inputStream)) {
            Sheet sheet = workbook.getSheetAt(0);
            Iterator<Row> rowIterator = sheet.rowIterator();

            if (!rowIterator.hasNext()) {
                return new Table(columns, result);
            }

            // Header row
            Row headerRow = rowIterator.next();
            Map<Integer, String> headerMap = new HashMap<>();
            for (Cell cell : headerRow) {
                String header = cellValue(cell);
                if (header != null && !header.isBlank()) {
                    headerMap.put(cell.getColumnIndex(), normalizeKey(header));
                }
            }

            columns.addAll(headerMap.values());

            // Data rows
            while (rowIterator.hasNext()) {
                Row row = rowIterator.next();
                Map<String, String> rowData = new HashMap<>();
                boolean typed = false;

                for (Map.Entry<Integer, String> entry : headerMap.entrySet()) {
                    Cell cell = row.getCell(entry.getKey(), Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                    String val = cellValue(cell);
                    if (val != null && !val.isBlank()) {
                        rowData.put(entry.getValue(), val.trim());
                        // Fórmula arrastada até linhas vazias não faz a linha contar como preenchida
                        typed |= cell.getCellType() != CellType.FORMULA;
                    }
                }

                if (typed) {
                    result.add(new SheetRow(row.getRowNum() + 1, rowData));
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new BusinessException("Não foi possível ler a planilha. Envie um arquivo .xlsx ou .csv, sem senha.", e);
        }
        return new Table(columns, result);
    }

    private static String cellValue(Cell cell) {
        if (cell == null) return null;
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return switch (type) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    yield cell.getLocalDateTimeCellValue().toLocalDate().toString();
                }
                double val = cell.getNumericCellValue();
                yield val == (long) val
                        ? String.valueOf((long) val)
                        : BigDecimal.valueOf(val).setScale(2, RoundingMode.HALF_UP).toPlainString();
            }
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            // Fórmula com erro não pode passar por célula vazia
            case ERROR -> FormulaError.forInt(cell.getErrorCellValue()).getString();
            default -> null;
        };
    }
}
