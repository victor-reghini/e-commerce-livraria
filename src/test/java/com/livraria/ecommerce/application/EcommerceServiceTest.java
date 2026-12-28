package com.livraria.ecommerce.application;

import java.time.LocalDate;
import com.livraria.ecommerce.domain.model.catalog.SkuDistribution;
import com.livraria.ecommerce.domain.model.ecommerce.OrderType;
import com.livraria.ecommerce.domain.model.ecommerce.DonationRequest;
import com.livraria.ecommerce.domain.exception.BusinessException;
import tools.jackson.databind.ObjectMapper;
import com.livraria.ecommerce.application.dto.ecommerce.EcommerceDto;
import com.livraria.ecommerce.application.service.EcommerceService;
import com.livraria.ecommerce.domain.model.catalog.Promotion;
import com.livraria.ecommerce.domain.model.ecommerce.Cart;
import com.livraria.ecommerce.domain.model.ecommerce.ChargeCancellation;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentTransactionResult;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingQuote;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import com.livraria.ecommerce.domain.port.out.CartRepositoryPort;
import com.livraria.ecommerce.domain.port.out.OrderNumberPort;
import com.livraria.ecommerce.domain.port.out.OrderRepositoryPort;
import com.livraria.ecommerce.domain.port.out.PagarmeGatewayPort;
import com.livraria.ecommerce.domain.port.out.PaymentEventPublisherPort;
import com.livraria.ecommerce.domain.port.out.ShippingCalculatorPort;
import com.livraria.ecommerce.domain.port.out.WebhookEventRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CompanyJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.StockItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCompanyRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockMovementRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EcommerceServiceTest {

    @Mock private CartRepositoryPort cartRepository;
    @Mock private OrderRepositoryPort orderRepository;
    @Mock private OrderNumberPort orderNumbers;
    @Mock private WebhookEventRepositoryPort webhookRepository;
    @Mock private PagarmeGatewayPort pagarmeGateway;
    @Mock private ShippingCalculatorPort shippingCalculator;
    @Mock private SpringDataSkuRepository skuRepository;
    @Mock private SpringDataProductRepository productRepository;
    @Mock private SpringDataStockItemRepository stockItemRepository;
    @Mock private SpringDataStockMovementRepository stockMovementRepository;
    @Mock private SpringDataCompanyRepository companyRepository;
    @Mock private PaymentEventPublisherPort paymentEventPublisher;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private EcommerceService ecommerceService;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();
    private final UUID productId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        lenient().when(orderNumbers.next(any(), any())).thenAnswer(i -> i.getArgument(1) + "-20261228-00001");
        ecommerceService = new EcommerceService(
                cartRepository, orderRepository, orderNumbers, webhookRepository, pagarmeGateway,
                shippingCalculator, skuRepository, productRepository, stockItemRepository,
                stockMovementRepository, companyRepository, paymentEventPublisher, objectMapper,
                new TransactionTemplate(mock(PlatformTransactionManager.class))
        );
        // O pedido relido com trava é o último que foi salvo
        lenient().when(orderRepository.save(any(Order.class))).thenAnswer(i -> {
            Order saved = i.getArgument(0);
            lenient().when(orderRepository.findByIdForUpdate(saved.getId())).thenReturn(Optional.of(saved));
            return saved;
        });
    }

    @Test
    @DisplayName("Deve adicionar item ao carrinho de compras")
    void shouldAddItemToCart() {
        Cart cart = Cart.createNew(tenantId, "sess_1", null);
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(any(Cart.class))).thenAnswer(invocation -> invocation.getArgument(0));

        SkuJpaEntity sku = SkuJpaEntity.builder().id(skuId).productId(productId).skuCode("SKU-1").price(new BigDecimal("99.90")).active(true).build();
        ProductJpaEntity prod = ProductJpaEntity.builder().id(productId).title("Clean Architecture").active(true).build();
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(sku));
        when(productRepository.findById(productId)).thenReturn(Optional.of(prod));

        Cart updated = ecommerceService.addItemToCart(tenantId, "sess_1", null, skuId, 2);

        assertThat(updated.calculateTotalItems()).isEqualTo(2);
        assertThat(updated.calculateSubtotal()).isEqualByComparingTo(new BigDecimal("199.80"));
        verify(cartRepository).save(any(Cart.class));
    }

    @Test
    @DisplayName("Quem entra com a compra em andamento leva o carrinho de visitante para a conta (e ele deixa de ser visível sem login)")
    void loginAdoptsGuestCart() {
        UUID customerId = UUID.randomUUID();
        Cart guest = Cart.createNew(tenantId, "sess_1", null);
        guest.addItem(skuId, "SKU-1", "Livro", 2, new BigDecimal("50.00"));
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(guest));
        when(cartRepository.findByTenantIdAndCustomerId(tenantId, customerId)).thenReturn(Optional.empty());
        when(cartRepository.save(any(Cart.class))).thenAnswer(i -> i.getArgument(0));

        Cart cart = ecommerceService.getOrCreateCart(tenantId, "sess_1", customerId);

        assertThat(cart.getCustomerId()).isEqualTo(customerId);
        assertThat(cart.calculateTotalItems()).isEqualTo(2);
        assertThat(guest.isEmpty()).isTrue();
    }

    @Test
    @DisplayName("Carrinho da conta que já tem itens não é misturado com o de visitante")
    void loginKeepsExistingCustomerCart() {
        UUID customerId = UUID.randomUUID();
        Cart guest = Cart.createNew(tenantId, "sess_1", null);
        guest.addItem(skuId, "SKU-1", "Livro", 2, new BigDecimal("50.00"));
        Cart own = Cart.createNew(tenantId, "outra", customerId);
        own.addItem(UUID.randomUUID(), "SKU-2", "Outro", 1, new BigDecimal("10.00"));
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(guest));
        when(cartRepository.findByTenantIdAndCustomerId(tenantId, customerId)).thenReturn(Optional.of(own));

        assertThat(ecommerceService.getOrCreateCart(tenantId, "sess_1", customerId).calculateTotalItems()).isEqualTo(1);
        assertThat(guest.calculateTotalItems()).isEqualTo(2);
    }

    @Test
    @DisplayName("Deve calcular cotações de frete para carrinho com itens")
    void shouldCalculateShipping() {
        Cart cart = Cart.createNew(tenantId, "sess_1", null);
        cart.addItem(skuId, "SKU-1", "Livro", 1, new BigDecimal("50.00"));
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(cart));

        CompanyJpaEntity matriz = CompanyJpaEntity.builder().id(companyId).name("Matriz").headquarters(true).build();
        when(companyRepository.findAllByTenantId(tenantId)).thenReturn(List.of(matriz));

        SkuJpaEntity sku = SkuJpaEntity.builder().id(skuId).weightGrams(500).build();
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(sku));
        when(skuRepository.findSellableIds(any())).thenReturn(List.of(skuId));

        List<ShippingQuote> quotes = List.of(
                ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.SEDEX, "SEDEX", new BigDecimal("25.00"), 2),
                ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.PAC, "PAC", new BigDecimal("15.00"), 6)
        );
        when(shippingCalculator.calculate(any(), any(), any(), anyInt(), anyDouble(), anyDouble(), anyDouble(), any()))
                .thenReturn(quotes);

        List<ShippingQuote> result = ecommerceService.calculateShipping(tenantId, "01310-100", "sess_1", null);
        assertThat(result).hasSize(2);
    }

    @Test
    @DisplayName("Deve realizar Checkout com PIX gerando reserva de estoque e status AGUARDANDO_PAGAMENTO")
    void shouldCheckoutWithPix() {
        Cart cart = Cart.createNew(tenantId, "sess_1", null);
        cart.addItem(skuId, "SKU-1", "Livro", 1, new BigDecimal("80.00"));
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(cart));

        CompanyJpaEntity matriz = CompanyJpaEntity.builder().id(companyId).name("Matriz").headquarters(true).build();
        when(companyRepository.findAllByTenantId(tenantId)).thenReturn(List.of(matriz));

        StockItemJpaEntity stock = StockItemJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId)
                .companyId(companyId).skuId(skuId).quantity(10).reservedQuantity(0).build();
        when(stockItemRepository.findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, skuId)).thenReturn(Optional.of(stock));

        SkuJpaEntity sku = SkuJpaEntity.builder().id(skuId).skuCode("SKU-1").price(new BigDecimal("80.00")).weightGrams(400).build();
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(sku));
        when(skuRepository.findSellableIds(any())).thenReturn(List.of(skuId));

        when(shippingCalculator.calculate(any(), any(), any(), anyInt(), anyDouble(), anyDouble(), anyDouble(), any()))
                .thenReturn(List.of(ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.SEDEX, "SEDEX", new BigDecimal("20.00"), 2)));

        when(pagarmeGateway.charge(any(), any(), any()))
                .thenReturn(PaymentTransactionResult.pix("tx_pix_999", new BigDecimal("100.00"), "qr_url", "copia_cola_123"));

        EcommerceDto.ShippingAddressDto addr = new EcommerceDto.ShippingAddressDto(
                "Rua A", "10", null, "Bairro", "Cidade", "SP", "01001-000");
        EcommerceDto.CheckoutRequest request = new EcommerceDto.CheckoutRequest(
                "sess_1", "Cliente", "cliente@email.com", "123.456.789-00",
                null, addr, ShippingCarrier.CORREIOS, ShippingService.SEDEX,
                EcommercePaymentMethod.PIX, 1, null, "Obs", new BigDecimal("100.00"));

        Order order = ecommerceService.checkout(tenantId, null, request);
        assertThat(order.getOrderNumber()).isEqualTo("PED-20261228-00001");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.AGUARDANDO_PAGAMENTO);
        assertThat(order.getTotalAmount()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(stock.getReservedQuantity()).isEqualTo(1); // Estoque reservado para PIX
        verifyNoInteractions(paymentEventPublisher);
        verify(stockItemRepository).save(stock);
    }

    @Test
    @DisplayName("Deve realizar Checkout com Cartão de Crédito aprovando pagamento e baixando estoque imediatamente")
    void shouldCheckoutWithCreditCardApproved() {
        Cart cart = Cart.createNew(tenantId, "sess_1", null);
        cart.addItem(skuId, "SKU-1", "Livro", 1, new BigDecimal("100.00"));
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(cart));

        CompanyJpaEntity matriz = CompanyJpaEntity.builder().id(companyId).name("Matriz").headquarters(true).build();
        when(companyRepository.findAllByTenantId(tenantId)).thenReturn(List.of(matriz));

        StockItemJpaEntity stock = StockItemJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId)
                .companyId(companyId).skuId(skuId).quantity(10).reservedQuantity(0).build();
        when(stockItemRepository.findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, skuId)).thenReturn(Optional.of(stock));

        SkuJpaEntity sku = SkuJpaEntity.builder().id(skuId).skuCode("SKU-1").price(new BigDecimal("100.00")).weightGrams(400).build();
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(sku));
        when(skuRepository.findSellableIds(any())).thenReturn(List.of(skuId));

        when(shippingCalculator.calculate(any(), any(), any(), anyInt(), anyDouble(), anyDouble(), anyDouble(), any()))
                .thenReturn(List.of(ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.SEDEX, "SEDEX", BigDecimal.ZERO, 1)));

        when(pagarmeGateway.charge(any(), any(), any()))
                .thenReturn(PaymentTransactionResult.creditCard("tx_card_123", PaymentStatus.PAGO, new BigDecimal("100.00"), 1, "VISA", "1234"));

        EcommerceDto.ShippingAddressDto addr = new EcommerceDto.ShippingAddressDto(
                "Rua B", "20", null, "Bairro", "Cidade", "SP", "01001-000");
        EcommerceDto.CheckoutRequest request = new EcommerceDto.CheckoutRequest(
                "sess_1", "Cliente", "cliente@email.com", "123.456.789-00",
                null, addr, ShippingCarrier.CORREIOS, ShippingService.SEDEX,
                EcommercePaymentMethod.CREDIT_CARD, 1, "tok_visa_1234", null, null);

        Order order = ecommerceService.checkout(tenantId, null, request);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAGO);
        assertThat(stock.getQuantity()).isEqualTo(9); // Baixa direta no estoque
        assertThat(stock.getReservedQuantity()).isZero();
        verify(paymentEventPublisher).publishPaymentApproved(tenantId, order.getId());
    }

    /** Carrinho com 2 unidades guardadas a 50,00; hoje o catálogo tem preço 50,00 com promoção de 30,00. */
    private EcommerceDto.CheckoutRequest promotionalCheckout(ShippingService service, String expectedTotal) {
        Cart cart = Cart.createNew(tenantId, "sess_1", null);
        cart.addItem(skuId, "SKU-1", "Livro", 2, new BigDecimal("50.00"));
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(cart));
        when(companyRepository.findAllByTenantId(tenantId)).thenReturn(List.of(
                CompanyJpaEntity.builder().id(companyId).name("Matriz").headquarters(true).build()));
        when(stockItemRepository.findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, skuId)).thenReturn(Optional.of(
                StockItemJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId).companyId(companyId).skuId(skuId)
                        .quantity(10).reservedQuantity(0).build()));
        SkuJpaEntity sku = SkuJpaEntity.builder().id(skuId).skuCode("SKU-1").price(new BigDecimal("50.00"))
                .promotionalPrice(new BigDecimal("30.00")).weightGrams(400).build();
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(sku));
        when(skuRepository.findSellableIds(any())).thenReturn(List.of(skuId));
        when(skuRepository.findAllById(any())).thenReturn(List.of(sku));
        when(shippingCalculator.calculate(any(), any(), any(), anyInt(), anyDouble(), anyDouble(), anyDouble(), any()))
                .thenReturn(List.of(
                        ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.SEDEX, "SEDEX", new BigDecimal("25.00"), 2),
                        ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.PAC, "PAC", new BigDecimal("15.00"), 6)));
        return new EcommerceDto.CheckoutRequest("sess_1", "Cliente", "cliente@email.com", "123.456.789-00", null,
                new EcommerceDto.ShippingAddressDto("Rua A", "10", null, "Bairro", "Cidade", "SP", "01001-000"),
                ShippingCarrier.CORREIOS, service, EcommercePaymentMethod.PIX, 1, null, null,
                expectedTotal != null ? new BigDecimal(expectedTotal) : null);
    }

    @Test
    @DisplayName("Checkout cobra o preço promocional atual, mesmo que o item tenha entrado no carrinho com outro preço")
    void checkoutChargesCurrentPromotionalPrice() {
        EcommerceDto.CheckoutRequest request = promotionalCheckout(ShippingService.PAC, "75.0");
        when(pagarmeGateway.charge(any(), any(), any()))
                .thenReturn(PaymentTransactionResult.pix("tx", new BigDecimal("75.00"), "qr", "cc"));
        Order order = ecommerceService.checkout(tenantId, null, request);

        assertThat(order.getTotalAmount()).isEqualByComparingTo("75.00"); // 2 x 30,00 + PAC 15,00
        assertThat(order.getItems().getFirst().getUnitPrice()).isEqualByComparingTo("30.00");
    }

    @Test
    @DisplayName("Promoção fora do período não é cobrada, nem no carrinho nem no checkout")
    void checkoutIgnoresPromotionOutsidePeriod() {
        EcommerceDto.CheckoutRequest request = promotionalCheckout(ShippingService.PAC, "115.0");
        SkuJpaEntity sku = skuRepository.findById(skuId).orElseThrow();
        sku.setPromotionEndsOn(Promotion.today().minusDays(1));
        when(pagarmeGateway.charge(any(), any(), any()))
                .thenReturn(PaymentTransactionResult.pix("tx", new BigDecimal("115.00"), "qr", "cc"));

        assertThat(ecommerceService.getOrCreateCart(tenantId, "sess_1", null).calculateSubtotal()).isEqualByComparingTo("100.00");
        assertThat(ecommerceService.checkout(tenantId, null, request).getTotalAmount()).isEqualByComparingTo("115.00");
    }

    @Test
    @DisplayName("Checkout é recusado, sem cobrar, quando o total difere do que o cliente viu")
    void checkoutRefusesDifferentTotal() {
        EcommerceDto.CheckoutRequest request = promotionalCheckout(ShippingService.PAC, "115.00");

        assertThatThrownBy(() -> ecommerceService.checkout(tenantId, null, request))
                .isInstanceOf(BusinessException.class).hasMessageContaining("R$ 75,00");
        verify(orderRepository, never()).save(any(Order.class));
        verifyNoInteractions(pagarmeGateway);
    }

    @Test
    @DisplayName("Frete escolhido que não existe mais não é trocado por outro em silêncio")
    void checkoutRefusesUnavailableShipping() {
        EcommerceDto.CheckoutRequest request = promotionalCheckout(ShippingService.IMPRESSO_MODICO, null);

        assertThatThrownBy(() -> ecommerceService.checkout(tenantId, null, request))
                .isInstanceOf(BusinessException.class).hasMessageContaining("frete");
        verify(orderRepository, never()).save(any(Order.class));
        verifyNoInteractions(pagarmeGateway);
    }

    @Test
    @DisplayName("Produto desativado depois de entrar no carrinho não é cotado nem cobrado")
    void refusesProductDeactivatedAfterEnteringCart() {
        Cart cart = Cart.createNew(tenantId, "sess_1", null);
        cart.addItem(skuId, "SKU-1", "Livro", 1, new BigDecimal("50.00"));
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(cart));
        when(skuRepository.findSellableIds(any())).thenReturn(List.of());
        EcommerceDto.CheckoutRequest request = new EcommerceDto.CheckoutRequest("sess_1", "Cliente", "cliente@email.com",
                "123.456.789-00", null, new EcommerceDto.ShippingAddressDto("Rua A", "10", null, "Bairro", "Cidade", "SP", "01001-000"),
                ShippingCarrier.CORREIOS, ShippingService.PAC, EcommercePaymentMethod.PIX, 1, null, null, null);

        assertThatThrownBy(() -> ecommerceService.checkout(tenantId, null, request))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Não está mais à venda: Livro");
        assertThatThrownBy(() -> ecommerceService.calculateShipping(tenantId, "01310-100", "sess_1", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Não está mais à venda: Livro");
        verifyNoInteractions(pagarmeGateway, orderRepository, shippingCalculator);
    }

    @ParameterizedTest(name = "variação ativa={0}, produto ativo={1}")
    @CsvSource({"false,true", "true,false"})
    @DisplayName("Produto ou variação desativados não entram no carrinho")
    void refusesInactiveProductInCart(boolean skuActive, boolean productActive) {
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1"))
                .thenReturn(Optional.of(Cart.createNew(tenantId, "sess_1", null)));
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(
                SkuJpaEntity.builder().id(skuId).productId(productId).price(BigDecimal.TEN).active(skuActive).build()));
        when(productRepository.findById(productId)).thenReturn(Optional.of(
                ProductJpaEntity.builder().id(productId).title("Livro").active(productActive).build()));

        assertThatThrownBy(() -> ecommerceService.addItemToCart(tenantId, "sess_1", null, skuId, 1))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Livro");
        verify(cartRepository, never()).save(any());
    }

    @Test
    @DisplayName("Webhook Idempotency: Não deve reprocessar webhook se já tiver sido recebido anteriormente")
    void shouldDiscardDuplicateWebhookWithIdempotency() {
        when(webhookRepository.isAlreadyProcessed(tenantId, "PAGARME", "evt_duplicate")).thenReturn(true);

        ecommerceService.processPagarmeWebhook(tenantId, "evt_duplicate", "order.paid", "{}");

        verifyNoInteractions(orderRepository);
        verify(webhookRepository, never()).markAsProcessed(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Webhook: order.paid com o id da transação e valor correto marca pago, baixa estoque e publica evento")
    void shouldConfirmPaymentFromOrderPaid() {
        Order order = pendingPixOrder();
        StockItemJpaEntity stock = reservedStock();
        String payload = """
                {"data": {"id": "or_gw", "amount": 5000, "charges": [{"id": "ch_1", "last_transaction": {"id": "tran_1"}}]}}""";
        when(orderRepository.findByGatewayTransactionIdsForUpdate(tenantId, Set.of("or_gw", "ch_1", "tran_1")))
                .thenReturn(Optional.of(order));

        ecommerceService.processPagarmeWebhook(tenantId, "hook_1", "order.paid", payload);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAGO);
        assertThat(order.getPayments().getFirst().getStatus()).isEqualTo(PaymentStatus.PAGO);
        assertThat(order.getPayments().getFirst().getGatewayTransactionId()).isEqualTo("or_gw");
        assertThat(stock.getQuantity()).isEqualTo(9);
        assertThat(stock.getReservedQuantity()).isZero();
        verify(webhookRepository).markAsProcessed(tenantId, "PAGARME", "hook_1", "order.paid", payload);

        // charge.paid do mesmo pagamento chega com outro id de evento: não pode baixar estoque de novo
        String charge = """
                {"data": {"id": "ch_1", "amount": 5000, "order": {"id": "or_gw"}}}""";
        when(orderRepository.findByGatewayTransactionIdsForUpdate(tenantId, Set.of("ch_1", "or_gw"))).thenReturn(Optional.of(order));
        ecommerceService.processPagarmeWebhook(tenantId, "hook_2", "charge.paid", charge);
        assertThat(stock.getQuantity()).isEqualTo(9);
        verify(orderRepository).save(order);
        verify(paymentEventPublisher, times(1)).publishPaymentApproved(tenantId, order.getId());
    }

    @Test
    @DisplayName("Webhook: valor divergente ou ausente não marca o pedido como pago")
    void shouldNotConfirmPaymentWithWrongAmount() {
        Order order = pendingPixOrder();
        when(orderRepository.findByGatewayTransactionIdsForUpdate(tenantId, Set.of("or_gw"))).thenReturn(Optional.of(order));

        for (String amount : List.of("50", "4999", "\"5000\"", "null")) {
            ecommerceService.processPagarmeWebhook(tenantId, "hook_" + amount, "order.paid",
                    "{\"data\": {\"id\": \"or_gw\", \"status\": \"paid\", \"amount\": " + amount + "}}");
        }

        assertThat(order.getStatus()).isEqualTo(OrderStatus.AGUARDANDO_PAGAMENTO);
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(paymentEventPublisher);
    }

    @Test
    @DisplayName("Webhook: evento que não é de pagamento, sem id ou de pedido desconhecido não altera nada")
    void shouldIgnoreUnrelatedEvents() {
        when(orderRepository.findByGatewayTransactionIdsForUpdate(any(), any())).thenReturn(Optional.empty());

        ecommerceService.processPagarmeWebhook(tenantId, "hook_1", "order.created", "{\"data\": {\"id\": \"or_gw\", \"status\": \"paid\"}}");
        ecommerceService.processPagarmeWebhook(tenantId, "hook_2", "order.paid", "{}");
        verifyNoInteractions(orderRepository);
        ecommerceService.processPagarmeWebhook(tenantId, "hook_3", "order.paid", "{\"data\": {\"id\": \"PED-20261226-1234\", \"amount\": 5000}}");

        verify(orderRepository, never()).save(any());
        verify(webhookRepository, times(3)).markAsProcessed(any(), any(), any(), any(), any());
        verifyNoInteractions(paymentEventPublisher);
    }

    @Test
    @DisplayName("Confirmação manual de pagamento avisa a emissão da nota")
    void shouldPublishWhenPaymentIsConfirmedManually() {
        Order order = pendingPixOrder();
        reservedStock();
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));

        ecommerceService.confirmOrderPayment(tenantId, order.getId(), null);

        verify(paymentEventPublisher).publishPaymentApproved(tenantId, order.getId());

        // Segundo clique não gera outra baixa nem outra nota
        assertThatThrownBy(() -> ecommerceService.confirmOrderPayment(tenantId, order.getId(), null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("já foi confirmado");
        verify(paymentEventPublisher, times(1)).publishPaymentApproved(tenantId, order.getId());
    }

    @Test
    @DisplayName("Webhook quita a venda a prazo já enviada, sem baixar o estoque de novo")
    void webhookSettlesTermSaleAfterShipping() {
        Order order = Order.create(tenantId, "PED-FAT-1", null, "Escola", "e@email.com", "11222333000181", null, companyId,
                BigDecimal.ZERO, BigDecimal.ZERO, null, null, null,
                List.of(new com.livraria.ecommerce.domain.model.ecommerce.OrderItem(UUID.randomUUID(), skuId, "SKU-1", "Livro", 1, new BigDecimal("50.00"), BigDecimal.ZERO, new BigDecimal("50.00"), "49019900", "5102")), null);
        order.addPayment(new OrderPayment(null, EcommercePaymentMethod.FATURAMENTO_A_PRAZO, null, "or_term", PaymentStatus.PENDENTE,
                new BigDecimal("50.00"), 1, null, null, null, null, java.time.LocalDate.now().plusDays(30), null, null, null, null, null));
        order.markAsInvoiced(null);
        order.ship("BR123", null);
        when(orderRepository.findByGatewayTransactionIdsForUpdate(tenantId, Set.of("or_term"))).thenReturn(Optional.of(order));

        ecommerceService.processPagarmeWebhook(tenantId, "ev_1", "order.paid", "{\"data\":{\"id\":\"or_term\",\"amount\":5000}}");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.ENVIADO);
        assertThat(order.hasOpenTermInvoice()).isFalse();
        verify(orderRepository).save(order);
        verifyNoInteractions(stockItemRepository, stockMovementRepository);
    }

    @Test
    @DisplayName("Trava de inadimplência: CPF/CNPJ com boleto a prazo em aberto não compra na loja, e a mensagem não revela o motivo")
    void checkoutBlockedByOpenTermInvoice() {
        Cart cart = Cart.createNew(tenantId, "sess_1", null);
        cart.addItem(skuId, "SKU-1", "Livro", 1, new BigDecimal("50.00"));
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(cart));
        when(skuRepository.findSellableIds(any())).thenReturn(List.of(skuId));
        when(orderRepository.findOpenTermInvoices(tenantId, "11.222.333/0001-81")).thenReturn(List.of(
                new com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice(UUID.randomUUID(), "PED-FAT-1", BigDecimal.TEN, null)));
        EcommerceDto.CheckoutRequest request = new EcommerceDto.CheckoutRequest("sess_1", "Escola", "e@email.com",
                "11.222.333/0001-81", null, null, ShippingCarrier.CORREIOS, ShippingService.PAC, EcommercePaymentMethod.PIX,
                null, null, null, null);

        assertThatThrownBy(() -> ecommerceService.checkout(tenantId, null, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Entre em contato com a loja")
                .hasMessageNotContaining("boleto");
        verifyNoInteractions(pagarmeGateway);
    }

    private EcommerceDto.CheckoutRequest cardCheckout(StockItemJpaEntity stock, Cart cart) {
        cart.addItem(skuId, "SKU-1", "Livro", 1, new BigDecimal("50.00"));
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(cart));
        when(companyRepository.findAllByTenantId(tenantId)).thenReturn(List.of(
                CompanyJpaEntity.builder().id(companyId).name("Matriz").headquarters(true).build()));
        when(stockItemRepository.findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, skuId)).thenReturn(Optional.of(stock));
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(
                SkuJpaEntity.builder().id(skuId).skuCode("SKU-1").price(new BigDecimal("50.00")).weightGrams(400).build()));
        when(skuRepository.findSellableIds(any())).thenReturn(List.of(skuId));
        when(shippingCalculator.calculate(any(), any(), any(), anyInt(), anyDouble(), anyDouble(), anyDouble(), any()))
                .thenReturn(List.of(ShippingQuote.available(ShippingCarrier.CORREIOS, ShippingService.PAC, "PAC", BigDecimal.ZERO, 6)));
        return new EcommerceDto.CheckoutRequest("sess_1", "Cliente", "cliente@email.com", "123.456.789-00", null,
                new EcommerceDto.ShippingAddressDto("Rua A", "10", null, "Bairro", "Cidade", "SP", "01001-000"),
                ShippingCarrier.CORREIOS, ShippingService.PAC, EcommercePaymentMethod.CREDIT_CARD, 1, "token_1", null, null);
    }

    private StockItemJpaEntity stockOf(int quantity) {
        return StockItemJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId).companyId(companyId).skuId(skuId)
                .quantity(quantity).reservedQuantity(0).build();
    }

    @Test
    @DisplayName("Cartão recusado: pedido cancelado, estoque liberado, carrinho devolvido e nenhuma nota")
    void refusedCardUndoesTheOrder() {
        StockItemJpaEntity stock = stockOf(10);
        Cart cart = Cart.createNew(tenantId, "sess_1", null);
        EcommerceDto.CheckoutRequest request = cardCheckout(stock, cart);
        when(pagarmeGateway.charge(any(), any(), any())).thenAnswer(i -> {
            assertThat(stock.getReservedQuantity()).isEqualTo(1); // reservado antes de cobrar
            return PaymentTransactionResult.failed(EcommercePaymentMethod.CREDIT_CARD, new BigDecimal("50.00"), "Cartão não aprovado");
        });

        assertThatThrownBy(() -> ecommerceService.checkout(tenantId, null, request))
                .isInstanceOf(BusinessException.class).hasMessage("Cartão não aprovado");

        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository, times(2)).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(OrderStatus.CANCELADO);
        assertThat(saved.getValue().getPayments().getFirst().getStatus()).isEqualTo(PaymentStatus.RECUSADO);
        assertThat(stock.getReservedQuantity()).isZero();
        assertThat(stock.getQuantity()).isEqualTo(10);
        assertThat(cart.calculateTotalItems()).isEqualTo(1);
        verifyNoInteractions(paymentEventPublisher);
    }

    @Test
    @DisplayName("Sem resposta do Pagar.me: o pedido fica aguardando e a conferência aprova quando acha a cobrança paga")
    void unconfirmedPaymentIsReconciled() {
        StockItemJpaEntity stock = stockOf(10);
        EcommerceDto.CheckoutRequest request = cardCheckout(stock, Cart.createNew(tenantId, "sess_1", null));
        when(pagarmeGateway.charge(any(), any(), any()))
                .thenReturn(PaymentTransactionResult.unconfirmed(EcommercePaymentMethod.CREDIT_CARD, new BigDecimal("50.00")));

        Order order = ecommerceService.checkout(tenantId, null, request);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.AGUARDANDO_PAGAMENTO);
        assertThat(stock.getReservedQuantity()).isEqualTo(1);

        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(pagarmeGateway.find(any(), any())).thenReturn(Optional.empty()); // acabou de acontecer: ainda pode aparecer
        ecommerceService.reconcilePayment(tenantId, order.getId());
        assertThat(order.getStatus()).isEqualTo(OrderStatus.AGUARDANDO_PAGAMENTO);

        when(pagarmeGateway.find(any(), any())).thenReturn(Optional.of(PaymentTransactionResult.creditCard("or_1",
                PaymentStatus.PAGO, new BigDecimal("50.00"), 1, "Visa", "0010").withCharge("ch_1")));
        ecommerceService.reconcilePayment(tenantId, order.getId());
        ecommerceService.reconcilePayment(tenantId, order.getId());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAGO);
        assertThat(order.getPayments().getFirst().getGatewayChargeId()).isEqualTo("ch_1");
        assertThat(stock.getQuantity()).isEqualTo(9);
        verify(pagarmeGateway, times(1)).charge(any(), any(), any());
        verify(paymentEventPublisher, times(1)).publishPaymentApproved(tenantId, order.getId());
    }

    @Test
    @DisplayName("Conferência cancela o pedido quando, passado o prazo, a cobrança não existe no Pagar.me")
    void chargeThatNeverExistedCancelsTheOrder() {
        Order order = orderWithPayment(null, null, PaymentStatus.PENDENTE, Instant.now().minusSeconds(600));
        StockItemJpaEntity stock = reservedStock();
        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(pagarmeGateway.find(any(), any())).thenReturn(Optional.empty());

        ecommerceService.reconcilePayment(tenantId, order.getId());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELADO);
        assertThat(stock.getReservedQuantity()).isZero();
        verify(pagarmeGateway, never()).charge(any(), any(), any());
    }

    @Test
    @DisplayName("Webhook que chega antes da resposta da API acha o pedido pelo código e guarda os ids do Pagar.me")
    void webhookFindsUnconfirmedPaymentByCode() {
        Order order = orderWithPayment(null, null, PaymentStatus.PENDENTE, Instant.now());
        reservedStock();
        when(orderRepository.findByGatewayTransactionIdsForUpdate(any(), any())).thenReturn(Optional.empty());
        when(orderRepository.findByTenantIdAndOrderNumber(tenantId, "PED-1")).thenReturn(Optional.of(order));
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        String code = "PED-1-" + order.getPayments().getFirst().getId().toString().substring(0, 8);

        ecommerceService.processPagarmeWebhook(tenantId, "h0", "charge.paid",
                "{\"data\": {\"id\": \"ch_1\", \"amount\": 5000, \"order\": {\"id\": \"or_1\", \"code\": \"PED-1-ffffffff\"}}}");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.AGUARDANDO_PAGAMENTO);

        ecommerceService.processPagarmeWebhook(tenantId, "h1", "charge.paid",
                "{\"data\": {\"id\": \"ch_1\", \"amount\": 5000, \"order\": {\"id\": \"or_1\", \"code\": \"" + code + "\"}}}");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAGO);
        assertThat(order.getPayments().getFirst().getGatewayTransactionId()).isEqualTo("or_1");
        assertThat(order.getPayments().getFirst().getGatewayChargeId()).isEqualTo("ch_1");
    }

    @Test
    @DisplayName("Webhook de pagamento não concluído cancela o pedido pendente e libera o estoque")
    void failedPaymentWebhookReleasesStock() {
        Order order = pendingPixOrder();
        StockItemJpaEntity stock = reservedStock();
        when(orderRepository.findByGatewayTransactionIdsForUpdate(tenantId, Set.of("or_gw"))).thenReturn(Optional.of(order));

        ecommerceService.processPagarmeWebhook(tenantId, "h1", "order.payment_failed", "{\"data\": {\"id\": \"or_gw\"}}");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELADO);
        assertThat(order.getPayments().getFirst().getStatus()).isEqualTo(PaymentStatus.RECUSADO);
        assertThat(stock.getReservedQuantity()).isZero();
        assertThat(stock.getQuantity()).isEqualTo(10);
    }

    @Test
    @DisplayName("Cancelar pedido pago estorna no Pagar.me; se o estorno falhar, o pedido não é cancelado")
    void cancellingPaidOrderRefunds() {
        Order order = orderWithPayment("or_1", "ch_1", PaymentStatus.PENDENTE, Instant.now());
        order.markAsPaid("or_1");
        StockItemJpaEntity stock = reservedStock();
        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));

        when(pagarmeGateway.cancelCharge(tenantId, "ch_1")).thenThrow(new BusinessException("Saldo insuficiente."));
        assertThatThrownBy(() -> ecommerceService.cancelOrder(tenantId, order.getId(), "desistiu", false))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Saldo insuficiente");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAGO);

        doReturn(ChargeCancellation.ESTORNADA).when(pagarmeGateway).cancelCharge(tenantId, "ch_1");
        ecommerceService.cancelOrder(tenantId, order.getId(), "desistiu", false);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELADO);
        assertThat(order.getPayments().getFirst().getStatus()).isEqualTo(PaymentStatus.ESTORNADO);
        assertThat(stock.getQuantity()).isEqualTo(11);
    }

    @Test
    @DisplayName("Cancelar com o dinheiro já devolvido por fora não estorna no Pagar.me")
    void cancellingAlreadyRefundedOrderDoesNotCallGateway() {
        Order order = orderWithPayment("or_1", "ch_1", PaymentStatus.PENDENTE, Instant.now());
        order.markAsPaid("or_1");
        reservedStock();
        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));

        ecommerceService.cancelOrder(tenantId, order.getId(), "devolvido em dinheiro", true);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELADO);
        verifyNoInteractions(pagarmeGateway);
    }

    private Order pendingPixOrder() {
        return orderWithPayment("or_gw", null, PaymentStatus.PENDENTE, null);
    }

    private Order orderWithPayment(String gatewayId, String chargeId, PaymentStatus status, Instant createdAt) {
        Order order = Order.create(tenantId, "PED-1", null, "Cliente", "c@email.com", "123", null, companyId,
                BigDecimal.ZERO, BigDecimal.ZERO, ShippingCarrier.CORREIOS, ShippingService.SEDEX, null,
                List.of(new com.livraria.ecommerce.domain.model.ecommerce.OrderItem(UUID.randomUUID(), skuId, "SKU-1", "Livro", 1, new BigDecimal("50.00"), BigDecimal.ZERO, new BigDecimal("50.00"), "49019900", "5102")), null);
        OrderPayment payment = new OrderPayment(null, EcommercePaymentMethod.PIX, null, gatewayId, status,
                new BigDecimal("50.00"), 1, null, null, null, null, null, null, null, createdAt, null, null);
        payment.linkGateway(null, chargeId);
        order.addPayment(payment);
        return order;
    }

    private StockItemJpaEntity reservedStock() {
        StockItemJpaEntity stock = StockItemJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId)
                .companyId(companyId).skuId(skuId).quantity(10).reservedQuantity(1).build();
        when(stockItemRepository.findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, skuId)).thenReturn(Optional.of(stock));
        return stock;
    }

    @Test
    @DisplayName("Deve despachar pedido e atualizar código de rastreamento")
    void shouldShipOrder() {
        UUID orderId = UUID.randomUUID();
        Order order = Order.create(tenantId, "PED-1", null, "Cliente", "c@email.com", "123", null, companyId,
                BigDecimal.ZERO, BigDecimal.ZERO, ShippingCarrier.CORREIOS, ShippingService.SEDEX, null,
                List.of(new com.livraria.ecommerce.domain.model.ecommerce.OrderItem(UUID.randomUUID(), skuId, "SKU-1", "Livro", 1, new BigDecimal("50.00"), BigDecimal.ZERO, new BigDecimal("50.00"), "49019900", "5102")), null);
        order.markAsPaid("tx_1");

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        Order shipped = ecommerceService.shipOrder(tenantId, orderId, "SEDEX123", "http://rastreio");
        assertThat(shipped.getStatus()).isEqualTo(OrderStatus.ENVIADO);
        assertThat(shipped.getTrackingCode()).isEqualTo("SEDEX123");
    }

    private DonationRequest donation() {
        return new DonationRequest(UUID.randomUUID(), tenantId, companyId, UUID.randomUUID(), "Ana", "ana@email.com", "52998224725",
                null, skuId, "SKU-1", "Livro", 2, false, null, ShippingCarrier.CORREIOS, ShippingService.PAC, new BigDecimal("18.50"),
                null, null, null, null, null, null, null);
    }

    private StockItemJpaEntity donationStock(int quantity) {
        StockItemJpaEntity stock = StockItemJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId)
                .companyId(companyId).skuId(skuId).quantity(quantity).reservedQuantity(0).build();
        when(stockItemRepository.findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, skuId)).thenReturn(Optional.of(stock));
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(SkuJpaEntity.builder().id(skuId).build()));
        return stock;
    }

    @Test
    @DisplayName("Doação com frete do cliente: cobra só o frete e reserva o estoque; com frete da loja, já segue para envio")
    void donationOrderChargesOnlyFreight() {
        StockItemJpaEntity stock = donationStock(10);
        Order[] saved = new Order[1];
        when(orderRepository.save(any(Order.class))).thenAnswer(i -> saved[0] = i.getArgument(0));
        when(orderRepository.findById(any())).thenAnswer(i -> Optional.ofNullable(saved[0]));
        when(orderRepository.findByIdForUpdate(any())).thenAnswer(i -> Optional.ofNullable(saved[0]));
        when(pagarmeGateway.charge(any(), any(), any()))
                .thenReturn(PaymentTransactionResult.boleto("tx_1", new BigDecimal("18.50"), "3419", "url", LocalDate.now().plusDays(7)));

        Order charged = ecommerceService.createDonationOrder(donation(), new BigDecimal("18.50"));
        assertThat(charged.getOrderNumber()).isEqualTo("PED-DOA-20261228-00001");
        assertThat(charged.getOrderType()).isEqualTo(OrderType.DOACAO);
        assertThat(charged.getStatus()).isEqualTo(OrderStatus.AGUARDANDO_PAGAMENTO);
        assertThat(charged.getTotalAmount()).isEqualByComparingTo("18.50");
        assertThat(charged.getPayments()).hasSize(1);
        assertThat(stock.getReservedQuantity()).isEqualTo(2);

        Order free = ecommerceService.createDonationOrder(donation(), BigDecimal.ZERO);
        assertThat(free.getStatus()).isEqualTo(OrderStatus.PAGO);
        assertThat(free.getPayments()).isEmpty();
        assertThat(stock.getQuantity()).isEqualTo(8);
    }

    @Test
    @DisplayName("Doação sem estoque não vira pedido")
    void donationNeedsStock() {
        donationStock(1);
        assertThatThrownBy(() -> ecommerceService.createDonationOrder(donation(), BigDecimal.ZERO))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Estoque insuficiente");
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Livro para doação ou download gratuito não entra no carrinho")
    void donationIsNotSold() {
        when(cartRepository.findGuestCartBySessionId(tenantId, "sess_1")).thenReturn(Optional.of(Cart.createNew(tenantId, "sess_1", null)));
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(SkuJpaEntity.builder().id(skuId).productId(productId).active(true)
                .price(BigDecimal.TEN).distribution(SkuDistribution.DOACAO).build()));
        when(productRepository.findById(productId)).thenReturn(Optional.of(ProductJpaEntity.builder().title("Livro").active(true).build()));

        assertThatThrownBy(() -> ecommerceService.addItemToCart(tenantId, "sess_1", null, skuId, 1)).hasMessageContaining("solicite a doação");
    }

    @Test
    @DisplayName("Outra venda levou o último livro depois da conferência: a reserva é recusada")
    void reservationRechecksStock() {
        StockItemJpaEntity stock = donationStock(2);
        doAnswer(i -> { stock.setQuantity(1); return null; }).when(stockItemRepository).lockForUpdate(any(), any(), any());

        assertThatThrownBy(() -> ecommerceService.createDonationOrder(donation(), new BigDecimal("18.50")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Estoque insuficiente");
        assertThat(stock.getReservedQuantity()).isZero();
        verify(orderRepository, never()).save(any());
    }
}
