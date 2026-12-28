package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.dto.catalog.CatalogDto;
import com.livraria.ecommerce.application.service.BatchImportService;
import com.livraria.ecommerce.domain.model.catalog.Author;
import com.livraria.ecommerce.domain.model.catalog.Category;
import com.livraria.ecommerce.domain.model.catalog.Product;
import com.livraria.ecommerce.domain.model.catalog.Publisher;
import com.livraria.ecommerce.domain.model.catalog.Sku;
import com.livraria.ecommerce.domain.port.out.AuthorRepositoryPort;
import com.livraria.ecommerce.domain.port.out.CategoryRepositoryPort;
import com.livraria.ecommerce.domain.port.out.ProductRepositoryPort;
import com.livraria.ecommerce.domain.port.out.PublisherRepositoryPort;
import com.livraria.ecommerce.domain.port.out.SkuRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockRepositoryPort;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Testes Unitários - BatchImportService (Streaming & Isolamento de Rollback)")
class BatchImportServiceTest {

    @Mock
    private ProductRepositoryPort productRepository;
    @Mock
    private SkuRepositoryPort skuRepository;
    @Mock
    private CategoryRepositoryPort categoryRepository;
    @Mock
    private AuthorRepositoryPort authorRepository;
    @Mock
    private PublisherRepositoryPort publisherRepository;
    @Mock
    private StockRepositoryPort stockRepository;
    @Mock
    private PlatformTransactionManager transactionManager;

    private BatchImportService batchImportService;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());

        batchImportService = new BatchImportService(
                productRepository, skuRepository, categoryRepository,
                authorRepository, publisherRepository, stockRepository, transactionManager
        );

        when(categoryRepository.findBySlug(eq(tenantId), anyString())).thenReturn(Optional.empty());
        when(categoryRepository.save(any(Category.class))).thenAnswer(i -> i.getArgument(0));

        when(publisherRepository.findByName(eq(tenantId), anyString())).thenReturn(Optional.empty());
        when(publisherRepository.save(any(Publisher.class))).thenAnswer(i -> i.getArgument(0));

        when(authorRepository.findByName(eq(tenantId), anyString())).thenReturn(Optional.empty());
        when(authorRepository.save(any(Author.class))).thenAnswer(i -> i.getArgument(0));

        when(productRepository.findBySlug(eq(tenantId), anyString())).thenReturn(Optional.empty());
        when(productRepository.save(any(Product.class))).thenAnswer(i -> i.getArgument(0));

        when(skuRepository.findBySkuCode(eq(tenantId), anyString())).thenReturn(Optional.empty());
        when(skuRepository.save(any(Sku.class))).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void shouldImportCsvSuccessfully() {
        String csvContent = """
                sku,titulo,autor,editora,categoria,preco,estoque
                LIV-01,Clean Code,Robert C. Martin,Alta Books,Tecnologia,89.90,15
                LIV-02,The Pragmatic Programmer,Andrew Hunt,Bookman,Tecnologia,95.00,20
                """;

        InputStream stream = new ByteArrayInputStream(csvContent.getBytes(StandardCharsets.UTF_8));
        CatalogDto.BatchImportResult result = batchImportService.importSpreadsheet(tenantId, companyId, stream, "livros.csv");

        assertEquals(2, result.totalProcessed());
        assertEquals(2, result.successCount());
        assertEquals(0, result.failureCount());
        assertTrue(result.errors().isEmpty());

        verify(productRepository, times(2)).save(any(Product.class));
        verify(skuRepository, times(2)).save(any(Sku.class));
        verify(stockRepository, times(2)).setStockQuantity(eq(tenantId), eq(companyId), any(UUID.class), anyInt());
    }

    @ParameterizedTest(name = "cabeçalho \"{0}\"")
    @ValueSource(strings = {"Preço de Capa", "PREÇO DE CAPA", "preco_capa", "preco", "Preço", "valor"})
    void shouldReadCoverPriceFromNewAndOldHeaders(String priceHeader) {
        String csvContent = "sku,titulo,autor,editora,categoria," + priceHeader + "\n"
                + "LIV-01,Clean Code,Robert C. Martin,Alta Books,Tecnologia,89.90\n";

        InputStream stream = new ByteArrayInputStream(csvContent.getBytes(StandardCharsets.UTF_8));
        batchImportService.importSpreadsheet(tenantId, companyId, stream, "livros.csv");

        ArgumentCaptor<Sku> saved = ArgumentCaptor.forClass(Sku.class);
        verify(skuRepository).save(saved.capture());
        assertEquals(new BigDecimal("89.90"), saved.getValue().getPrice());
    }

    @ParameterizedTest(name = "{0} vira {1}")
    @CsvSource(delimiter = '|', value = {
            "1.234,56|1234.56", "1234,56|1234.56", "1,234.56|1234.56", "1234.56|1234.56",
            "R$ 49,90|49.90", "R$49.90|49.90", "R$ 1.234,56|1234.56", "49,9|49.90", "120|120.00", "0|0.00",
            "1.234.567,89|1234567.89", "1,234,567|1234567.00", "33.3333|33.33",
            // Ambíguo: em planilha brasileira, ponto seguido de três dígitos é milhar
            "1.234|1234.00", "R$ 1.234|1234.00"
    })
    void shouldParsePriceFormats(String typed, BigDecimal expected) {
        CatalogDto.BatchImportResult result = importCsv("LIV-01,Clean Code,Autor,Editora,Geral,\"" + typed + "\"");

        assertEquals(1, result.successCount());
        ArgumentCaptor<Sku> saved = ArgumentCaptor.forClass(Sku.class);
        verify(skuRepository).save(saved.capture());
        assertEquals(expected, saved.getValue().getPrice());
    }

    @ParameterizedTest(name = "\"{0}\" é recusado")
    @ValueSource(strings = {"consultar", "R$", "-15,00", "49,90 cada", "1,234", "0.500", "1.23.456", "12,34,56", "#N/D"})
    void shouldRejectUnreadablePriceInsteadOfSavingZero(String typed) {
        CatalogDto.BatchImportResult result = importCsv(
                "LIV-01,Clean Code,Autor,Editora,Geral,\"" + typed + "\"",
                "LIV-02,Refactoring,Autor,Editora,Geral,\"99,90\"");

        assertEquals(1, result.successCount());
        assertEquals(1, result.failureCount());
        assertEquals(2, result.errors().get(0).rowNumber());
        assertEquals("LIV-01", result.errors().get(0).skuCode());
        assertTrue(result.errors().get(0).errorMessage().contains("Preço de Capa inválido: \"" + typed + "\""));

        ArgumentCaptor<Sku> saved = ArgumentCaptor.forClass(Sku.class);
        verify(skuRepository).save(saved.capture());
        assertEquals("LIV-02", saved.getValue().getSkuCode());
    }

    @Test
    void shouldRejectCsvRowShiftedByUnquotedDecimalComma() {
        CatalogDto.BatchImportResult result = importCsv(
                "LIV-01,Clean Code,Autor,Editora,Geral,49,90",
                "LIV-02,Refactoring,Autor,Editora,Geral,99.90,,");

        assertEquals(1, result.successCount());
        assertEquals("LIV-01", result.errors().get(0).skuCode());
        assertTrue(result.errors().get(0).errorMessage().contains("mais colunas que o cabeçalho"));
    }

    @Test
    void shouldReadExcelPriceCellsByValue() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Livros");
            String[] headers = {"sku", "titulo", "autor", "editora", "categoria", "Preço de Capa", "custo"};
            for (int r = 0; r <= 4; r++) {
                Row row = sheet.createRow(r);
                for (int c = 0; c < headers.length; c++) {
                    row.createCell(c).setCellValue(r == 0 ? headers[c] : headers[c] + r);
                }
                if (r > 0) row.getCell(6).setCellValue(10.5);
            }
            sheet.getRow(1).getCell(5).setCellValue(1.234);
            sheet.getRow(2).getCell(5).setCellValue("1.234,56");
            sheet.getRow(3).getCell(5).setCellFormula("50*1.1");
            sheet.getRow(4).getCell(5).setCellFormula("1/0");
            workbook.getCreationHelper().createFormulaEvaluator().evaluateAll();
            workbook.write(out);
        }

        CatalogDto.BatchImportResult result = batchImportService.importSpreadsheet(
                tenantId, companyId, new ByteArrayInputStream(out.toByteArray()), "precos.xlsx");

        ArgumentCaptor<Sku> saved = ArgumentCaptor.forClass(Sku.class);
        verify(skuRepository, times(3)).save(saved.capture());
        assertEquals(List.of(new BigDecimal("1.23"), new BigDecimal("1234.56"), new BigDecimal("55.00")),
                saved.getAllValues().stream().map(Sku::getPrice).toList());
        assertEquals(new BigDecimal("10.50"), saved.getAllValues().get(0).getCostPrice());
        assertEquals(1, result.failureCount());
        assertTrue(result.errors().get(0).errorMessage().contains("#DIV/0!"));
    }

    private CatalogDto.BatchImportResult importCsv(String... rows) {
        String csv = "sku,titulo,autor,editora,categoria,preco\n" + String.join("\n", rows) + "\n";
        return batchImportService.importSpreadsheet(tenantId, companyId,
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "livros.csv");
    }

    @Test
    void shouldIsolateRollbackOnInvalidRowAndContinue() {
        String csvContent = """
                sku,titulo,autor,editora,categoria,preco,estoque
                LIV-01,Clean Code,Robert Martin,Alta Books,Tecnologia,89.90,15
                ,Titulo Sem SKU,Autor X,Editora Y,Geral,50.00,10
                LIV-03,Refactoring,Martin Fowler,Bookman,Tecnologia,99.90,8
                """;

        InputStream stream = new ByteArrayInputStream(csvContent.getBytes(StandardCharsets.UTF_8));
        CatalogDto.BatchImportResult result = batchImportService.importSpreadsheet(tenantId, companyId, stream, "livros_com_erro.csv");

        assertEquals(3, result.totalProcessed());
        assertEquals(2, result.successCount());
        assertEquals(1, result.failureCount());
        assertEquals(1, result.errors().size());

        CatalogDto.BatchImportRowError error = result.errors().get(0);
        assertEquals(3, error.rowNumber()); // Linha 3 do arquivo (header=1, linha 1=2, linha 2=3)
        assertTrue(error.errorMessage().contains("obrigatória não encontrada"));

        // As linhas 1 e 3 devem ter sido importadas normalmente!
        verify(skuRepository, times(2)).save(any(Sku.class));
    }

    @Test
    void shouldImportExcelXlsxSuccessfully() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Livros");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("sku");
            header.createCell(1).setCellValue("titulo");
            header.createCell(2).setCellValue("autor");
            header.createCell(3).setCellValue("editora");
            header.createCell(4).setCellValue("categoria");
            header.createCell(5).setCellValue("preco");
            header.createCell(6).setCellValue("estoque");

            Row row1 = sheet.createRow(1);
            row1.createCell(0).setCellValue("EXCEL-01");
            row1.createCell(1).setCellValue("Livro em Excel");
            row1.createCell(2).setCellValue("Autor Excel");
            row1.createCell(3).setCellValue("Editora Excel");
            row1.createCell(4).setCellValue("Assunto");
            row1.createCell(5).setCellValue(79.90);
            row1.createCell(6).setCellValue(12);

            workbook.write(out);
        }

        InputStream stream = new ByteArrayInputStream(out.toByteArray());
        CatalogDto.BatchImportResult result = batchImportService.importSpreadsheet(tenantId, companyId, stream, "catalogo.xlsx");

        assertEquals(1, result.totalProcessed());
        assertEquals(1, result.successCount());
        assertEquals(0, result.failureCount());
        assertTrue(result.errors().isEmpty());

        verify(skuRepository).save(any(Sku.class));
    }

    @Test
    void shouldReadSemicolonCsvFromBrazilianExcel() {
        String csv = "sku;titulo;autor;editora;categoria;preco de capa;estoque\nLIV-01;Ficções;Borges;Cia;Contos;1.234,56;1.200\n";

        CatalogDto.BatchImportResult result = batchImportService.importSpreadsheet(tenantId, companyId,
                new ByteArrayInputStream(csv.getBytes(java.nio.charset.Charset.forName("windows-1252"))), "livros.csv");

        assertEquals(1, result.successCount(), () -> result.errors().toString());
        verify(skuRepository).save(org.mockito.ArgumentMatchers.argThat((Sku sku) ->
                sku.getPrice().compareTo(new BigDecimal("1234.56")) == 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"estoque", "ano", "paginas", "peso"})
    void shouldRejectUnreadableWholeNumberInsteadOfSavingZero(String column) {
        String csv = "sku,titulo,autor,editora,categoria,preco," + column + "\n"
                + "LIV-01,Clean Code,Autor,Editora,Geral,10.00,abc\n"
                + "LIV-02,Refactoring,Autor,Editora,Geral,20.00,1.200\n";

        CatalogDto.BatchImportResult result = batchImportService.importSpreadsheet(tenantId, companyId,
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "livros.csv");

        assertEquals(1, result.failureCount());
        assertTrue(result.errors().getFirst().errorMessage().contains("inválido: \"abc\""));
        ArgumentCaptor<Sku> saved = ArgumentCaptor.forClass(Sku.class);
        verify(skuRepository).save(saved.capture());
        assertEquals("LIV-02", saved.getValue().getSkuCode());
    }
}
