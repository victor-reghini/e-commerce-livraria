package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.dto.ecommerce.DonationDto;
import com.livraria.ecommerce.application.dto.ecommerce.EcommerceDto;
import com.livraria.ecommerce.application.service.DonationService;
import com.livraria.ecommerce.infrastructure.security.BranchAccessDeniedException;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.user.UserRole;
import com.livraria.ecommerce.domain.model.catalog.SkuDistribution;
import com.livraria.ecommerce.domain.model.ecommerce.DonationRequest;
import com.livraria.ecommerce.domain.model.ecommerce.DonationStatus;
import com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingQuote;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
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
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DonationServiceTest {

    private final SpringDataDonationRequestRepository donations = mock(SpringDataDonationRequestRepository.class);
    private final SpringDataSkuRepository skus = mock(SpringDataSkuRepository.class);
    private final SpringDataProductRepository products = mock(SpringDataProductRepository.class);
    private final SpringDataCompanyRepository companies = mock(SpringDataCompanyRepository.class);
    private final ShippingCalculatorPort shipping = mock(ShippingCalculatorPort.class);
    private final EcommerceUseCase ecommerce = mock(EcommerceUseCase.class);
    private final OrderRepositoryPort orders = mock(OrderRepositoryPort.class);
    private final DonationService service = new DonationService(donations, skus, products, companies, shipping, ecommerce,
            orders, mock(AuditUseCase.class));

    private final UUID tenantId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final SkuJpaEntity sku = SkuJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId).productId(UUID.randomUUID())
            .skuCode("DOA-1").bindingType("BROCHURA").weightGrams(300).price(new BigDecimal("40.00")).active(true)
            .distribution(SkuDistribution.DOACAO).build();

    @BeforeEach
    void setUp() {
        when(skus.findById(sku.getId())).thenReturn(Optional.of(sku));
        when(products.findById(sku.getProductId())).thenReturn(Optional.of(ProductJpaEntity.builder().title("Livro doado").active(true).build()));
        when(companies.findAllByTenantId(tenantId)).thenReturn(List.of(CompanyJpaEntity.builder().id(companyId).headquarters(true).build()));
        when(shipping.calculate(any(), any(), any(), anyInt(), anyDouble(), anyDouble(), anyDouble(), any())).thenReturn(List.of(
                ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.PAC, "PAC", new BigDecimal("18.50"), 5)));
        when(donations.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private DonationDto.CreateRequest form(int quantity, ShippingService chosen) {
        return new DonationDto.CreateRequest(sku.getId(), quantity, "Ana", "529.982.247-25", null, "Para a escola",
                new EcommerceDto.ShippingAddressDto("Rua A", "1", null, "Centro", "Recife", "PE", "50000-000"),
                ShippingCarrier.CORREIOS, chosen);
    }

    private DonationRequestJpaEntity pending() {
        DonationRequestJpaEntity entity = DonationRequestJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId)
                .companyId(companyId).customerId(customerId).customerEmail("ana@email.com").customerDocument("52998224725")
                .skuCode("DOA-1").quantity(1).shippingAmount(new BigDecimal("18.50")).status(DonationStatus.SOLICITADA).build();
        when(donations.findByIdForUpdate(tenantId, entity.getId())).thenReturn(Optional.of(entity));
        Order order = mock(Order.class);
        when(order.getId()).thenReturn(UUID.randomUUID());
        when(order.getOrderNumber()).thenReturn("PED-DOA-1");
        when(ecommerce.createDonationOrder(any(), any())).thenReturn(order);
        return entity;
    }

    @Test
    @DisplayName("Solicitação guarda o frete calculado pelo servidor e não cria pedido")
    void requestKeepsServerFreight() {
        DonationRequest request = service.request(tenantId, customerId, "ana@email.com", form(2, ShippingService.PAC));

        assertThat(request.status()).isEqualTo(DonationStatus.SOLICITADA);
        assertThat(request.shippingAmount()).isEqualByComparingTo("18.50");
        assertThat(request.customerDocument()).isEqualTo("52998224725");
        verify(ecommerce, never()).createDonationOrder(any(), any());
    }

    @Test
    @DisplayName("Recusa livro que não é para doação, frete inexistente, documento inválido e pedido repetido")
    void refusesInvalidRequests() {
        assertThatThrownBy(() -> service.request(tenantId, customerId, "a@b.com", form(1, ShippingService.SEDEX)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("frete");

        when(donations.existsByTenantIdAndCustomerIdAndSkuIdAndStatus(tenantId, customerId, sku.getId(), DonationStatus.SOLICITADA))
                .thenReturn(true);
        assertThatThrownBy(() -> service.request(tenantId, customerId, "a@b.com", form(1, ShippingService.PAC)))
                .hasMessageContaining("já solicitou");

        sku.setDistribution(null);
        assertThatThrownBy(() -> service.request(tenantId, customerId, "a@b.com", form(1, ShippingService.PAC)))
                .hasMessageContaining("não está disponível para doação");
        sku.setDistribution(SkuDistribution.DOACAO);
        assertThatThrownBy(() -> service.request(UUID.randomUUID(), customerId, "a@b.com", form(1, ShippingService.PAC)))
                .hasMessageContaining("não está disponível para doação");
    }

    @Test
    @DisplayName("Livro digital: uma unidade, sem endereço nem frete")
    void digitalNeedsNoAddress() {
        sku.setBindingType("DIGITAL_EBOOK");
        DonationRequest request = service.request(tenantId, customerId, "ana@email.com",
                new DonationDto.CreateRequest(sku.getId(), 5, "Ana", "52998224725", null, null, null, null, null));

        assertThat(request.quantity()).isEqualTo(1);
        assertThat(request.shippingAmount()).isZero();
        assertThat(request.shippingAddress()).isNull();
    }

    @Test
    @DisplayName("Aprovar cria um único pedido, com o frete do cliente ou da loja")
    void approveCreatesOneOrder() {
        DonationRequestJpaEntity entity = pending();
        DonationRequest approved = service.approve(tenantId, entity.getId(), false, "equipe@loja.com");

        assertThat(approved.status()).isEqualTo(DonationStatus.APROVADA);
        assertThat(approved.orderId()).isNotNull();
        verify(ecommerce).createDonationOrder(any(), eq(new BigDecimal("18.50")));
        assertThatThrownBy(() -> service.approve(tenantId, entity.getId(), false, "equipe@loja.com")).hasMessageContaining("já foi respondida");
        assertThatThrownBy(() -> service.reject(tenantId, entity.getId(), "x", "equipe@loja.com")).hasMessageContaining("já foi respondida");

        service.approve(tenantId, pending().getId(), true, "equipe@loja.com");
        verify(ecommerce).createDonationOrder(any(), eq(BigDecimal.ZERO));
    }

    @Test
    @DisplayName("Cliente com boleto a prazo em aberto não ganha pedido novo")
    void lockedCustomerIsNotApproved() {
        DonationRequestJpaEntity entity = pending();
        when(orders.findOpenTermInvoices(tenantId, "52998224725"))
                .thenReturn(List.of(new OpenInvoice(UUID.randomUUID(), "PED-1", BigDecimal.TEN, LocalDate.now())));

        assertThatThrownBy(() -> service.approve(tenantId, entity.getId(), false, "equipe@loja.com")).hasMessageContaining("não quitado");
        assertThat(entity.getStatus()).isEqualTo(DonationStatus.SOLICITADA);
        verify(ecommerce, never()).createDonationOrder(any(), any());
    }

    @Test
    @DisplayName("Quem é limitado a outra filial não vê nem responde")
    void otherBranchHasNoAccess() {
        DonationRequestJpaEntity entity = pending();
        when(donations.findAllByTenantIdOrderByCreatedAtDesc(tenantId)).thenReturn(List.of(entity));
        assertThat(service.list(tenantId, null)).hasSize(1);

        UserPrincipal other = mock(UserPrincipal.class);
        when(other.getRole()).thenReturn(UserRole.ATTENDANT);
        when(other.isBranchRestricted()).thenReturn(true);
        when(other.getCompanyIds()).thenReturn(Set.of(UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(other, null, List.of()));

        assertThat(service.list(tenantId, null)).isEmpty();
        assertThatThrownBy(() -> service.approve(tenantId, entity.getId(), false, "x")).isInstanceOf(BranchAccessDeniedException.class);
    }
}
