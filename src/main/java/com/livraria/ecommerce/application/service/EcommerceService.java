package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.domain.model.catalog.SkuDistribution;
import com.livraria.ecommerce.domain.model.ecommerce.OrderType;
import com.livraria.ecommerce.domain.model.ecommerce.DonationRequest;
import java.math.RoundingMode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.livraria.ecommerce.application.dto.ecommerce.EcommerceDto;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.model.ecommerce.Cart;
import com.livraria.ecommerce.domain.model.ecommerce.CartItem;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.ChargeCancellation;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentMode;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderItem;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentGateway;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentTransactionResult;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingQuote;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import com.livraria.ecommerce.domain.model.stock.MovementType;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.EcommerceUseCase;
import com.livraria.ecommerce.domain.port.out.CartRepositoryPort;
import com.livraria.ecommerce.domain.port.out.OrderRepositoryPort;
import com.livraria.ecommerce.domain.port.out.PagarmeGatewayPort;
import com.livraria.ecommerce.domain.port.out.PaymentEventPublisherPort;
import com.livraria.ecommerce.domain.port.out.ShippingCalculatorPort;
import com.livraria.ecommerce.domain.port.out.WebhookEventRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.BundleItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CompanyJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.StockItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.StockMovementJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataBundleItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCompanyRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataStockMovementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class EcommerceService implements EcommerceUseCase {

    private static final Set<String> PAYMENT_CONFIRMED_EVENTS = Set.of("order.paid", "charge.paid");
    private static final Set<EcommercePaymentMethod> CHECKOUT_METHODS =
            Set.of(EcommercePaymentMethod.PIX, EcommercePaymentMethod.CREDIT_CARD, EcommercePaymentMethod.BOLETO);
    private static final Set<String> PAYMENT_FAILED_EVENTS = Set.of("order.payment_failed", "charge.payment_failed");

    /** Tempo para uma cobrança sem resposta aparecer no Pagar.me antes de ser dada como inexistente. */
    private static final Duration UNCONFIRMED_GRACE = Duration.ofMinutes(5);

    private static final int DONATION_SHIPPING_DUE_DAYS = 7;

    private static final Logger log = LoggerFactory.getLogger(EcommerceService.class);

    private final CartRepositoryPort cartRepository;
    private final OrderRepositoryPort orderRepository;
    private final WebhookEventRepositoryPort webhookRepository;
    private final PagarmeGatewayPort pagarmeGateway;
    private final ShippingCalculatorPort shippingCalculator;
    private final SpringDataSkuRepository skuRepository;
    private final SpringDataProductRepository productRepository;
    private final SpringDataStockItemRepository stockItemRepository;
    private final SpringDataStockMovementRepository stockMovementRepository;
    private final SpringDataCompanyRepository companyRepository;
    private final PaymentEventPublisherPort paymentEventPublisher;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;
    private final AuditUseCase auditUseCase;

    @Autowired(required = false)
    private SpringDataBundleItemRepository bundleItemRepository;

    @Autowired
    public EcommerceService(CartRepositoryPort cartRepository,
                            OrderRepositoryPort orderRepository,
                            WebhookEventRepositoryPort webhookRepository,
                            PagarmeGatewayPort pagarmeGateway,
                            ShippingCalculatorPort shippingCalculator,
                            SpringDataSkuRepository skuRepository,
                            SpringDataProductRepository productRepository,
                            SpringDataStockItemRepository stockItemRepository,
                            SpringDataStockMovementRepository stockMovementRepository,
                            SpringDataCompanyRepository companyRepository,
                            PaymentEventPublisherPort paymentEventPublisher,
                            ObjectMapper objectMapper,
                            TransactionTemplate tx,
                            @Autowired(required = false) AuditUseCase auditUseCase) {
        this.cartRepository = cartRepository;
        this.orderRepository = orderRepository;
        this.webhookRepository = webhookRepository;
        this.pagarmeGateway = pagarmeGateway;
        this.shippingCalculator = shippingCalculator;
        this.skuRepository = skuRepository;
        this.productRepository = productRepository;
        this.stockItemRepository = stockItemRepository;
        this.stockMovementRepository = stockMovementRepository;
        this.companyRepository = companyRepository;
        this.paymentEventPublisher = paymentEventPublisher;
        this.objectMapper = objectMapper;
        this.tx = tx;
        this.auditUseCase = auditUseCase;
    }

    public EcommerceService(CartRepositoryPort cartRepository,
                            OrderRepositoryPort orderRepository,
                            WebhookEventRepositoryPort webhookRepository,
                            PagarmeGatewayPort pagarmeGateway,
                            ShippingCalculatorPort shippingCalculator,
                            SpringDataSkuRepository skuRepository,
                            SpringDataProductRepository productRepository,
                            SpringDataStockItemRepository stockItemRepository,
                            SpringDataStockMovementRepository stockMovementRepository,
                            SpringDataCompanyRepository companyRepository,
                            PaymentEventPublisherPort paymentEventPublisher,
                            ObjectMapper objectMapper,
                            TransactionTemplate tx) {
        this(cartRepository, orderRepository, webhookRepository, pagarmeGateway, shippingCalculator, skuRepository, productRepository, stockItemRepository, stockMovementRepository, companyRepository, paymentEventPublisher, objectMapper, tx, null);
    }

    @Override
    @Transactional
    public Cart getOrCreateCart(UUID tenantId, String sessionId, UUID customerId) {
        Cart cart = loadCart(tenantId, sessionId, customerId);
        refreshPrices(cart);
        return cart;
    }

    /** O carrinho acompanha o preço atual do catálogo: é o mesmo que a loja mostra e o que será cobrado. */
    private void refreshPrices(Cart cart) {
        if (cart.isEmpty()) {
            return;
        }
        Map<UUID, SkuJpaEntity> skus = new HashMap<>();
        skuRepository.findAllById(cart.getItems().stream().map(CartItem::getSkuId).toList())
                .forEach(sku -> skus.put(sku.getId(), sku));
        for (CartItem item : cart.getItems()) {
            SkuJpaEntity sku = skus.get(item.getSkuId());
            if (sku != null) {
                item.updateUnitPrice(sku.getCurrentPrice());
            }
        }
    }

    /** O produto pode ter sido desativado depois de entrar no carrinho. */
    private void requireSellable(Cart cart) {
        List<UUID> sellable = skuRepository.findSellableIds(cart.getItems().stream().map(CartItem::getSkuId).toList());
        List<String> unavailable = cart.getItems().stream()
                .filter(item -> !sellable.contains(item.getSkuId()))
                .map(CartItem::getProductTitle).distinct().toList();
        if (!unavailable.isEmpty()) {
            throw noLongerAvailable(unavailable);
        }
    }

    private static BusinessException noLongerAvailable(List<String> titles) {
        return new BusinessException("Não está mais à venda: " + String.join(", ", titles)
                + ". Remova do carrinho para continuar a compra.");
    }

    private Cart loadCart(UUID tenantId, String sessionId, UUID customerId) {
        Optional<Cart> guestCart = sessionId != null && !sessionId.isBlank()
                ? cartRepository.findGuestCartBySessionId(tenantId, sessionId)
                : Optional.empty();
        if (customerId == null) {
            return guestCart.orElseGet(() -> cartRepository.save(Cart.createNew(tenantId, sessionId, null)));
        }
        Cart cart = cartRepository.findByTenantIdAndCustomerId(tenantId, customerId)
                .orElseGet(() -> cartRepository.save(Cart.createNew(tenantId, sessionId, customerId)));
        // Quem entra com a compra em andamento leva o carrinho de visitante, se o da conta estiver vazio
        if (cart.isEmpty() && guestCart.isPresent() && !guestCart.get().isEmpty()) {
            Cart guest = guestCart.get();
            guest.getItems().forEach(i -> cart.addItem(
                    i.getSkuId(), i.getSkuCode(), i.getProductTitle(), i.getQuantity(), i.getUnitPrice()));
            guest.clear();
            cartRepository.save(guest);
            return cartRepository.save(cart);
        }
        return cart;
    }

    @Override
    @Transactional
    public Cart addItemToCart(UUID tenantId, String sessionId, UUID customerId, UUID skuId, int quantity) {
        Cart cart = getOrCreateCart(tenantId, sessionId, customerId);
        SkuJpaEntity sku = skuRepository.findById(skuId)
                .orElseThrow(() -> new BusinessException("SKU não encontrado com ID: " + skuId));
        ProductJpaEntity product = productRepository.findById(sku.getProductId())
                .orElseThrow(() -> new BusinessException("Produto não encontrado para o SKU: " + skuId));
        if (!sku.isActive() || !product.isActive()) {
            throw noLongerAvailable(List.of(product.getTitle()));
        }
        if (sku.getDistribution() != null && sku.getDistribution() != SkuDistribution.VENDA) {
            throw new BusinessException("\"" + product.getTitle() + "\" não é vendido: "
                    + (sku.getDistribution() == SkuDistribution.DOACAO ? "solicite a doação" : "baixe de graça") + " na página do livro.");
        }

        cart.addItem(sku.getId(), sku.getSkuCode(), product.getTitle(), quantity,
                sku.getCurrentPrice());
        return cartRepository.save(cart);
    }

    @Override
    @Transactional
    public Cart updateCartItem(UUID tenantId, String sessionId, UUID customerId, UUID skuId, int quantity) {
        Cart cart = getOrCreateCart(tenantId, sessionId, customerId);
        cart.updateItemQuantity(skuId, quantity);
        return cartRepository.save(cart);
    }

    @Override
    @Transactional
    public Cart removeCartItem(UUID tenantId, String sessionId, UUID customerId, UUID skuId) {
        Cart cart = getOrCreateCart(tenantId, sessionId, customerId);
        cart.removeItem(skuId);
        return cartRepository.save(cart);
    }

    @Override
    @Transactional
    public void clearCart(UUID tenantId, String sessionId, UUID customerId) {
        Cart cart = getOrCreateCart(tenantId, sessionId, customerId);
        cart.clear();
        cartRepository.save(cart);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ShippingQuote> calculateShipping(UUID tenantId, String destinationZip, String sessionId, UUID customerId) {
        Cart cart = getOrCreateCart(tenantId, sessionId, customerId);
        if (cart.isEmpty()) {
            throw new BusinessException("Carrinho vazio. Adicione itens antes de calcular o frete.");
        }
        requireSellable(cart);

        // Buscar CEP de origem da Matriz ou empresa padrão do tenant
        String originZip = companyRepository.findAllByTenantId(tenantId).stream()
                .filter(CompanyJpaEntity::isHeadquarters)
                .findFirst()
                .map(c -> "01001-000")
                .orElse("01001-000");

        int totalWeight = 0;
        double maxHeight = 23.0, maxWidth = 16.0, totalDepth = 0;
        boolean allDigital = true;

        for (CartItem item : cart.getItems()) {
            SkuJpaEntity sku = skuRepository.findById(item.getSkuId()).orElse(null);
            if (sku != null && isDigitalSku(sku)) {
                continue;
            }
            allDigital = false;
            if (sku != null) {
                totalWeight += (sku.getWeightGrams() * item.getQuantity());
                totalDepth += (2.5 * item.getQuantity());
            }
        }

        if (allDigital) {
            return List.of(ShippingQuote.available(
                    ShippingCarrier.RETIRADA,
                    ShippingService.RETIRADA_BALCAO,
                    "Entrega Digital (Download Imediato)",
                    BigDecimal.ZERO,
                    0
            ));
        }

        return shippingCalculator.calculate(tenantId, originZip, destinationZip,
                totalWeight, maxHeight, maxWidth, totalDepth, cart.calculateSubtotal());
    }

    /**
     * O pedido é gravado, com o estoque reservado, antes de cobrar; a cobrança acontece fora de transação, para não
     * prender conexão com o banco enquanto o Pagar.me responde; e o resultado é gravado em outra transação. Se a API
     * cair no meio, {@link #reconcilePayment} termina o trabalho.
     */
    @Override
    public Order checkout(UUID tenantId, UUID customerId, EcommerceDto.CheckoutRequest request) {
        Order order = tx.execute(status -> placeOrder(tenantId, customerId, request));
        OrderPayment payment = order.getPayments().getFirst();
        PaymentTransactionResult result = pagarmeGateway.charge(order, payment, request.cardToken());
        Order settled = tx.execute(status -> {
            Order current = settle(tenantId, order.getId(), payment.getId(), result);
            if (result.status() == PaymentStatus.RECUSADO && current.getStatus() == OrderStatus.CANCELADO) {
                restoreCart(tenantId, customerId, request.sessionId(), current);
            }
            return current;
        });
        if (result.status() == PaymentStatus.RECUSADO) {
            throw new BusinessException(result.errorMessage());
        }
        log.info("Checkout concluído: order={}, status={}, total={}",
                settled.getOrderNumber(), settled.getStatus(), settled.getTotalAmount());
        return settled;
    }

    /** Pagamento recusado não faz o cliente montar o carrinho de novo. */
    private void restoreCart(UUID tenantId, UUID customerId, String sessionId, Order order) {
        Cart cart = loadCart(tenantId, sessionId, customerId);
        for (OrderItem item : order.getItems()) {
            if (cart.getItems().stream().noneMatch(i -> i.getSkuId().equals(item.getSkuId()))) {
                cart.addItem(item.getSkuId(), item.getSkuCode(), item.getProductTitle(), item.getQuantity(), item.getUnitPrice());
            }
        }
        cartRepository.save(cart);
    }

    private Order placeOrder(UUID tenantId, UUID customerId, EcommerceDto.CheckoutRequest request) {
        cartRepository.lockForCheckout(tenantId, request.sessionId(), customerId);
        Cart cart = getOrCreateCart(tenantId, request.sessionId(), customerId);
        if (cart.isEmpty()) {
            throw new BusinessException("O carrinho está vazio. Se você acabou de confirmar uma compra, confira em Meus Pedidos antes de tentar de novo.");
        }
        requireSellable(cart);
        // Trava de inadimplência. A mensagem não diz o motivo: qualquer visitante pode digitar o documento de outra pessoa.
        if (!orderRepository.findOpenTermInvoices(tenantId, request.customerDocument()).isEmpty()) {
            throw new BusinessException("Não foi possível concluir a compra para este CPF/CNPJ. Entre em contato com a loja.");
        }

        // Determinar Empresa de Origem (Matriz de fulfillment e-commerce)
        CompanyJpaEntity fulfillmentCompany = companyRepository.findAllByTenantId(tenantId).stream()
                .filter(CompanyJpaEntity::isHeadquarters)
                .findFirst()
                .orElseGet(() -> companyRepository.findAllByTenantId(tenantId).stream().findFirst()
                        .orElseThrow(() -> new BusinessException("Nenhuma empresa configurada para expedição.")));

        // Validar estoque disponível para todos os itens (expandindo kits para seus componentes)
        Map<UUID, Integer> requiredBySku = new LinkedHashMap<>();
        Map<UUID, String> labelBySku = new HashMap<>();
        for (CartItem item : cart.getItems()) {
            for (StockDemand demand : expandStockDemands(item.getSkuId(), item.getQuantity(), item.getSkuCode(), item.getProductTitle())) {
                requiredBySku.merge(demand.skuId(), demand.quantity(), Integer::sum);
                labelBySku.putIfAbsent(demand.skuId(), demand.label());
            }
        }
        for (Map.Entry<UUID, Integer> entry : requiredBySku.entrySet()) {
            String label = labelBySku.getOrDefault(entry.getKey(), entry.getKey().toString());
            StockItemJpaEntity stock = stockItemRepository
                    .findByTenantIdAndCompanyIdAndSkuId(tenantId, fulfillmentCompany.getId(), entry.getKey())
                    .orElseThrow(() -> new BusinessException("Item " + label + " sem estoque disponível para expedição."));
            if (stock.getQuantity() - stock.getReservedQuantity() < entry.getValue()) {
                throw new BusinessException("Estoque insuficiente para o produto: " + label);
            }
        }

        // Calcular frete para o checkout
        List<ShippingQuote> quotes = calculateShipping(tenantId, request.shippingAddress().zipCode(),
                request.sessionId(), customerId);
        ShippingQuote selectedQuote = quotes.stream()
                .filter(q -> q.isAvailable() && q.carrier() == request.shippingCarrier() && q.service() == request.shippingService())
                .findFirst()
                .orElseThrow(() -> new BusinessException("A opção de frete escolhida não está mais disponível. Calcule o frete novamente."));

        BigDecimal shippingAmount = selectedQuote.price();

        // Construir itens do pedido
        List<OrderItem> orderItems = new ArrayList<>();
        for (CartItem item : cart.getItems()) {
            SkuJpaEntity sku = skuRepository.findById(item.getSkuId()).orElseThrow();
            orderItems.add(new OrderItem(
                    UUID.randomUUID(),
                    item.getSkuId(),
                    item.getSkuCode(),
                    item.getProductTitle(),
                    item.getQuantity(),
                    item.getUnitPrice(),
                    BigDecimal.ZERO,
                    item.getTotal(),
                    sku.getNcm() != null ? sku.getNcm() : "4901.99.00",
                    sku.getCfop() != null ? sku.getCfop() : "5102"
            ));
        }

        String orderNumber = "PED-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + String.format("%04d", ThreadLocalRandom.current().nextInt(1000, 9999));

        ShippingAddress address = new ShippingAddress(
                request.shippingAddress().street(),
                request.shippingAddress().number(),
                request.shippingAddress().complement(),
                request.shippingAddress().neighborhood(),
                request.shippingAddress().city(),
                request.shippingAddress().state(),
                request.shippingAddress().zipCode()
        );

        Order order = Order.create(tenantId, orderNumber, customerId,
                request.customerName(), request.customerEmail(), request.customerDocument(),
                request.customerPhone(), fulfillmentCompany.getId(), BigDecimal.ZERO,
                shippingAmount, request.shippingCarrier(), request.shippingService(),
                address, orderItems, request.notes());

        // Nunca cobrar um valor diferente do que o cliente viu (preço, promoção ou frete podem ter mudado)
        if (request.expectedTotal() != null && request.expectedTotal().compareTo(order.getTotalAmount()) != 0) {
            throw new BusinessException("O valor da compra mudou para R$ "
                    + order.getTotalAmount().setScale(2, RoundingMode.HALF_UP).toString().replace('.', ',')
                    + ". Confira o resumo e confirme novamente.");
        }

        if (!CHECKOUT_METHODS.contains(request.paymentMethod())) {
            throw new BusinessException("Método de pagamento não suportado para checkout e-commerce: " + request.paymentMethod());
        }
        int installments = request.paymentMethod() == EcommercePaymentMethod.CREDIT_CARD && request.installments() != null
                ? request.installments() : 1;
        OrderPayment payment = new OrderPayment(UUID.randomUUID(), request.paymentMethod(), PaymentGateway.PAGARME, null,
                PaymentStatus.PENDENTE, order.getTotalAmount(), installments, null, null, null, null, null, null, null,
                Instant.now(), Instant.now(), null);
        order.addPayment(payment);
        pagarmeGateway.validate(order, payment, request.cardToken());

        reserveStockForOrder(tenantId, fulfillmentCompany.getId(), order);
        orderRepository.save(order);

        if (auditUseCase != null) {
            auditUseCase.recordEvent("ORDER_CREATED", "ORDER", order.getId().toString(), Map.of(
                    "orderNumber", order.getOrderNumber(),
                    "totalAmount", order.getTotalAmount(),
                    "status", order.getStatus().name(),
                    "itemsCount", order.getItems().size()
            ));
        }

        // Volta se o pagamento for recusado (restoreCart)
        cart.clear();
        cartRepository.save(cart);
        return order;
    }

    /** Grava no pedido o que o gateway respondeu. Não faz nada se um webhook ou outra réplica já resolveu o pagamento. */
    private Order settle(UUID tenantId, UUID orderId, UUID paymentId, PaymentTransactionResult result) {
        Order order = findForUpdate(tenantId, orderId);
        OrderPayment payment = order.getPayments().stream().filter(p -> p.getId().equals(paymentId)).findFirst().orElseThrow();
        if (payment.getStatus() != PaymentStatus.PENDENTE || result.isUnconfirmed()) {
            return order;
        }
        payment.applyGatewayData(result);
        switch (result.status()) {
            case PAGO -> approve(order, payment, "checkout");
            case RECUSADO -> refuse(order, payment);
            default -> orderRepository.save(order);
        }
        return order;
    }

    private Order findForUpdate(UUID tenantId, UUID orderId) {
        return orderRepository.findByIdForUpdate(orderId)
                .filter(o -> o.getTenantId().equals(tenantId))
                .orElseThrow(() -> new BusinessException("Pedido não encontrado com ID: " + orderId));
    }

    /** Pagamento confirmado pelo gateway de um pedido que esperava por ele. */
    private void approve(Order order, OrderPayment payment, String source) {
        boolean stockReserved = order.getStatus() == OrderStatus.AGUARDANDO_PAGAMENTO; // na venda a prazo já foi baixado
        order.markAsPaid(payment.getGatewayTransactionId());
        if (stockReserved) {
            // Liberar reserva e debitar do saldo real
            releaseReservationAndDecrementStock(order.getTenantId(), order.getOriginCompanyId(), order);
        }
        orderRepository.save(order);
        log.info("Pedido {} marcado como PAGO pelo Pagar.me ({})", order.getOrderNumber(), source);
        auditGateway("ORDER_STATUS_GATEWAY_PAID", order, payment, source);
        paymentEventPublisher.publishPaymentApproved(order.getTenantId(), order.getId());
    }

    /** Cobrança recusada: o pedido não vale mais e o estoque reservado volta à venda. */
    private void refuse(Order order, OrderPayment payment) {
        payment.markAsFailed();
        if (order.getStatus() == OrderStatus.AGUARDANDO_PAGAMENTO) {
            order.cancel("pagamento não aprovado");
            cancelReservationForOrder(order.getTenantId(), order.getOriginCompanyId(), order);
        }
        orderRepository.save(order);
        log.info("Pedido {} cancelado: pagamento não aprovado", order.getOrderNumber());
        auditGateway("ORDER_PAYMENT_REFUSED", order, payment, "gateway");
    }

    private void auditGateway(String action, Order order, OrderPayment payment, String source) {
        if (auditUseCase != null) {
            auditUseCase.recordEvent(null, "webhook@pagar.me", "INTEGRATION_GATEWAY", "127.0.0.1", action, "ORDER",
                    order.getId().toString(), Map.of(
                            "orderNumber", order.getOrderNumber(),
                            "gatewayTxId", String.valueOf(payment.getGatewayTransactionId()),
                            "eventType", source,
                            "totalAmount", order.getTotalAmount()
                    ));
        }
    }

    /** Resolve o pagamento cuja cobrança ficou sem resposta (API caiu no meio, ou o Pagar.me não respondeu a tempo). */
    @Override
    public void reconcilePayment(UUID tenantId, UUID orderId) {
        Order order = getOrder(tenantId, orderId);
        for (OrderPayment payment : order.getPayments()) {
            if (!payment.isUnconfirmed()) {
                continue;
            }
            Optional<PaymentTransactionResult> found = pagarmeGateway.find(order, payment);
            PaymentTransactionResult result;
            if (found.isPresent()) {
                result = found.get();
            } else if (payment.getCreatedAt().plus(UNCONFIRMED_GRACE).isAfter(Instant.now())) {
                continue; // ainda pode aparecer
            } else if (order.getStatus() == OrderStatus.AGUARDANDO_PAGAMENTO) {
                result = PaymentTransactionResult.failed(payment.getPaymentMethod(), payment.getAmount(), "cobrança não criada");
            } else {
                result = pagarmeGateway.charge(order, payment, null); // boleto de venda já faturada: emite de novo
                if (result.status() == PaymentStatus.RECUSADO) {
                    log.error("Pedido {} faturado sem boleto: {}", order.getOrderNumber(), result.errorMessage());
                    continue;
                }
            }
            PaymentTransactionResult outcome = result;
            tx.executeWithoutResult(status -> settle(tenantId, orderId, payment.getId(), outcome));
            log.info("Pagamento sem resposta do pedido {} conferido: {}", order.getOrderNumber(), outcome.status());
        }
    }

    @Override
    @Transactional
    public void processPagarmeWebhook(UUID tenantId, String eventId, String eventType, String payload) {
        log.info("Webhook Pagar.me recebido: eventId={}, type={}", eventId, eventType);

        // 1. Garantir idempotência estrita
        if (webhookRepository.isAlreadyProcessed(tenantId, "PAGARME", eventId)) {
            log.info("Webhook {} já processado anteriormente. Descartando com idempotência.", eventId);
            return;
        }

        // 2. Só estes eventos mudam o pedido
        if (PAYMENT_CONFIRMED_EVENTS.contains(eventType)) {
            confirmPayment(tenantId, eventId, eventType, readWebhookData(payload));
        } else if (PAYMENT_FAILED_EVENTS.contains(eventType)) {
            failPayment(tenantId, eventId, eventType, readWebhookData(payload));
        } else if ("charge.refunded".equals(eventType)) {
            registerRefund(tenantId, readWebhookData(payload));
        }

        // 3. Registrar como processado
        webhookRepository.markAsProcessed(tenantId, "PAGARME", eventId, eventType, payload);
    }

    private JsonNode readWebhookData(String payload) {
        try {
            return objectMapper.readTree(payload).path("data");
        } catch (JacksonException e) {
            throw new BusinessException("Webhook do Pagar.me com corpo em formato inválido");
        }
    }

    /** Marca como pago o pedido dono da transação, se o valor conferir. */
    private void confirmPayment(UUID tenantId, String eventId, String eventType, JsonNode data) {
        // A trava evita baixa dupla de estoque: order.paid e charge.paid chegam quase juntos, com ids diferentes.
        PaymentMatch match = findPayment(tenantId, data).orElse(null);
        if (match == null) {
            log.warn("Webhook {} ({}) não corresponde a nenhum pedido da loja {}", eventId, eventType, tenantId);
            return;
        }
        Order order = match.order();
        OrderPayment payment = match.payment();
        if (order.getStatus() == OrderStatus.CANCELADO
                && (payment.getStatus() == PaymentStatus.CANCELADO || payment.getStatus() == PaymentStatus.RECUSADO)) {
            log.error("Pedido {} foi pago no Pagar.me depois de cancelado. Confira no painel do Pagar.me se o valor foi devolvido.",
                    order.getOrderNumber());
            return;
        }
        // Venda a prazo é quitada depois do faturamento (ou do envio)
        if (order.getStatus() != OrderStatus.AGUARDANDO_PAGAMENTO && !order.hasOpenTermInvoice()) {
            log.info("Webhook {} ({}) ignorado: pedido {} está {}", eventId, eventType, order.getOrderNumber(), order.getStatus());
            return;
        }
        // O Pagar.me informa valores em centavos
        JsonNode amount = data.path("amount");
        if (!amount.isNumber() || payment.getAmount().movePointRight(2).compareTo(amount.decimalValue()) != 0) {
            log.error("Webhook {} ({}) com valor divergente para o pedido {}: esperado {}, recebido {} centavos. Pedido NÃO foi marcado como pago.",
                    eventId, eventType, order.getOrderNumber(), payment.getAmount(), amount);
            return;
        }

        approve(order, payment, eventType);
    }

    /** Cartão recusado depois da análise, PIX que venceu: o pedido é cancelado e o estoque, liberado. */
    private void failPayment(UUID tenantId, String eventId, String eventType, JsonNode data) {
        findPayment(tenantId, data).ifPresent(match -> {
            if (match.payment().getStatus() == PaymentStatus.PENDENTE
                    && match.order().getStatus() == OrderStatus.AGUARDANDO_PAGAMENTO) {
                log.info("Webhook {} ({}): pagamento não concluído", eventId, eventType);
                refuse(match.order(), match.payment());
            }
        });
    }

    /** Estorno concluído, pedido aqui ou no painel do Pagar.me. O pedido em si não muda. */
    private void registerRefund(UUID tenantId, JsonNode data) {
        findPayment(tenantId, data).ifPresent(match -> {
            if (match.payment().getStatus() == PaymentStatus.PAGO) {
                match.payment().markAsRefunded();
                orderRepository.save(match.order());
                auditGateway("ORDER_PAYMENT_REFUNDED", match.order(), match.payment(), "charge.refunded");
            }
        });
    }

    private record PaymentMatch(Order order, OrderPayment payment) {}

    /** Pedido (travado) e pagamento a que o evento se refere. */
    private Optional<PaymentMatch> findPayment(UUID tenantId, JsonNode data) {
        Set<String> gatewayIds = extractGatewayIds(data);
        if (gatewayIds.isEmpty()) {
            return Optional.empty();
        }
        Optional<PaymentMatch> byId = orderRepository.findByGatewayTransactionIdsForUpdate(tenantId, gatewayIds)
                .flatMap(order -> order.getPayments().stream()
                        .filter(p -> gatewayIds.contains(p.getGatewayTransactionId())
                                || (p.getGatewayChargeId() != null && gatewayIds.contains(p.getGatewayChargeId())))
                        .findFirst().map(p -> new PaymentMatch(order, p)));
        return byId.isPresent() ? byId : findUnconfirmedByCode(tenantId, data);
    }

    /** O aviso chegou antes de o id do Pagar.me ser gravado aqui: acha pelo código que enviamos (número do pedido-pagamento). */
    private Optional<PaymentMatch> findUnconfirmedByCode(UUID tenantId, JsonNode data) {
        String code = data.path("order").path("code").asString(data.path("code").asString(""));
        int separator = code.lastIndexOf('-');
        if (separator <= 0) {
            return Optional.empty();
        }
        String paymentPrefix = code.substring(separator + 1);
        boolean isCharge = data.path("order").isObject();
        String gatewayOrderId = (isCharge ? data.path("order") : data).path("id").asString(null);
        String chargeId = (isCharge ? data : data.path("charges").path(0)).path("id").asString(null);
        return orderRepository.findByTenantIdAndOrderNumber(tenantId, code.substring(0, separator))
                .map(order -> findForUpdate(tenantId, order.getId()))
                .flatMap(order -> order.getPayments().stream()
                        .filter(p -> p.isUnconfirmed() && paymentPrefix.length() == 8 && p.getId().toString().startsWith(paymentPrefix))
                        .findFirst().map(p -> {
                            p.linkGateway(gatewayOrderId, chargeId);
                            return new PaymentMatch(order, p);
                        }));
    }

    /** Ids do gateway presentes no evento: pedido ou cobrança (data), pedido da cobrança e transações. */
    private Set<String> extractGatewayIds(JsonNode data) {
        List<JsonNode> nodes = new ArrayList<>(List.of(data, data.path("order"), data.path("last_transaction")));
        for (JsonNode charge : data.path("charges")) {
            nodes.add(charge);
            nodes.add(charge.path("last_transaction"));
        }
        Set<String> ids = new HashSet<>();
        for (JsonNode node : nodes) {
            String id = node.path("id").asString("");
            if (!id.isBlank()) {
                ids.add(id);
            }
        }
        return ids;
    }

    @Override
    @Transactional(readOnly = true)
    public Order getOrder(UUID tenantId, UUID orderId) {
        return orderRepository.findById(orderId)
                .filter(o -> o.getTenantId().equals(tenantId))
                .orElseThrow(() -> new BusinessException("Pedido não encontrado com ID: " + orderId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Order> listOrders(UUID tenantId, int page, int size) {
        return orderRepository.findAllByTenantId(tenantId, page, size);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasPurchased(UUID tenantId, UUID customerId, UUID skuId) {
        return orderRepository.hasPurchased(tenantId, customerId, skuId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Order> listOrdersByCustomer(UUID tenantId, UUID customerId) {
        return orderRepository.findAllByTenantIdAndCustomerId(tenantId, customerId);
    }

    @Override
    @Transactional
    public Order shipOrder(UUID tenantId, UUID orderId, String trackingCode, String trackingUrl) {
        Order order = getOrder(tenantId, orderId);
        order.ship(trackingCode, trackingUrl);
        Order saved = orderRepository.save(order);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("ORDER_STATUS_SHIPPED", "ORDER", saved.getId().toString(), Map.of(
                    "orderNumber", saved.getOrderNumber(),
                    "trackingCode", trackingCode != null ? trackingCode : "",
                    "trackingUrl", trackingUrl != null ? trackingUrl : ""
            ));
        }
        return saved;
    }

    @Override
    @Transactional
    public Order deliverOrder(UUID tenantId, UUID orderId) {
        Order order = getOrder(tenantId, orderId);
        order.deliver();
        Order saved = orderRepository.save(order);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("ORDER_STATUS_DELIVERED", "ORDER", saved.getId().toString(), Map.of(
                    "orderNumber", saved.getOrderNumber()
            ));
        }
        return saved;
    }

    /**
     * Primeiro devolve o dinheiro, depois cancela: se o Pagar.me não aceitar o estorno, o pedido continua como está e a
     * equipe fica sabendo. Repetir é seguro, porque a cobrança já cancelada não é estornada de novo.
     *
     * @param refundedOutside a loja já devolveu o valor por fora: não estorna no Pagar.me
     */
    @Override
    public Order cancelOrder(UUID tenantId, UUID orderId, String reason, boolean refundedOutside) {
        Order current = getOrder(tenantId, orderId);
        current.requireCancelable();
        Map<UUID, ChargeCancellation> cancelled = new HashMap<>();
        for (OrderPayment payment : current.getPayments()) {
            cancelCharge(current, payment, refundedOutside).ifPresent(result -> cancelled.put(payment.getId(), result));
        }
        return tx.execute(status -> cancelInDatabase(tenantId, orderId, reason, cancelled));
    }

    private Optional<ChargeCancellation> cancelCharge(Order order, OrderPayment payment, boolean refundedOutside) {
        boolean paid = payment.getStatus() == PaymentStatus.PAGO;
        if (!paid && payment.getStatus() != PaymentStatus.PENDENTE) {
            return Optional.empty();
        }
        String chargeId = payment.getGatewayChargeId();
        if (payment.isUnconfirmed()) {
            chargeId = pagarmeGateway.find(order, payment).map(PaymentTransactionResult::gatewayChargeId).orElse(null);
            if (chargeId == null && pagarmeGateway.mode(order.getTenantId()) != PaymentMode.SIMULADO) {
                throw new BusinessException("O pagamento deste pedido ainda está sendo conferido com o Pagar.me. Tente de novo em alguns minutos.");
            }
        }
        if (chargeId == null || (paid && refundedOutside)) {
            return Optional.empty(); // simulado, anterior à integração ou recebido por fora
        }
        try {
            return Optional.of(pagarmeGateway.cancelCharge(order.getTenantId(), chargeId));
        } catch (BusinessException e) {
            if (paid) {
                throw new BusinessException("O pedido não foi cancelado porque o estorno falhou. " + e.getMessage());
            }
            log.warn("Pedido {} cancelado, mas a cobrança {} segue aberta no Pagar.me: {}", order.getOrderNumber(), chargeId, e.getMessage());
            return Optional.empty();
        }
    }

    private Order cancelInDatabase(UUID tenantId, UUID orderId, String reason, Map<UUID, ChargeCancellation> cancelled) {
        Order order = findForUpdate(tenantId, orderId);
        OrderStatus oldStatus = order.getStatus();
        String note = cancelled.containsValue(ChargeCancellation.EM_PROCESSAMENTO)
                ? reason + " (estorno pedido ao Pagar.me, ainda em processamento)" : reason;
        order.cancel(note);
        order.getPayments().stream()
                .filter(p -> cancelled.get(p.getId()) == ChargeCancellation.ESTORNADA)
                .forEach(OrderPayment::markAsRefunded);

        // Se estava pago ou com estoque reservado, devolver ao estoque
        if (oldStatus == OrderStatus.PAGO || oldStatus == OrderStatus.FATURADO_A_PRAZO) {
            restockOrder(tenantId, order.getOriginCompanyId(), order);
        } else if (oldStatus == OrderStatus.AGUARDANDO_PAGAMENTO) {
            cancelReservationForOrder(tenantId, order.getOriginCompanyId(), order);
        }

        Order saved = orderRepository.save(order);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("ORDER_STATUS_CANCELLED", "ORDER", saved.getId().toString(), Map.of(
                    "orderNumber", saved.getOrderNumber(),
                    "reason", reason != null ? reason : "",
                    "previousStatus", oldStatus.name()
            ));
        }
        return saved;
    }

    @Override
    public Order generateOrderBoleto(UUID tenantId, UUID orderId, Integer dueDays, LocalDate dueDate) {
        Order order = getOrder(tenantId, orderId);
        if (order.getStatus() == OrderStatus.CANCELADO) {
            throw new BusinessException("Não é possível gerar boleto para pedido cancelado.");
        }
        if (order.getPaidAt() != null && order.getPayments().stream().noneMatch(p -> p.getStatus() == PaymentStatus.PENDENTE)) {
            throw new BusinessException("Este pedido já está pago.");
        }

        LocalDate today = LocalDate.now();
        LocalDate effectiveDueDate;
        if (dueDate != null) {
            effectiveDueDate = dueDate;
        } else {
            int days = (dueDays != null && dueDays > 0) ? dueDays : 30;
            effectiveDueDate = today.plusDays(days);
        }
        if (effectiveDueDate.isBefore(today)) {
            throw new BusinessException("O vencimento do boleto não pode ser uma data passada.");
        }
        OrderPayment pending = order.getPayments().stream()
                .filter(p -> p.getStatus() == PaymentStatus.PENDENTE)
                .findFirst()
                .orElse(null);
        // Id estável para o mesmo boleto: repetir depois de uma falha não emite dois
        UUID boletoId = UUID.nameUUIDFromBytes((order.getId() + "|" + effectiveDueDate + "|"
                + (pending != null ? pending.getGatewayTransactionId() : "")).getBytes(StandardCharsets.UTF_8));
        OrderPayment boleto = new OrderPayment(boletoId, EcommercePaymentMethod.FATURAMENTO_A_PRAZO, PaymentGateway.PAGARME, null,
                PaymentStatus.PENDENTE, order.getTotalAmount(), 1, null, null, null, null, effectiveDueDate, null, null,
                Instant.now(), Instant.now(), null);
        pagarmeGateway.validate(order, boleto, null);
        PaymentTransactionResult result = pagarmeGateway.charge(order, boleto, null);
        if (result.status() == PaymentStatus.RECUSADO) {
            throw new BusinessException(result.errorMessage());
        }
        if (result.isUnconfirmed()) {
            throw new BusinessException("O Pagar.me não respondeu a tempo. Tente gerar de novo com o mesmo vencimento: não sai boleto repetido.");
        }

        String oldChargeId = pending != null ? pending.getGatewayChargeId() : null;
        Order saved = tx.execute(status -> saveBoleto(tenantId, orderId, pending != null ? pending.getId() : null, result, effectiveDueDate));
        if (oldChargeId != null) {
            try {
                pagarmeGateway.cancelCharge(tenantId, oldChargeId); // senão o cliente poderia pagar as duas
            } catch (BusinessException e) {
                log.warn("Boleto novo do pedido {} emitido, mas a cobrança anterior {} segue aberta no Pagar.me: {}",
                        order.getOrderNumber(), oldChargeId, e.getMessage());
            }
        }
        return saved;
    }

    private Order saveBoleto(UUID tenantId, UUID orderId, UUID pendingId, PaymentTransactionResult result, LocalDate effectiveDueDate) {
        Order order = findForUpdate(tenantId, orderId);
        OrderPayment payment = order.getPayments().stream().filter(p -> p.getId().equals(pendingId)).findFirst().orElse(null);
        if (order.getStatus() == OrderStatus.CANCELADO || (payment != null && payment.getStatus() != PaymentStatus.PENDENTE)) {
            throw new BusinessException("O pedido foi pago ou cancelado enquanto o boleto era gerado. Cancele a cobrança "
                    + result.gatewayChargeId() + " no painel do Pagar.me.");
        }
        if (payment == null) {
            payment = new OrderPayment(UUID.randomUUID(), EcommercePaymentMethod.BOLETO, PaymentGateway.PAGARME, null,
                    PaymentStatus.PENDENTE, order.getTotalAmount(), 1, null, null, null, null, null, null, null,
                    Instant.now(), Instant.now(), null);
            order.addPayment(payment);
        }
        payment.applyGatewayData(result);

        Order saved = orderRepository.save(order);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("ORDER_BOLETO_GENERATED", "ORDER", saved.getId().toString(), Map.of(
                    "orderNumber", saved.getOrderNumber(),
                    "dueDate", effectiveDueDate.toString(),
                    "dueDays", Math.max(1, (int) ChronoUnit.DAYS.between(LocalDate.now(), effectiveDueDate))
            ));
        }
        return saved;
    }

    @Override
    @Transactional
    public Order confirmOrderPayment(UUID tenantId, UUID orderId, String transactionId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .filter(o -> o.getTenantId().equals(tenantId))
                .orElseThrow(() -> new BusinessException("Pedido não encontrado com ID: " + orderId));
        if (order.getStatus() == OrderStatus.CANCELADO) {
            throw new BusinessException("Não é possível confirmar pagamento de pedido cancelado.");
        }
        if (order.getPaidAt() != null && order.getPayments().stream().noneMatch(p -> p.getStatus() == PaymentStatus.PENDENTE)) {
            throw new BusinessException("O pagamento deste pedido já foi confirmado.");
        }
        if (order.getStatus() == OrderStatus.AGUARDANDO_PAGAMENTO && order.getOriginCompanyId() != null) {
            releaseReservationAndDecrementStock(tenantId, order.getOriginCompanyId(), order);
        }
        String effectiveTxId = (transactionId != null && !transactionId.isBlank())
                ? transactionId.trim()
                : "manual_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

        order.markAsPaid(effectiveTxId);
        Order saved = orderRepository.save(order);
        paymentEventPublisher.publishPaymentApproved(tenantId, saved.getId());
        if (auditUseCase != null) {
            auditUseCase.recordEvent("ORDER_PAYMENT_CONFIRMED", "ORDER", saved.getId().toString(), Map.of(
                    "orderNumber", saved.getOrderNumber(),
                    "transactionId", effectiveTxId,
                    "status", saved.getStatus().name()
            ));
        }
        return saved;
    }

    @Override
    @Transactional
    public Order createDonationOrder(DonationRequest donation, BigDecimal shippingAmount) {
        UUID tenantId = donation.tenantId();
        for (StockDemand demand : expandStockDemands(donation.skuId(), donation.quantity(), donation.skuCode(), donation.productTitle())) {
            int available = stockItemRepository.findByTenantIdAndCompanyIdAndSkuId(tenantId, donation.companyId(), demand.skuId())
                    .map(s -> s.getQuantity() - s.getReservedQuantity()).orElse(0);
            if (available < demand.quantity()) {
                throw new BusinessException("Estoque insuficiente para doar: " + demand.label());
            }
        }
        String ncm = skuRepository.findById(donation.skuId()).map(SkuJpaEntity::getNcm).orElse("4901.99.00");
        OrderItem item = new OrderItem(UUID.randomUUID(), donation.skuId(), donation.skuCode(), donation.productTitle(),
                donation.quantity(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, ncm, "5910");
        String orderNumber = "PED-DOA-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + String.format("%04d", ThreadLocalRandom.current().nextInt(1000, 9999));
        Order order = Order.create(tenantId, orderNumber, donation.customerId(), donation.customerName(),
                donation.customerEmail(), donation.customerDocument(), donation.customerPhone(), donation.companyId(),
                BigDecimal.ZERO, shippingAmount, donation.shippingCarrier(), donation.shippingService(),
                donation.shippingAddress(), List.of(item), donation.message());
        order.classifyAs(OrderType.DOACAO);

        boolean paid = order.getTotalAmount().signum() == 0;
        if (paid) {
            order.markAsPaid(null);
            decrementStockForOrder(tenantId, donation.companyId(), order);
        } else {
            reserveStockForOrder(tenantId, donation.companyId(), order);
        }
        Order saved = orderRepository.save(order);
        return paid ? saved : generateOrderBoleto(tenantId, saved.getId(), DONATION_SHIPPING_DUE_DAYS, null);
    }

    // --- Auxiliares de Estoque ---

    private record StockDemand(UUID skuId, int quantity, String reasonSuffix, String label) {}

    private boolean isDigitalSku(SkuJpaEntity sku) {
        return sku != null && "DIGITAL_EBOOK".equalsIgnoreCase(sku.getBindingType());
    }

    private List<StockDemand> expandStockDemands(UUID skuId, int quantity, String skuCode, String title) {
        List<BundleItemJpaEntity> bundleItems = bundleItemRepository != null
                ? bundleItemRepository.findAllByBundleSkuId(skuId)
                : List.of();
        if (bundleItems.isEmpty()) {
            boolean digital = skuRepository.findById(skuId).map(this::isDigitalSku).orElse(false);
            if (digital) {
                return List.of();
            }
            return List.of(new StockDemand(skuId, quantity, "", title != null ? title : skuCode));
        }
        List<StockDemand> demands = new ArrayList<>();
        for (BundleItemJpaEntity bi : bundleItems) {
            boolean componentDigital = skuRepository.findById(bi.getItemSkuId())
                    .map(this::isDigitalSku)
                    .orElse(false);
            if (componentDigital) {
                continue;
            }
            demands.add(new StockDemand(
                    bi.getItemSkuId(),
                    quantity * Math.max(1, bi.getQuantity()),
                    " (Kit " + skuCode + ")",
                    title != null ? title : skuCode
            ));
        }
        return demands;
    }

    private void lockStockOf(UUID tenantId, UUID companyId, Order order) {
        stockItemRepository.lockForUpdate(tenantId, List.of(companyId), order.getItems().stream()
                .flatMap(i -> expandStockDemands(i.getSkuId(), i.getQuantity(), i.getSkuCode(), i.getProductTitle()).stream())
                .map(StockDemand::skuId).distinct().toList());
    }

    private void decrementStockForOrder(UUID tenantId, UUID companyId, Order order) {
        lockStockOf(tenantId, companyId, order);
        for (OrderItem item : order.getItems()) {
            for (StockDemand demand : expandStockDemands(item.getSkuId(), item.getQuantity(), item.getSkuCode(), item.getProductTitle())) {
                StockItemJpaEntity stock = stockItemRepository
                        .findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, demand.skuId())
                        .orElseThrow(() -> new BusinessException("Estoque não localizado para SKU: " + item.getSkuCode()));
                if (stock.getQuantity() - stock.getReservedQuantity() < demand.quantity()) {
                    throw new BusinessException("Estoque insuficiente para o produto: " + demand.label());
                }
                stock.setQuantity(stock.getQuantity() - demand.quantity());
                stock.setUpdatedAt(Instant.now());
                stockItemRepository.save(stock);

                StockMovementJpaEntity movement = StockMovementJpaEntity.builder()
                        .id(UUID.randomUUID())
                        .tenantId(tenantId)
                        .companyId(companyId)
                        .skuId(demand.skuId())
                        .movementType(MovementType.VENDA_ECOMMERCE.name())
                        .quantityChange(-demand.quantity())
                        .balanceAfter(stock.getQuantity())
                        .referenceId(order.getId())
                        .reason("Venda E-commerce Pedido " + order.getOrderNumber() + demand.reasonSuffix())
                        .createdAt(Instant.now())
                        .build();
                stockMovementRepository.save(movement);
            }
        }
    }

    private void reserveStockForOrder(UUID tenantId, UUID companyId, Order order) {
        lockStockOf(tenantId, companyId, order);
        for (OrderItem item : order.getItems()) {
            for (StockDemand demand : expandStockDemands(item.getSkuId(), item.getQuantity(), item.getSkuCode(), item.getProductTitle())) {
                StockItemJpaEntity stock = stockItemRepository
                        .findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, demand.skuId())
                        .orElseThrow(() -> new BusinessException("Estoque não localizado para SKU: " + item.getSkuCode()));
                if (stock.getQuantity() - stock.getReservedQuantity() < demand.quantity()) {
                    throw new BusinessException("Estoque insuficiente para o produto: " + demand.label());
                }
                stock.setReservedQuantity(stock.getReservedQuantity() + demand.quantity());
                stock.setUpdatedAt(Instant.now());
                stockItemRepository.save(stock);

                StockMovementJpaEntity movement = StockMovementJpaEntity.builder()
                        .id(UUID.randomUUID())
                        .tenantId(tenantId)
                        .companyId(companyId)
                        .skuId(demand.skuId())
                        .movementType(MovementType.RESERVA.name())
                        .quantityChange(demand.quantity())
                        .balanceAfter(stock.getQuantity() - stock.getReservedQuantity())
                        .referenceId(order.getId())
                        .reason("Reserva para Pedido E-commerce " + order.getOrderNumber() + demand.reasonSuffix())
                        .createdAt(Instant.now())
                        .build();
                stockMovementRepository.save(movement);
            }
        }
    }

    private void releaseReservationAndDecrementStock(UUID tenantId, UUID companyId, Order order) {
        lockStockOf(tenantId, companyId, order);
        for (OrderItem item : order.getItems()) {
            for (StockDemand demand : expandStockDemands(item.getSkuId(), item.getQuantity(), item.getSkuCode(), item.getProductTitle())) {
                StockItemJpaEntity stock = stockItemRepository
                        .findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, demand.skuId())
                        .orElseThrow();
                stock.setReservedQuantity(Math.max(0, stock.getReservedQuantity() - demand.quantity()));
                stock.setQuantity(stock.getQuantity() - demand.quantity());
                stock.setUpdatedAt(Instant.now());
                stockItemRepository.save(stock);

                StockMovementJpaEntity movement = StockMovementJpaEntity.builder()
                        .id(UUID.randomUUID())
                        .tenantId(tenantId)
                        .companyId(companyId)
                        .skuId(demand.skuId())
                        .movementType(MovementType.VENDA_ECOMMERCE.name())
                        .quantityChange(-demand.quantity())
                        .balanceAfter(stock.getQuantity())
                        .referenceId(order.getId())
                        .reason("Compensação de Pagamento Pedido " + order.getOrderNumber() + demand.reasonSuffix())
                        .createdAt(Instant.now())
                        .build();
                stockMovementRepository.save(movement);
            }
        }
    }

    private void cancelReservationForOrder(UUID tenantId, UUID companyId, Order order) {
        lockStockOf(tenantId, companyId, order);
        for (OrderItem item : order.getItems()) {
            for (StockDemand demand : expandStockDemands(item.getSkuId(), item.getQuantity(), item.getSkuCode(), item.getProductTitle())) {
                StockItemJpaEntity stock = stockItemRepository
                        .findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, demand.skuId())
                        .orElse(null);
                if (stock != null) {
                    stock.setReservedQuantity(Math.max(0, stock.getReservedQuantity() - demand.quantity()));
                    stock.setUpdatedAt(Instant.now());
                    stockItemRepository.save(stock);
                }
            }
        }
    }

    private void restockOrder(UUID tenantId, UUID companyId, Order order) {
        lockStockOf(tenantId, companyId, order);
        for (OrderItem item : order.getItems()) {
            for (StockDemand demand : expandStockDemands(item.getSkuId(), item.getQuantity(), item.getSkuCode(), item.getProductTitle())) {
                StockItemJpaEntity stock = stockItemRepository
                        .findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, demand.skuId())
                        .orElse(null);
                if (stock != null) {
                    stock.setQuantity(stock.getQuantity() + demand.quantity());
                    stock.setUpdatedAt(Instant.now());
                    stockItemRepository.save(stock);

                    StockMovementJpaEntity movement = StockMovementJpaEntity.builder()
                            .id(UUID.randomUUID())
                            .tenantId(tenantId)
                            .companyId(companyId)
                            .skuId(demand.skuId())
                            .movementType(MovementType.ENTRADA_AVULSA.name())
                            .quantityChange(demand.quantity())
                            .balanceAfter(stock.getQuantity())
                            .referenceId(order.getId())
                            .reason("Estorno / Cancelamento Pedido " + order.getOrderNumber() + demand.reasonSuffix())
                            .createdAt(Instant.now())
                            .build();
                    stockMovementRepository.save(movement);
                }
            }
        }
    }
}
