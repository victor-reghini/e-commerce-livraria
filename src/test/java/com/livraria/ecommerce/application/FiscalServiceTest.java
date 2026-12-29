package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.service.FiscalService;
import com.livraria.ecommerce.application.service.ObservabilityMetricsService;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.catalog.Sku;
import com.livraria.ecommerce.domain.model.company.Address;
import com.livraria.ecommerce.domain.model.company.Company;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderItem;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.model.fiscal.FiscalCancellationResult;
import com.livraria.ecommerce.domain.model.fiscal.FiscalInvoice;
import com.livraria.ecommerce.domain.model.fiscal.FiscalModel;
import com.livraria.ecommerce.domain.model.fiscal.FiscalStatus;
import com.livraria.ecommerce.domain.model.fiscal.SefazAuthResult;
import com.livraria.ecommerce.domain.model.fiscal.SefazStatusResult;
import com.livraria.ecommerce.domain.model.pos.NfceStatus;
import com.livraria.ecommerce.domain.model.pos.PaymentMethod;
import com.livraria.ecommerce.domain.model.pos.PosSale;
import com.livraria.ecommerce.domain.model.pos.PosSaleItem;
import com.livraria.ecommerce.domain.model.pos.PosSalePayment;
import com.livraria.ecommerce.domain.model.pos.SaleStatus;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.out.CompanyRepositoryPort;
import com.livraria.ecommerce.domain.port.out.FiscalRepositoryPort;
import com.livraria.ecommerce.domain.port.out.OrderRepositoryPort;
import com.livraria.ecommerce.domain.port.out.PosSaleRepositoryPort;
import com.livraria.ecommerce.domain.port.out.SefazGatewayPort;
import com.livraria.ecommerce.domain.port.out.SkuRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.fiscal.DanfeHtmlGenerator;
import com.livraria.ecommerce.infrastructure.adapters.out.fiscal.NfeXmlBuilder;
import com.livraria.ecommerce.infrastructure.adapters.out.fiscal.SefazAccessKeyGenerator;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Testes Unitários - FiscalService (Homologação Fiscal SEFAZ NF-e 55 e NFC-e 65)")
class FiscalServiceTest {

    @Mock
    private FiscalRepositoryPort fiscalRepository;

    @Mock
    private SefazGatewayPort sefazGateway;

    @Mock
    private OrderRepositoryPort orderRepository;

    @Mock
    private PosSaleRepositoryPort posSaleRepository;

    @Mock
    private CompanyRepositoryPort companyRepository;

    @Mock
    private SkuRepositoryPort skuRepository;

    @Mock
    private AuditUseCase auditUseCase;

    @Mock
    private ObservabilityMetricsService metricsService;

    private SefazAccessKeyGenerator accessKeyGenerator;
    private NfeXmlBuilder nfeXmlBuilder;
    private DanfeHtmlGenerator danfeHtmlGenerator;
    private FiscalService fiscalService;

    private UUID tenantId;
    private UUID companyId;

    @BeforeEach
    void setUp() {
        accessKeyGenerator = new SefazAccessKeyGenerator();
        nfeXmlBuilder = new NfeXmlBuilder();
        danfeHtmlGenerator = new DanfeHtmlGenerator();

        fiscalService = new FiscalService(
                fiscalRepository,
                sefazGateway,
                accessKeyGenerator,
                nfeXmlBuilder,
                danfeHtmlGenerator,
                orderRepository,
                posSaleRepository,
                companyRepository,
                skuRepository,
                auditUseCase,
                metricsService
        );

        tenantId = UUID.randomUUID();
        companyId = UUID.randomUUID();
        TenantContext.setTenantId(tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Deve emitir e autorizar NF-e Modelo 55 para um pedido de e-commerce com sucesso")
    void shouldEmitAndAuthorizeNfeForOrder() {
        UUID orderId = UUID.randomUUID();

        OrderItem item = new OrderItem(
                UUID.randomUUID(), UUID.randomUUID(), "LIV-01", "Livro Clean Architecture",
                2, new BigDecimal("60.00"), BigDecimal.ZERO, new BigDecimal("120.00"), "49019900", "5102"
        );

        ShippingAddress address = new ShippingAddress(
                "Av. Paulista", "1500", "Apto 101", "Bela Vista", "São Paulo", "SP", "01310100"
        );

        Order order = new Order(
                orderId, tenantId, "ORD-2026-0001", UUID.randomUUID(),
                "Carlos Silva", "carlos@email.com", "12345678901", "11988887777",
                companyId, OrderStatus.PAGO, new BigDecimal("120.00"), BigDecimal.ZERO,
                new BigDecimal("15.00"), new BigDecimal("135.00"), null, null, null, null,
                address, List.of(item), new ArrayList<>(), null,
                Instant.now(), Instant.now(), Instant.now(), null, null, null
        );

        Company company = Company.create(
                tenantId, "MATRIZ", "Livraria Matriz", "Livraria", "12.345.678/0001-90",
                "123456789", null, null, true,
                new Address("Av. Paulista", "1000", null, "Bela Vista", "São Paulo", "SP", "01310100")
        );

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(fiscalRepository.findByOrderId(orderId)).thenReturn(Optional.empty());
        when(companyRepository.findById(companyId)).thenReturn(Optional.of(company));
        when(fiscalRepository.getNextInvoiceNumber(eq(tenantId), eq(company.getId()), eq("55"), eq(1)))
                .thenReturn(101L);

        when(sefazGateway.authorizeInvoice(anyString(), anyString(), eq("55"), anyString()))
                .thenReturn(SefazAuthResult.success("135260001234567", "35261112345678000190550010000001011123456781", "digest==", "<xml>authorized</xml>"));

        when(fiscalRepository.save(any(FiscalInvoice.class))).thenAnswer(i -> i.getArgument(0));

        FiscalInvoice invoice = fiscalService.emitNfeForOrder(orderId, 1);

        assertNotNull(invoice);
        assertEquals(FiscalModel.NFE_55, invoice.getModel());
        assertEquals(FiscalStatus.AUTORIZADA, invoice.getStatus());
        assertEquals("135260001234567", invoice.getProtocolNumber());
        assertEquals(44, invoice.getAccessKey().length());
        assertTrue(invoice.getAccessKey().matches("\\d{44}"));

        verify(metricsService).recordInvoiceEmitted("55", "AUTORIZADA");
        verify(auditUseCase).recordEvent(any(), any(), any(), any(), eq("FISCAL_NFE_EMITTED"), any(), any(), any());
    }

    @Test
    @DisplayName("Deve retornar NF-e já autorizada de forma idempotente sem duplicar emissão")
    void shouldReturnExistingAuthorizedInvoiceIdempotently() {
        UUID orderId = UUID.randomUUID();
        Order order = new Order(
                orderId, tenantId, "ORD-1", UUID.randomUUID(),
                "Cliente", "c@c.com", "11122233344", "1199999",
                companyId, OrderStatus.PAGO, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.TEN,
                null, null, null, null, null, List.of(), List.of(), null,
                Instant.now(), Instant.now(), Instant.now(), null, null, null
        );

        FiscalInvoice existing = FiscalInvoice.createForOrder(
                tenantId, companyId, orderId, 1, 50L, "key44", BigDecimal.TEN, BigDecimal.ZERO, "VENDA"
        );
        existing.authorize("135260000000001", "<xml></xml>");

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(fiscalRepository.findByOrderId(orderId)).thenReturn(Optional.of(existing));

        FiscalInvoice result = fiscalService.emitNfeForOrder(orderId, 1);

        assertSame(existing, result);
        verify(sefazGateway, never()).authorizeInvoice(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Depois de cancelar a nota, o pedido ganha outra e a cancelada não muda")
    void shouldIssueAnotherInvoiceAfterCancellation() {
        UUID orderId = UUID.randomUUID();
        Order order = new Order(
                orderId, tenantId, "ORD-1", UUID.randomUUID(),
                "Cliente", "c@c.com", "11122233344", "1199999",
                companyId, OrderStatus.PAGO, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.TEN,
                null, null, null, null, null, List.of(), List.of(), null,
                Instant.now(), Instant.now(), Instant.now(), null, null, null
        );
        FiscalInvoice canceled = FiscalInvoice.createForOrder(
                tenantId, companyId, orderId, 1, 50L, "key44", BigDecimal.TEN, BigDecimal.ZERO, "VENDA"
        );
        canceled.authorize("135260000000001", "<xml></xml>");
        canceled.cancel("135260000000002", "Erro no endereço do cliente");
        Company company = Company.create(
                tenantId, "MATRIZ", "Livraria Matriz", "Livraria", "12.345.678/0001-90",
                "123456789", null, null, true,
                new Address("Av. Paulista", "1000", null, "Bela Vista", "São Paulo", "SP", "01310100")
        );
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(fiscalRepository.findByOrderId(orderId)).thenReturn(Optional.of(canceled));
        when(companyRepository.findById(companyId)).thenReturn(Optional.of(company));
        when(fiscalRepository.getNextInvoiceNumber(eq(tenantId), eq(company.getId()), eq("55"), eq(1))).thenReturn(51L);
        when(sefazGateway.authorizeInvoice(anyString(), anyString(), eq("55"), anyString()))
                .thenReturn(SefazAuthResult.success("135260000000003", "chave", "digest==", "<xml>nova</xml>"));
        when(fiscalRepository.save(any(FiscalInvoice.class))).thenAnswer(i -> i.getArgument(0));

        FiscalInvoice issued = fiscalService.emitNfeForOrder(orderId, 1);

        assertNotSame(canceled, issued);
        assertEquals(FiscalStatus.AUTORIZADA, issued.getStatus());
        assertEquals(51L, issued.getInvoiceNumber());
        assertEquals(FiscalStatus.CANCELADA, canceled.getStatus());
        assertEquals(50L, canceled.getInvoiceNumber());
    }

    @Test
    @DisplayName("Deve emitir e autorizar NFC-e Modelo 65 para Venda PDV Balcão")
    void shouldEmitAndAuthorizeNfceForPosSale() {
        UUID saleId = UUID.randomUUID();
        PosSaleItem item = new PosSaleItem(
                UUID.randomUUID(), tenantId, saleId, UUID.randomUUID(), "LIV-02", "O Alquimista",
                1, new BigDecimal("39.90"), BigDecimal.ZERO, new BigDecimal("39.90")
        );
        PosSalePayment payment = new PosSalePayment(
                UUID.randomUUID(), tenantId, saleId, PaymentMethod.DINHEIRO, new BigDecimal("40.00")
        );

        PosSale sale = new PosSale(
                saleId, tenantId, companyId, UUID.randomUUID(), "VD-0001", UUID.randomUUID(),
                "Cliente Balcao", "11122233344", new BigDecimal("39.90"), BigDecimal.ZERO,
                new BigDecimal("39.90"), new BigDecimal("40.00"), new BigDecimal("0.10"),
                SaleStatus.CONCLUIDA, null, null, NfceStatus.EMITIDA,
                List.of(item), List.of(payment), UUID.randomUUID(), Instant.now(), Instant.now()
        );

        Company company = Company.create(
                tenantId, "FILIAL-01", "Livraria Filial", "Filial", "12.345.678/0002-71",
                "987654321", null, null, false,
                new Address("Rua Augusta", "500", null, "Consolação", "São Paulo", "SP", "01305100")
        );

        when(posSaleRepository.findById(saleId)).thenReturn(Optional.of(sale));
        when(fiscalRepository.findBySaleId(saleId)).thenReturn(Optional.empty());
        when(companyRepository.findById(companyId)).thenReturn(Optional.of(company));
        when(fiscalRepository.getNextInvoiceNumber(eq(tenantId), eq(company.getId()), eq("65"), eq(1)))
                .thenReturn(205L);

        when(sefazGateway.authorizeInvoice(anyString(), anyString(), eq("65"), anyString()))
                .thenReturn(SefazAuthResult.success("135260009876543", "35261112345678000271650010000002051123456781", "digest==", "<xml>nfce</xml>"));

        when(fiscalRepository.save(any(FiscalInvoice.class))).thenAnswer(i -> i.getArgument(0));

        FiscalInvoice invoice = fiscalService.emitNfceForSale(saleId, 1);

        assertNotNull(invoice);
        assertEquals(FiscalModel.NFCE_65, invoice.getModel());
        assertEquals(FiscalStatus.AUTORIZADA, invoice.getStatus());
        assertEquals("135260009876543", invoice.getProtocolNumber());

        verify(posSaleRepository).save(sale);
        verify(metricsService).recordInvoiceEmitted("65", "AUTORIZADA");
    }

    @Test
    @DisplayName("Deve emitir em contingência offline quando a SEFAZ estiver indisponível")
    void shouldEmitInContingencyWhenSefazIsUnavailable() {
        UUID saleId = UUID.randomUUID();
        PosSaleItem item = new PosSaleItem(
                UUID.randomUUID(), tenantId, saleId, UUID.randomUUID(), "LIV-02", "O Alquimista",
                1, new BigDecimal("39.90"), BigDecimal.ZERO, new BigDecimal("39.90")
        );
        PosSalePayment payment = new PosSalePayment(
                UUID.randomUUID(), tenantId, saleId, PaymentMethod.DINHEIRO, new BigDecimal("39.90")
        );
        PosSale sale = new PosSale(
                saleId, tenantId, companyId, UUID.randomUUID(), "VD-0002", UUID.randomUUID(),
                "Cliente", null, new BigDecimal("39.90"), BigDecimal.ZERO,
                new BigDecimal("39.90"), new BigDecimal("39.90"), BigDecimal.ZERO,
                SaleStatus.CONCLUIDA, null, null, NfceStatus.EMITIDA,
                List.of(item), List.of(payment), UUID.randomUUID(), Instant.now(), Instant.now()
        );

        Company company = Company.create(
                tenantId, "MATRIZ", "Livraria", "Livraria", "12.345.678/0001-90",
                "123", null, null, true,
                new Address("Av. Paulista", "1000", null, "Bela Vista", "São Paulo", "SP", "01310100")
        );

        when(posSaleRepository.findById(saleId)).thenReturn(Optional.of(sale));
        when(fiscalRepository.findBySaleId(saleId)).thenReturn(Optional.empty());
        when(companyRepository.findById(companyId)).thenReturn(Optional.of(company));
        when(fiscalRepository.getNextInvoiceNumber(any(), any(), any(), anyInt())).thenReturn(206L);

        when(sefazGateway.authorizeInvoice(anyString(), anyString(), eq("65"), anyString()))
                .thenReturn(SefazAuthResult.contingency("accessKey", "Manutenção SEFAZ", "<xml>offline</xml>"));
        when(fiscalRepository.save(any(FiscalInvoice.class))).thenAnswer(i -> i.getArgument(0));

        FiscalInvoice invoice = fiscalService.emitNfceForSale(saleId, 1);

        assertEquals(FiscalStatus.CONTINGENCIA, invoice.getStatus());
        assertEquals(NfceStatus.CONTINGENCIA_OFFLINE, sale.getNfceStatus());
        verify(metricsService).recordInvoiceEmitted("65", "CONTINGENCIA");
    }

    @Test
    @DisplayName("Venda para outro estado leva a cidade do cliente, CFOP 6108, ISBN, a forma paga e o frete dividido entre os itens")
    void interstateOrderUsesRealData() {
        UUID bookId = UUID.randomUUID();
        OrderItem book = new OrderItem(null, bookId, "LIV-01", "Livro A", 2, new BigDecimal("50.00"),
                BigDecimal.ZERO, null, "4901.99.00", "5102");
        OrderItem other = new OrderItem(null, UUID.randomUUID(), "LIV-02", "Livro B", 1, new BigDecimal("33.33"),
                new BigDecimal("3.33"), null, "4901.99.00", null);
        Order order = paidOrder("Manaus", "AM", List.of(book, other), List.of(
                payment(EcommercePaymentMethod.PIX, PaymentStatus.CANCELADO),
                payment(EcommercePaymentMethod.CREDIT_CARD, PaymentStatus.PAGO)));
        when(companyRepository.findById(companyId)).thenReturn(Optional.of(headquarters()));
        when(skuRepository.findAllByIds(anyList())).thenReturn(List.of(sku(bookId, "9788535914849", "4901.99.00")));

        fiscalService.emitNfeForOrder(order.getId(), 1);

        String xml = sentXml("55");
        assertContains(xml, "<idDest>2</idDest>", "<cMun>1302603</cMun>", "<xMun>Manaus</xMun>", "<CFOP>6108</CFOP>",
                "<cEAN>9788535914849</cEAN>", "<cEAN>SEM GTIN</cEAN>", "<tPag>03</tPag>", "<vPag>135.00</vPag>",
                // Frete de 15,00 e desconto de 10,00 divididos por 100,00 e 30,00; o segundo item já tinha 3,33 de desconto
                "<vFrete>11.54</vFrete>", "<vFrete>3.46</vFrete>", "<vFrete>15.00</vFrete>",
                "<vDesc>7.69</vDesc>", "<vDesc>5.64</vDesc>", "<vDesc>13.33</vDesc>", "<vNF>135.00</vNF>");
        assertFalse(xml.contains("<CFOP>5102</CFOP>") || xml.contains("<tPag>17</tPag>"));
    }

    @Test
    @DisplayName("Cidade que não existe no estado impede a nota em vez de sair como São Paulo")
    void unknownCityBlocksInvoice() {
        Order order = paidOrder("Tauá", "PR", List.of(new OrderItem(null, UUID.randomUUID(), "LIV-01", "Livro A", 1,
                BigDecimal.TEN, BigDecimal.ZERO, null, null, null)), List.of());
        when(companyRepository.findById(companyId)).thenReturn(Optional.of(headquarters()));

        BusinessException error = assertThrows(BusinessException.class, () -> fiscalService.emitNfeForOrder(order.getId(), 1));

        assertTrue(error.getMessage().contains("Tauá/PR"));
        verifyNoInteractions(sefazGateway);
    }

    @Test
    @DisplayName("Venda de evento sai pelo CNPJ e pela numeração da matriz, com o NCM do produto e as formas de pagamento sem o troco")
    void eventSaleIsIssuedByHeadquarters() {
        UUID mugId = UUID.randomUUID();
        UUID saleId = UUID.randomUUID();
        PosSale sale = new PosSale(
                saleId, tenantId, companyId, UUID.randomUUID(), "VD-0003", UUID.randomUUID(), null, null,
                null, BigDecimal.ZERO, null, null, null, SaleStatus.CONCLUIDA, null, null, NfceStatus.EMITIDA,
                List.of(new PosSaleItem(null, tenantId, saleId, mugId, "CANECA", "Caneca", 1, new BigDecimal("40.00"), null, null)),
                List.of(new PosSalePayment(null, tenantId, saleId, PaymentMethod.CARTAO_DEBITO, new BigDecimal("30.00")),
                        new PosSalePayment(null, tenantId, saleId, PaymentMethod.DINHEIRO, new BigDecimal("20.00"))),
                UUID.randomUUID(), Instant.now(), Instant.now());
        Company matrix = headquarters();
        when(posSaleRepository.findById(saleId)).thenReturn(Optional.of(sale));
        when(companyRepository.findById(companyId)).thenReturn(Optional.of(Company.create(
                tenantId, "EVT-01", "Feira do Livro", null, null, null, null, null, false, null)));
        when(companyRepository.findAllByTenantId(tenantId)).thenReturn(List.of(matrix));
        when(skuRepository.findAllByIds(anyList())).thenReturn(List.of(sku(mugId, null, "6912.00.00")));
        when(sefazGateway.authorizeInvoice(anyString(), anyString(), any(), anyString()))
                .thenReturn(SefazAuthResult.success("1", "chave", "digest", "<xml/>"));
        when(fiscalRepository.save(any(FiscalInvoice.class))).thenAnswer(i -> i.getArgument(0));

        FiscalInvoice invoice = fiscalService.emitNfceForSale(saleId, 1);

        assertEquals(matrix.getId(), invoice.getCompanyId());
        verify(fiscalRepository).getNextInvoiceNumber(tenantId, matrix.getId(), "65", 1);
        assertContains(sentXml("65"), "<CNPJ>12345678000190</CNPJ>", "<NCM>69120000</NCM>",
                "<tPag>04</tPag>", "<vPag>30.00</vPag>", "<tPag>01</tPag>", "<vPag>10.00</vPag>", "<vNF>40.00</vNF>");
    }

    private Order paidOrder(String city, String state, List<OrderItem> items, List<OrderPayment> payments) {
        Order order = new Order(
                UUID.randomUUID(), tenantId, "ORD-9", UUID.randomUUID(), "Ana", "ana@example.com", "12345678901", null,
                companyId, OrderStatus.PAGO, new BigDecimal("130.00"), new BigDecimal("10.00"),
                new BigDecimal("15.00"), new BigDecimal("135.00"), null, null, null, null,
                new ShippingAddress("Rua A", "1", null, "Centro", city, state, "69000000"), items, payments, null,
                Instant.now(), Instant.now(), Instant.now(), null, null, null);
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        lenient().when(sefazGateway.authorizeInvoice(anyString(), anyString(), any(), anyString()))
                .thenReturn(SefazAuthResult.success("1", "chave", "digest", "<xml/>"));
        lenient().when(fiscalRepository.save(any(FiscalInvoice.class))).thenAnswer(i -> i.getArgument(0));
        return order;
    }

    private OrderPayment payment(EcommercePaymentMethod method, PaymentStatus status) {
        return new OrderPayment(null, method, null, null, status, new BigDecimal("135.00"), 1, null, null, null, null,
                null, null, null, null, null, null);
    }

    private Company headquarters() {
        return Company.create(tenantId, "MATRIZ", "Livraria Matriz", "Livraria", "12.345.678/0001-90", "123456789", null, null,
                true, new Address("Av. Paulista", "1000", null, "Bela Vista", "São Paulo", "SP", "01310100"));
    }

    private Sku sku(UUID id, String isbn, String ncm) {
        return new Sku(id, tenantId, UUID.randomUUID(), "SKU", null, isbn, null, null, null, null, null, 0, null,
                BigDecimal.TEN, null, null, ncm, null, true, null, null, null, null, null);
    }

    private String sentXml(String model) {
        ArgumentCaptor<String> xml = ArgumentCaptor.forClass(String.class);
        verify(sefazGateway).authorizeInvoice(xml.capture(), anyString(), eq(model), eq("SP"));
        return xml.getValue();
    }

    private static void assertContains(String xml, String... parts) {
        for (String part : parts) {
            assertTrue(xml.contains(part), () -> "Faltou " + part + " em:\n" + xml);
        }
    }

    @Test
    @DisplayName("Deve cancelar NF-e autorizada com evento de cancelamento registrado na SEFAZ")
    void shouldCancelAuthorizedInvoice() {
        UUID invoiceId = UUID.randomUUID();
        FiscalInvoice invoice = FiscalInvoice.createForOrder(
                tenantId, companyId, UUID.randomUUID(), 1, 100L,
                "35261112345678000190550010000001001123456781", BigDecimal.TEN, BigDecimal.ZERO, "VENDA"
        );
        invoice.setId(invoiceId);
        invoice.authorize("135260001234567", "<xml></xml>");

        when(fiscalRepository.findById(invoiceId)).thenReturn(Optional.of(invoice));
        when(companyRepository.findById(companyId)).thenReturn(Optional.empty());
        when(sefazGateway.cancelInvoice(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(FiscalCancellationResult.success("135260009999999", invoice.getAccessKey()));
        when(fiscalRepository.save(any(FiscalInvoice.class))).thenAnswer(i -> i.getArgument(0));

        FiscalInvoice canceled = fiscalService.cancelInvoice(invoiceId, "Cancelamento solicitado pelo cliente via atendimento");

        assertNotNull(canceled);
        assertEquals(FiscalStatus.CANCELADA, canceled.getStatus());
        assertEquals("135260009999999", canceled.getProtocolNumber());

        verify(metricsService).incrementInvoicesCanceled();
        verify(auditUseCase).recordEvent(any(), any(), any(), any(), eq("FISCAL_INVOICE_CANCELLED"), any(), any(), any());
    }

    @Test
    @DisplayName("Deve consultar status do serviço SEFAZ")
    void shouldConsultSefazStatus() {
        when(sefazGateway.checkServiceStatus("SP", null))
                .thenReturn(SefazStatusResult.operational("SP", "homologation", 50L));

        SefazStatusResult status = fiscalService.consultSefazStatus("SP");

        assertTrue(status.operational());
        assertEquals(107, status.statusCode());
        assertEquals("Servico em Operacao", status.statusMessage());
    }

    @Test
    @DisplayName("Deve gerar espelho HTML do DANFE com dados do emitente e imunidade tributária")
    void shouldGenerateDanfeMirror() {
        UUID invoiceId = UUID.randomUUID();
        FiscalInvoice invoice = FiscalInvoice.createForOrder(
                tenantId, companyId, UUID.randomUUID(), 1, 100L,
                "35261112345678000190550010000001001123456781", new BigDecimal("89.90"), BigDecimal.ZERO, "VENDA"
        );
        invoice.setId(invoiceId);
        invoice.authorize("135260001234567", "<xml></xml>");

        when(fiscalRepository.findById(invoiceId)).thenReturn(Optional.of(invoice));
        when(companyRepository.findById(companyId)).thenReturn(Optional.empty());

        String html = fiscalService.generateDanfeMirror(invoiceId);

        assertNotNull(html);
        assertTrue(html.contains("DANFE"));
        assertTrue(html.contains("3526 1112 3456 7800 0190 5500 1000 0001 0011 2345 6781"));
        assertTrue(html.contains("IMUNIDADE TRIBUTÁRIA"));
    }

    @Test
    @DisplayName("Emissão automática ignora doação, pedido cancelado ou que já tem nota, mesmo rejeitada")
    void automaticEmissionSkipsCancelledOrAlreadyInvoiced() {
        UUID orderId = UUID.randomUUID();
        Order order = org.mockito.Mockito.mock(Order.class);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        when(order.getStatus()).thenReturn(OrderStatus.CANCELADO);
        fiscalService.emitNfeForPaidOrder(orderId);

        when(order.getStatus()).thenReturn(OrderStatus.PAGO);
        when(order.getOrderType()).thenReturn(com.livraria.ecommerce.domain.model.ecommerce.OrderType.DOACAO);
        fiscalService.emitNfeForPaidOrder(orderId);

        when(order.getOrderType()).thenReturn(com.livraria.ecommerce.domain.model.ecommerce.OrderType.LOJA_ONLINE);
        when(fiscalRepository.findByOrderId(orderId)).thenReturn(Optional.of(new FiscalInvoice()));
        fiscalService.emitNfeForPaidOrder(orderId);

        org.mockito.Mockito.verifyNoInteractions(sefazGateway);
    }
}
