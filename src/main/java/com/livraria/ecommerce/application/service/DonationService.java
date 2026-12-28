package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.application.dto.ecommerce.DonationDto;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.catalog.SkuDistribution;
import com.livraria.ecommerce.domain.model.ecommerce.DonationRequest;
import com.livraria.ecommerce.domain.model.ecommerce.DonationStatus;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingQuote;
import com.livraria.ecommerce.domain.model.ecommerce.TaxDocument;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.DonationUseCase;
import com.livraria.ecommerce.domain.port.in.EcommerceUseCase;
import com.livraria.ecommerce.domain.port.out.OrderRepositoryPort;
import com.livraria.ecommerce.domain.port.out.ShippingCalculatorPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CompanyJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.DonationRequestJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCompanyRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataDonationRequestRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.security.BranchAccess;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Doação de livros: o cliente solicita, a equipe aprova e só então nasce o pedido. */
@Service
public class DonationService implements DonationUseCase {

    private static final String ALREADY_REQUESTED = "Você já solicitou este livro. Aguarde a resposta da loja.";

    private final SpringDataDonationRequestRepository donationRepository;
    private final SpringDataSkuRepository skuRepository;
    private final SpringDataProductRepository productRepository;
    private final SpringDataCompanyRepository companyRepository;
    private final ShippingCalculatorPort shippingCalculator;
    private final EcommerceUseCase ecommerceUseCase;
    private final OrderRepositoryPort orderRepository;
    private final AuditUseCase auditUseCase;

    public DonationService(SpringDataDonationRequestRepository donationRepository,
                           SpringDataSkuRepository skuRepository,
                           SpringDataProductRepository productRepository,
                           SpringDataCompanyRepository companyRepository,
                           ShippingCalculatorPort shippingCalculator,
                           EcommerceUseCase ecommerceUseCase,
                           OrderRepositoryPort orderRepository,
                           AuditUseCase auditUseCase) {
        this.donationRepository = donationRepository;
        this.skuRepository = skuRepository;
        this.productRepository = productRepository;
        this.companyRepository = companyRepository;
        this.shippingCalculator = shippingCalculator;
        this.ecommerceUseCase = ecommerceUseCase;
        this.orderRepository = orderRepository;
        this.auditUseCase = auditUseCase;
    }

    private record Offer(SkuJpaEntity sku, String title, boolean digital) {}

    /** O livro, se ainda está no catálogo e disponível para doação nesta loja. */
    private Offer offer(UUID tenantId, UUID skuId) {
        SkuJpaEntity sku = skuRepository.findById(skuId)
                .filter(s -> s.getTenantId().equals(tenantId) && s.isActive() && s.getDistribution() == SkuDistribution.DOACAO)
                .orElseThrow(() -> new BusinessException("Este livro não está disponível para doação."));
        ProductJpaEntity product = productRepository.findById(sku.getProductId())
                .filter(ProductJpaEntity::isActive)
                .orElseThrow(() -> new BusinessException("Este livro não está disponível para doação."));
        return new Offer(sku, product.getTitle(), "DIGITAL_EBOOK".equalsIgnoreCase(sku.getBindingType()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ShippingQuote> quote(UUID tenantId, UUID skuId, int quantity, String zipCode) {
        Offer offer = offer(tenantId, skuId);
        if (offer.digital()) {
            throw new BusinessException("Livro digital não tem frete.");
        }
        return quote(tenantId, offer.sku(), quantity, zipCode);
    }

    // Mesmos parâmetros do frete do carrinho (EcommerceService.calculateShipping)
    private List<ShippingQuote> quote(UUID tenantId, SkuJpaEntity sku, int quantity, String zipCode) {
        String zip = zipCode.replaceAll("\\D", "");
        if (zip.length() != 8) {
            throw new BusinessException("Informe um CEP com 8 números.");
        }
        return shippingCalculator.calculate(tenantId, "01001-000", zip, sku.getWeightGrams() * quantity,
                23.0, 16.0, 2.5 * quantity, sku.getPrice().multiply(BigDecimal.valueOf(quantity)));
    }

    @Override
    @Transactional
    public DonationRequest request(UUID tenantId, UUID customerId, String customerEmail, DonationDto.CreateRequest request) {
        Offer offer = offer(tenantId, request.skuId());
        if (!TaxDocument.isValid(request.customerDocument())) {
            throw new BusinessException("CPF/CNPJ inválido.");
        }
        if (donationRepository.existsByTenantIdAndCustomerIdAndSkuIdAndStatus(
                tenantId, customerId, request.skuId(), DonationStatus.SOLICITADA)) {
            throw new BusinessException(ALREADY_REQUESTED);
        }

        DonationRequestJpaEntity entity = DonationRequestJpaEntity.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .companyId(shippingCompany(tenantId))
                .customerId(customerId)
                .customerName(request.customerName().trim())
                .customerEmail(customerEmail)
                .customerDocument(TaxDocument.normalize(request.customerDocument()))
                .customerPhone(request.customerPhone())
                .skuId(offer.sku().getId())
                .skuCode(offer.sku().getSkuCode())
                .productTitle(offer.title())
                .quantity(offer.digital() ? 1 : request.quantity())
                .digital(offer.digital())
                .message(request.message())
                .shippingAmount(BigDecimal.ZERO)
                .status(DonationStatus.SOLICITADA)
                .createdAt(Instant.now())
                .build();
        if (!offer.digital()) {
            addShipping(entity, offer.sku(), request);
        }

        try {
            donationRepository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException e) {
            // Dois envios ao mesmo tempo: o índice único segura o segundo
            throw new BusinessException(ALREADY_REQUESTED);
        }
        audit("DONATION_REQUESTED", entity, Map.of("quantity", entity.getQuantity(), "shippingAmount", entity.getShippingAmount()));
        return entity.toDomain();
    }

    private void addShipping(DonationRequestJpaEntity entity, SkuJpaEntity sku, DonationDto.CreateRequest request) {
        if (request.shippingAddress() == null) {
            throw new BusinessException("Informe o endereço de entrega.");
        }
        ShippingQuote chosen = quote(entity.getTenantId(), sku, entity.getQuantity(), request.shippingAddress().zipCode()).stream()
                .filter(q -> q.isAvailable() && q.carrier() == request.shippingCarrier() && q.service() == request.shippingService())
                .findFirst()
                .orElseThrow(() -> new BusinessException("A opção de frete escolhida não está mais disponível. Calcule o frete novamente."));
        ShippingAddress address = new ShippingAddress(request.shippingAddress().street(), request.shippingAddress().number(),
                request.shippingAddress().complement(), request.shippingAddress().neighborhood(), request.shippingAddress().city(),
                request.shippingAddress().state(), request.shippingAddress().zipCode());
        if (address.state().length() != 2) {
            throw new BusinessException("Informe o estado com a sigla de 2 letras.");
        }
        entity.setShippingCarrier(chosen.carrier());
        entity.setShippingService(chosen.service());
        entity.setShippingAmount(chosen.price());
        entity.setAddressStreet(address.street());
        entity.setAddressNumber(address.number());
        entity.setAddressComplement(address.complement());
        entity.setAddressNeighborhood(address.neighborhood());
        entity.setAddressCity(address.city());
        entity.setAddressState(address.state());
        entity.setAddressZip(address.zipCode());
    }

    /** A matriz expede os pedidos da loja online, como no checkout. */
    private UUID shippingCompany(UUID tenantId) {
        List<CompanyJpaEntity> companies = companyRepository.findAllByTenantId(tenantId);
        return companies.stream().filter(CompanyJpaEntity::isHeadquarters).findFirst()
                .or(() -> companies.stream().findFirst())
                .map(CompanyJpaEntity::getId)
                .orElseThrow(() -> new BusinessException("Nenhuma empresa configurada para expedição."));
    }

    @Override
    @Transactional(readOnly = true)
    public List<DonationRequest> listByCustomer(UUID tenantId, UUID customerId) {
        return donationRepository.findAllByTenantIdAndCustomerIdOrderByCreatedAtDesc(tenantId, customerId).stream()
                .map(DonationRequestJpaEntity::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<DonationRequest> list(UUID tenantId, DonationStatus status) {
        List<DonationRequestJpaEntity> found = status == null
                ? donationRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId)
                : donationRepository.findAllByTenantIdAndStatusOrderByCreatedAtDesc(tenantId, status);
        return found.stream().filter(d -> BranchAccess.allows(d.getCompanyId())).map(DonationRequestJpaEntity::toDomain).toList();
    }

    @Override
    @Transactional
    public DonationRequest approve(UUID tenantId, UUID requestId, boolean storePaysShipping, String decidedBy) {
        DonationRequestJpaEntity entity = pendingForUpdate(tenantId, requestId);
        if (!orderRepository.findOpenTermInvoices(tenantId, entity.getCustomerDocument()).isEmpty()) {
            throw new BusinessException("Este cliente tem boleto a prazo não quitado e não pode ter novos pedidos até a quitação.");
        }
        Order order = ecommerceUseCase.createDonationOrder(entity.toDomain(),
                storePaysShipping ? BigDecimal.ZERO : entity.getShippingAmount());
        decide(entity, DonationStatus.APROVADA, decidedBy);
        entity.setOrderId(order.getId());
        donationRepository.save(entity);
        audit("DONATION_APPROVED", entity, Map.of("orderNumber", order.getOrderNumber(), "storePaysShipping", storePaysShipping));
        return entity.toDomain();
    }

    @Override
    @Transactional
    public DonationRequest reject(UUID tenantId, UUID requestId, String reason, String decidedBy) {
        DonationRequestJpaEntity entity = pendingForUpdate(tenantId, requestId);
        decide(entity, DonationStatus.RECUSADA, decidedBy);
        entity.setRejectionReason(reason.trim());
        donationRepository.save(entity);
        audit("DONATION_REJECTED", entity, Map.of("reason", entity.getRejectionReason()));
        return entity.toDomain();
    }

    private DonationRequestJpaEntity pendingForUpdate(UUID tenantId, UUID requestId) {
        DonationRequestJpaEntity entity = donationRepository.findByIdForUpdate(tenantId, requestId)
                .orElseThrow(() -> new EntityNotFoundException("Solicitação de doação não encontrada: " + requestId));
        BranchAccess.require(entity.getCompanyId());
        if (entity.getStatus() != DonationStatus.SOLICITADA) {
            throw new BusinessException("Esta solicitação já foi respondida.");
        }
        return entity;
    }

    private static void decide(DonationRequestJpaEntity entity, DonationStatus status, String decidedBy) {
        entity.setStatus(status);
        entity.setDecidedBy(decidedBy);
        entity.setDecidedAt(Instant.now());
    }

    private void audit(String action, DonationRequestJpaEntity entity, Map<String, Object> details) {
        Map<String, Object> all = new HashMap<>(details);
        all.put("skuCode", entity.getSkuCode());
        all.put("customerEmail", entity.getCustomerEmail());
        auditUseCase.recordEvent(action, "DONATION_REQUEST", entity.getId().toString(), all);
    }
}
