package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.domain.model.ecommerce.OrderType;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.catalog.Gtin;
import com.livraria.ecommerce.domain.model.catalog.Sku;
import com.livraria.ecommerce.domain.model.company.Address;
import com.livraria.ecommerce.domain.model.company.Company;
import com.livraria.ecommerce.domain.model.company.Municipality;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderItem;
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
import com.livraria.ecommerce.domain.model.pos.SaleStatus;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.FiscalUseCase;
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
import com.livraria.ecommerce.infrastructure.security.BranchAccess;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class FiscalService implements FiscalUseCase {

    private static final Logger log = LoggerFactory.getLogger(FiscalService.class);
    private static final List<NfeXmlBuilder.FiscalPayment> NO_PAYMENT =
            List.of(new NfeXmlBuilder.FiscalPayment("90", BigDecimal.ZERO, false, null));

    private final FiscalRepositoryPort fiscalRepository;
    private final SefazGatewayPort sefazGateway;
    private final SefazAccessKeyGenerator accessKeyGenerator;
    private final NfeXmlBuilder nfeXmlBuilder;
    private final DanfeHtmlGenerator danfeHtmlGenerator;
    private final OrderRepositoryPort orderRepository;
    private final PosSaleRepositoryPort posSaleRepository;
    private final CompanyRepositoryPort companyRepository;
    private final SkuRepositoryPort skuRepository;
    private final AuditUseCase auditUseCase;
    private final ObservabilityMetricsService metricsService;

    public FiscalService(
            FiscalRepositoryPort fiscalRepository,
            SefazGatewayPort sefazGateway,
            SefazAccessKeyGenerator accessKeyGenerator,
            NfeXmlBuilder nfeXmlBuilder,
            DanfeHtmlGenerator danfeHtmlGenerator,
            OrderRepositoryPort orderRepository,
            PosSaleRepositoryPort posSaleRepository,
            CompanyRepositoryPort companyRepository,
            SkuRepositoryPort skuRepository,
            AuditUseCase auditUseCase,
            ObservabilityMetricsService metricsService) {
        this.fiscalRepository = fiscalRepository;
        this.sefazGateway = sefazGateway;
        this.accessKeyGenerator = accessKeyGenerator;
        this.nfeXmlBuilder = nfeXmlBuilder;
        this.danfeHtmlGenerator = danfeHtmlGenerator;
        this.orderRepository = orderRepository;
        this.posSaleRepository = posSaleRepository;
        this.companyRepository = companyRepository;
        this.skuRepository = skuRepository;
        this.auditUseCase = auditUseCase;
        this.metricsService = metricsService;
    }

    @Override
    @Transactional
    public FiscalInvoice emitNfeForOrder(UUID orderId, int series) {
        // A trava impede duas notas para o mesmo pedido (emissão manual e automática ao mesmo tempo)
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new EntityNotFoundException("Pedido não encontrado: " + orderId));
        BranchAccess.require(order.getOriginCompanyId());

        if (order.getStatus() == OrderStatus.CANCELADO) {
            throw new BusinessException("Não é permitido emitir NF-e para pedidos cancelados.");
        }

        // Idempotência: verificar se já existe NF-e autorizada para o pedido
        Optional<FiscalInvoice> existingOpt = fiscalRepository.findByOrderId(orderId);
        if (existingOpt.isPresent() && existingOpt.get().getStatus() == FiscalStatus.AUTORIZADA) {
            return existingOpt.get();
        }

        UUID tenantId = order.getTenantId();
        Company company = resolveIssuer(tenantId, order.getOriginCompanyId());

        Municipality emitterCity = cityOf(company);
        int effectiveSeries = series > 0 ? series : 1;
        long invoiceNumber = fiscalRepository.getNextInvoiceNumber(tenantId, company.getId(), "55", effectiveSeries);

        String accessKey = accessKeyGenerator.generateKey(
                emitterCity.stateCode(),
                LocalDate.now(),
                company.getCnpj(),
                "55",
                effectiveSeries,
                invoiceNumber,
                1 // Emissão Normal
        );

        // Mapeamento de itens para NF-e
        List<NfeXmlBuilder.FiscalItem> fiscalItems = new ArrayList<>();
        int itemIndex = 1;
        Map<UUID, Sku> skus = skusById(order.getItems().stream().map(OrderItem::getSkuId));
        for (OrderItem oi : order.getItems()) {
            fiscalItems.add(new NfeXmlBuilder.FiscalItem(
                    itemIndex++,
                    oi.getSkuCode(),
                    Gtin.of(skus.get(oi.getSkuId())),
                    oi.getProductTitle(),
                    oi.getNcm() != null ? oi.getNcm() : "49019900", // NCM de Livro
                    oi.getCfop(),
                    "UN",
                    oi.getQuantity(),
                    oi.getUnitPrice(),
                    oi.getTotal(),
                    oi.getDiscount()
            ));
        }

        // Partes: Emitente e Destinatário
        NfeXmlBuilder.FiscalParty emitter = mapEmitterParty(company, emitterCity);
        NfeXmlBuilder.FiscalParty recipient = mapRecipient(order);

        String natureOfOp = "VENDA DE MERCADORIAS E-COMMERCE";
        String nfeXml = nfeXmlBuilder.buildNfeXml(
                accessKey,
                "55",
                effectiveSeries,
                invoiceNumber,
                natureOfOp,
                1,
                false, // E-commerce = não presencial
                emitter,
                recipient,
                fiscalItems,
                order.getShippingAmount(),
                order.getDiscount(),
                order.getTotalAmount(),
                paymentsOf(order)
        );

        // Transmissão para SEFAZ
        SefazAuthResult authResult = sefazGateway.authorizeInvoice(nfeXml, accessKey, "55", emitterCity.state());

        // Nota cancelada fica no histórico como está: a venda ganha outra, com número novo
        FiscalInvoice invoice = existingOpt.filter(i -> i.getStatus() != FiscalStatus.CANCELADA).orElseGet(() -> FiscalInvoice.createForOrder(
                tenantId,
                company.getId(),
                orderId,
                effectiveSeries,
                invoiceNumber,
                accessKey,
                order.getTotalAmount(),
                order.getDiscount(),
                natureOfOp
        ));
        invoice.setSeries(effectiveSeries);
        invoice.setInvoiceNumber(invoiceNumber);
        invoice.setAccessKey(accessKey);

        if (authResult.authorized()) {
            invoice.authorize(authResult.protocolNumber(), authResult.rawXml());
        } else if (authResult.contingency()) {
            invoice.markAsContingency(authResult.rawXml(), authResult.statusMessage());
        } else {
            invoice.reject(authResult.statusMessage());
        }

        FiscalInvoice saved = fiscalRepository.save(invoice);
        metricsService.recordInvoiceEmitted("55", saved.getStatus().name());

        auditUseCase.recordEvent(
                null,
                "system@livraria.com",
                "SYSTEM",
                "127.0.0.1",
                "FISCAL_NFE_EMITTED",
                "FISCAL_INVOICE",
                (saved.getId() != null ? saved.getId() : invoice.getId()).toString(),
                Map.of("orderId", orderId.toString(), "accessKey", accessKey, "status", saved.getStatus().name())
        );

        log.info("NF-e Modelo 55 emitida para o Pedido {}: Chave={}, Status={}", order.getOrderNumber(), accessKey, saved.getStatus());
        return saved;
    }

    @Override
    @Transactional
    public void emitNfeForPaidOrder(UUID orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new EntityNotFoundException("Pedido não encontrado: " + orderId));
        if (order.getStatus() == OrderStatus.CANCELADO) {
            log.warn("NF-e automática ignorada: pedido {} foi cancelado", order.getOrderNumber());
            return;
        }
        // Doação tem CFOP e valor próprios, que dependem do contador: a nota não sai sozinha
        if (order.getOrderType() == OrderType.DOACAO) {
            log.info("NF-e automática ignorada: pedido {} é uma doação", order.getOrderNumber());
            return;
        }
        // Nota rejeitada, cancelada ou em contingência exige decisão de uma pessoa
        if (fiscalRepository.findByOrderId(orderId).isPresent()) {
            log.info("NF-e automática ignorada: pedido {} já tem nota", order.getOrderNumber());
            return;
        }
        emitNfeForOrder(orderId, 1);
    }

    @Override
    @Transactional
    public FiscalInvoice emitNfceForSale(UUID saleId, int series) {
        PosSale sale = posSaleRepository.findById(saleId)
                .orElseThrow(() -> new EntityNotFoundException("Venda PDV não encontrada: " + saleId));
        BranchAccess.require(sale.getCompanyId());

        if (sale.getStatus() == SaleStatus.CANCELADA) {
            throw new BusinessException("Não é permitido emitir NFC-e para vendas canceladas.");
        }

        Optional<FiscalInvoice> existingOpt = fiscalRepository.findBySaleId(saleId);
        if (existingOpt.isPresent() && existingOpt.get().getStatus() == FiscalStatus.AUTORIZADA) {
            return existingOpt.get();
        }

        UUID tenantId = sale.getTenantId();
        Company company = resolveIssuer(tenantId, sale.getCompanyId());

        Municipality emitterCity = cityOf(company);
        int effectiveSeries = series > 0 ? series : 1;
        long invoiceNumber = fiscalRepository.getNextInvoiceNumber(tenantId, company.getId(), "65", effectiveSeries);

        String accessKey = accessKeyGenerator.generateKey(
                emitterCity.stateCode(),
                LocalDate.now(),
                company.getCnpj(),
                "65",
                effectiveSeries,
                invoiceNumber,
                1 // Emissão Normal NFC-e
        );

        List<NfeXmlBuilder.FiscalItem> fiscalItems = new ArrayList<>();
        int itemIndex = 1;
        Map<UUID, Sku> skus = skusById(sale.getItems().stream().map(PosSaleItem::getSkuId));
        for (PosSaleItem si : sale.getItems()) {
            Sku sku = skus.get(si.getSkuId());
            fiscalItems.add(new NfeXmlBuilder.FiscalItem(
                    itemIndex++,
                    si.getSkuCode(),
                    Gtin.of(sku),
                    si.getTitle(),
                    sku != null ? sku.getNcm() : null,
                    sku != null ? sku.getCfop() : null,
                    "UN",
                    si.getQuantity(),
                    si.getUnitPrice(),
                    si.getSubtotal(),
                    si.getDiscount()
            ));
        }

        NfeXmlBuilder.FiscalParty emitter = mapEmitterParty(company, emitterCity);
        NfeXmlBuilder.FiscalParty recipient = null;
        if (sale.getCustomerCpfCnpj() != null && !sale.getCustomerCpfCnpj().isBlank()) {
            recipient = new NfeXmlBuilder.FiscalParty(
                    sale.getCustomerName() != null ? sale.getCustomerName() : "CONSUMIDOR",
                    sale.getCustomerCpfCnpj(),
                    "ISENTO",
                    null, null, null, null, null, null, null, null
            );
        }

        String nfceXml = nfeXmlBuilder.buildNfeXml(
                accessKey,
                "65",
                effectiveSeries,
                invoiceNumber,
                "VENDA A CONSUMIDOR FINAL PDV",
                1,
                true, // PDV = presencial
                emitter,
                recipient,
                fiscalItems,
                null,
                sale.getDiscount(),
                sale.getTotal(),
                paymentsOf(sale)
        );

        SefazAuthResult authResult = sefazGateway.authorizeInvoice(nfceXml, accessKey, "65", emitterCity.state());

        // Nota cancelada fica no histórico como está: a venda ganha outra, com número novo
        FiscalInvoice invoice = existingOpt.filter(i -> i.getStatus() != FiscalStatus.CANCELADA).orElseGet(() -> FiscalInvoice.createForPosSale(
                tenantId,
                company.getId(),
                saleId,
                effectiveSeries,
                invoiceNumber,
                accessKey,
                sale.getTotal(),
                sale.getDiscount()
        ));
        invoice.setSeries(effectiveSeries);
        invoice.setInvoiceNumber(invoiceNumber);
        invoice.setAccessKey(accessKey);

        if (authResult.authorized()) {
            invoice.authorize(authResult.protocolNumber(), authResult.rawXml());
            sale.setNfceData(accessKey, authResult.rawXml(), NfceStatus.EMITIDA);
        } else if (authResult.contingency()) {
            invoice.markAsContingency(authResult.rawXml(), authResult.statusMessage());
            sale.setNfceData(accessKey, authResult.rawXml(), NfceStatus.CONTINGENCIA_OFFLINE);
        } else {
            invoice.reject(authResult.statusMessage());
        }

        posSaleRepository.save(sale);
        FiscalInvoice saved = fiscalRepository.save(invoice);
        metricsService.recordInvoiceEmitted("65", saved.getStatus().name());

        auditUseCase.recordEvent(
                null,
                "cashier@livraria.com",
                "CASHIER",
                "127.0.0.1",
                "FISCAL_NFCE_EMITTED",
                "FISCAL_INVOICE",
                (saved.getId() != null ? saved.getId() : invoice.getId()).toString(),
                Map.of("saleId", saleId.toString(), "accessKey", accessKey, "status", saved.getStatus().name())
        );

        log.info("NFC-e Modelo 65 emitida para Venda PDV {}: Chave={}, Status={}", sale.getSaleNumber(), accessKey, saved.getStatus());
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public FiscalInvoice findById(UUID id) {
        FiscalInvoice invoice = fiscalRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Nota fiscal não encontrada: " + id));
        BranchAccess.require(invoice.getCompanyId());
        return invoice;
    }

    @Override
    @Transactional(readOnly = true)
    public FiscalInvoice findByAccessKey(String accessKey) {
        FiscalInvoice invoice = fiscalRepository.findByAccessKey(accessKey)
                .orElseThrow(() -> new EntityNotFoundException("Nota fiscal não encontrada para a chave de acesso: " + accessKey));
        BranchAccess.require(invoice.getCompanyId());
        return invoice;
    }

    @Override
    @Transactional(readOnly = true)
    public String getInvoiceXml(UUID id) {
        FiscalInvoice invoice = findById(id);
        if (invoice.getXmlPayload() == null || invoice.getXmlPayload().isBlank()) {
            throw new BusinessException("XML do documento fiscal não disponível para download.");
        }
        return invoice.getXmlPayload();
    }

    @Override
    @Transactional(readOnly = true)
    public String generateDanfeMirror(UUID id) {
        FiscalInvoice invoice = findById(id);
        Company company = companyRepository.findById(invoice.getCompanyId()).orElse(null);
        String companyName = company != null ? company.getName() : "Livraria & E-Commerce Platform";
        String companyCnpj = company != null ? company.getCnpj() : "00.000.000/0001-91";
        return danfeHtmlGenerator.generateHtml(invoice, companyName, companyCnpj);
    }

    @Override
    @Transactional
    public FiscalInvoice cancelInvoice(UUID id, String reason) {
        FiscalInvoice invoice = findById(id);
        Company company = companyRepository.findById(invoice.getCompanyId()).orElse(null);
        String uf = (company != null && company.getAddress() != null) ? company.getAddress().state() : "SP";

        FiscalCancellationResult result = sefazGateway.cancelInvoice(
                invoice.getAccessKey(),
                invoice.getProtocolNumber(),
                reason,
                uf
        );

        if (!result.success()) {
            throw new BusinessException("Rejeição SEFAZ ao cancelar nota fiscal: " + result.statusMessage());
        }

        invoice.cancel(result.protocolNumber(), reason);
        FiscalInvoice saved = fiscalRepository.save(invoice);
        metricsService.incrementInvoicesCanceled();

        auditUseCase.recordEvent(
                null,
                "operator@livraria.com",
                "OPERATOR",
                "127.0.0.1",
                "FISCAL_INVOICE_CANCELLED",
                "FISCAL_INVOICE",
                saved.getId().toString(),
                Map.of(
                        "accessKey", saved.getAccessKey(),
                        "reason", reason != null ? reason : "",
                        "protocol", result.protocolNumber() != null ? result.protocolNumber() : ""
                )
        );

        return saved;
    }

    @Override
    public SefazStatusResult consultSefazStatus(String uf) {
        return sefazGateway.checkServiceStatus(uf != null ? uf : "SP", null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FiscalInvoice> listInvoices(int page, int size) {
        UUID tenantId = TenantContext.getTenantId()
                .orElse(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        UserPrincipal restricted = BranchAccess.restrictedUser();
        return restricted != null
                ? fiscalRepository.findAllByCompanies(tenantId, restricted.getCompanyIds(), page, size)
                : fiscalRepository.findAllByTenant(tenantId, page, size);
    }

    @Override
    @Transactional(readOnly = true)
    public HistoryPage<FiscalInvoice, FiscalStatus> searchInvoices(DateRange period, FiscalModel model, FiscalStatus status,
                                                                   PageSlice slice) {
        return fiscalRepository.search(TenantContext.resolve(null), period, model, status, BranchAccess.restrictedCompanyIds(), slice);
    }

    @Override
    @Transactional(readOnly = true)
    public HistoryPage<Order, OrderStatus> listOrdersAwaitingInvoice(PageSlice slice) {
        return orderRepository.findAwaitingInvoice(TenantContext.resolve(null), BranchAccess.restrictedCompanyIds(), slice);
    }

    /** Quem assina a nota. Evento não tem CNPJ próprio: a nota sai pela matriz, com a numeração dela. */
    private Company resolveIssuer(UUID tenantId, UUID originCompanyId) {
        return Optional.ofNullable(originCompanyId)
                .flatMap(companyRepository::findById)
                .filter(FiscalService::hasCnpj)
                .or(() -> companyRepository.findAllByTenantId(tenantId).stream()
                        .filter(c -> c.isHeadquarters() && hasCnpj(c))
                        .findFirst())
                .orElseThrow(() -> new BusinessException("Cadastre o CNPJ da matriz antes de emitir a nota fiscal."));
    }

    private static boolean hasCnpj(Company company) {
        return company.getCnpj() != null && !company.getCnpj().isBlank();
    }

    private static Municipality cityOf(Company company) {
        Address address = company.getAddress();
        return Optional.ofNullable(address)
                .flatMap(a -> Municipality.find(a.city(), a.state()))
                .orElseThrow(() -> new BusinessException("Corrija a cidade e o estado no cadastro da filial '"
                        + company.getName() + "' antes de emitir a nota fiscal."));
    }

    private NfeXmlBuilder.FiscalParty mapEmitterParty(Company company, Municipality city) {
        Address address = company.getAddress();
        return new NfeXmlBuilder.FiscalParty(
                company.getName(),
                company.getCnpj(),
                company.getStateRegistration() != null ? company.getStateRegistration() : "ISENTO",
                address.street(),
                address.number(),
                address.complement(),
                address.neighborhood(),
                city.name(),
                city.code(),
                city.state(),
                address.zipCode()
        );
    }

    private static NfeXmlBuilder.FiscalParty mapRecipient(Order order) {
        ShippingAddress address = order.getShippingAddress();
        if (address == null) {
            return new NfeXmlBuilder.FiscalParty(order.getCustomerName(), order.getCustomerDocument(), "ISENTO",
                    null, null, null, null, null, null, null, null);
        }
        Municipality city = Municipality.find(address.city(), address.state())
                .orElseThrow(() -> new BusinessException("A cidade '" + address.city() + "/" + address.state() + "' do pedido "
                        + order.getOrderNumber() + " não existe na tabela do IBGE, exigida na nota fiscal."));
        return new NfeXmlBuilder.FiscalParty(order.getCustomerName(), order.getCustomerDocument(), "ISENTO",
                address.street(), address.number(), address.complement(), address.neighborhood(),
                city.name(), city.code(), city.state(), address.zipCode());
    }

    private Map<UUID, Sku> skusById(Stream<UUID> skuIds) {
        return skuRepository.findAllByIds(skuIds.filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Sku::getId, Function.identity()));
    }

    /** Vale o que foi pago; sem nada pago, o que está pendente (venda a prazo). Recusado, cancelado e estornado não contam. */
    private static List<NfeXmlBuilder.FiscalPayment> paymentsOf(Order order) {
        for (PaymentStatus status : List.of(PaymentStatus.PAGO, PaymentStatus.PENDENTE)) {
            List<NfeXmlBuilder.FiscalPayment> payments = order.getPayments().stream()
                    .filter(p -> p.getStatus() == status)
                    .map(p -> new NfeXmlBuilder.FiscalPayment(
                            switch (p.getPaymentMethod()) {
                                case PIX -> "17";
                                case CREDIT_CARD -> "03";
                                case BOLETO, FATURAMENTO_A_PRAZO -> "15";
                            },
                            p.getAmount(), p.getPaymentMethod() == EcommercePaymentMethod.FATURAMENTO_A_PRAZO, null))
                    .toList();
            if (!payments.isEmpty()) {
                return payments;
            }
        }
        return NO_PAYMENT;
    }

    /** Sem o troco: a soma precisa ser igual ao total da nota. */
    private static List<NfeXmlBuilder.FiscalPayment> paymentsOf(PosSale sale) {
        List<NfeXmlBuilder.FiscalPayment> payments = sale.netPayments().entrySet().stream()
                .filter(e -> e.getValue().signum() > 0)
                .map(e -> new NfeXmlBuilder.FiscalPayment(
                        switch (e.getKey()) {
                            case DINHEIRO -> "01";
                            case PIX -> "17";
                            case CARTAO_DEBITO -> "04";
                            case CARTAO_CREDITO -> "03";
                            case OUTRO -> "99";
                        },
                        e.getValue(), false, e.getKey() == PaymentMethod.OUTRO ? e.getKey().getLabel() : null))
                .toList();
        return payments.isEmpty() ? NO_PAYMENT : payments;
    }
}
