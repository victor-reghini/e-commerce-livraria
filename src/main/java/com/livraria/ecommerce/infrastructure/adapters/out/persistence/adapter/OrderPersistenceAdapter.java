package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import com.livraria.ecommerce.domain.model.common.HistoryPage;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderItem;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.ecommerce.OrderType;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentGateway;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingCarrier;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingService;
import com.livraria.ecommerce.domain.model.ecommerce.TaxDocument;
import com.livraria.ecommerce.domain.port.out.OrderRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.OrderItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.OrderJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.OrderPaymentJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataOrderItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataOrderPaymentRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataOrderRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class OrderPersistenceAdapter implements OrderRepositoryPort {

    private final SpringDataOrderRepository orderRepository;
    private final SpringDataOrderItemRepository orderItemRepository;
    private final SpringDataOrderPaymentRepository orderPaymentRepository;

    public OrderPersistenceAdapter(SpringDataOrderRepository orderRepository,
                                  SpringDataOrderItemRepository orderItemRepository,
                                  SpringDataOrderPaymentRepository orderPaymentRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.orderPaymentRepository = orderPaymentRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Order> findById(UUID id) {
        return orderRepository.findById(id).map(this::toDomain);
    }

    @Override
    @Transactional
    public Optional<Order> findByIdForUpdate(UUID id) {
        return orderRepository.findByIdForUpdate(id).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Order> findByTenantIdAndOrderNumber(UUID tenantId, String orderNumber) {
        return orderRepository.findByTenantIdAndOrderNumber(tenantId, orderNumber).map(this::toDomain);
    }

    @Override
    @Transactional
    public Optional<Order> findByGatewayTransactionIdsForUpdate(UUID tenantId, Collection<String> gatewayTransactionIds) {
        return orderRepository.findByGatewayTransactionIdsForUpdate(tenantId, gatewayTransactionIds).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Order> findAllByTenantIdAndCustomerId(UUID tenantId, UUID customerId) {
        return orderRepository.findAllByTenantIdAndCustomerIdOrderByCreatedAtDesc(tenantId, customerId)
                .stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Order> findAllByTenantId(UUID tenantId, int page, int size) {
        return orderRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId, PageRequest.of(page, size))
                .stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Order> findAllByIds(UUID tenantId, Collection<UUID> ids) {
        return ids.isEmpty() ? List.of()
                : orderRepository.findAllByTenantIdAndIdIn(tenantId, ids).stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public HistoryPage<Order, OrderStatus> findAwaitingInvoice(UUID tenantId, Collection<UUID> companyIds, PageSlice slice) {
        var page = orderRepository.findAwaitingInvoice(tenantId, companyIds == null,
                companyIds == null ? List.of() : companyIds, PageRequest.of(slice.page(), slice.size()));
        return new HistoryPage<>(page.map(this::toDomain).getContent(), page.getTotalElements(), Map.of());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Order> findAllByTenantIdAndStatus(UUID tenantId, OrderStatus status) {
        return orderRepository.findAllByTenantIdAndStatusOrderByCreatedAtDesc(tenantId, status.name())
                .stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasPurchased(UUID tenantId, UUID customerId, UUID skuId) {
        return orderRepository.hasPurchased(tenantId, customerId, skuId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<OpenInvoice> findOpenTermInvoices(UUID tenantId, String customerDocument) {
        return orderRepository.findOpenTermInvoices(tenantId, TaxDocument.normalize(customerDocument));
    }

    @Override
    @Transactional
    public void lockCustomerCredit(UUID tenantId, String customerDocument) {
        orderRepository.lockByKey("credito:" + tenantId + ":" + TaxDocument.normalize(customerDocument));
    }

    @Override
    @Transactional
    public Order save(Order order) {
        ShippingAddress addr = order.getShippingAddress();
        OrderJpaEntity entity = OrderJpaEntity.builder()
                .id(order.getId())
                .tenantId(order.getTenantId())
                .orderNumber(order.getOrderNumber())
                .customerId(order.getCustomerId())
                .customerName(order.getCustomerName())
                .customerEmail(order.getCustomerEmail())
                .customerDocument(order.getCustomerDocument())
                .customerPhone(order.getCustomerPhone())
                .originCompanyId(order.getOriginCompanyId())
                .status(order.getStatus().name())
                .subtotal(order.getSubtotal())
                .discount(order.getDiscount())
                .shippingAmount(order.getShippingAmount())
                .totalAmount(order.getTotalAmount())
                .shippingCarrier(order.getShippingCarrier() != null ? order.getShippingCarrier().name() : null)
                .shippingService(order.getShippingService() != null ? order.getShippingService().name() : null)
                .trackingCode(order.getTrackingCode())
                .trackingUrl(order.getTrackingUrl())
                .shippingAddressStreet(addr != null ? addr.street() : null)
                .shippingAddressNumber(addr != null ? addr.number() : null)
                .shippingAddressComplement(addr != null ? addr.complement() : null)
                .shippingAddressNeighborhood(addr != null ? addr.neighborhood() : null)
                .shippingAddressCity(addr != null ? addr.city() : null)
                .shippingAddressState(addr != null ? addr.state() : null)
                .shippingAddressZipCode(addr != null ? addr.zipCode() : null)
                .notes(order.getNotes())
                .createdAt(order.getCreatedAt())
                .updatedAt(order.getUpdatedAt())
                .paidAt(order.getPaidAt())
                .shippedAt(order.getShippedAt())
                .deliveredAt(order.getDeliveredAt())
                .canceledAt(order.getCanceledAt())
                .orderType(order.getOrderType() != null ? order.getOrderType().name() : null)
                .build();

        // Os filhos vão pela coleção do agregado (cascade + orphanRemoval): salvá-los à parte faz o merge do pai, com a
        // coleção vazia, apagar do banco todos os filhos existentes a cada atualização.
        for (OrderItem item : order.getItems()) {
            OrderItemJpaEntity itemEntity = OrderItemJpaEntity.builder()
                    .id(item.getId())
                    .tenantId(order.getTenantId())
                    .order(entity)
                    .skuId(item.getSkuId())
                    .skuCode(item.getSkuCode())
                    .productTitle(item.getProductTitle())
                    .quantity(item.getQuantity())
                    .unitPrice(item.getUnitPrice())
                    .discount(item.getDiscount())
                    .total(item.getTotal())
                    .ncm(item.getNcm())
                    .cfop(item.getCfop())
                    .build();
            entity.getItems().add(itemEntity);
        }

        for (OrderPayment p : order.getPayments()) {
            OrderPaymentJpaEntity paymentEntity = OrderPaymentJpaEntity.builder()
                    .id(p.getId())
                    .tenantId(order.getTenantId())
                    .order(entity)
                    .paymentMethod(p.getPaymentMethod().name())
                    .gateway(p.getGateway().name())
                    .gatewayTransactionId(p.getGatewayTransactionId())
                    .gatewayChargeId(p.getGatewayChargeId())
                    .status(p.getStatus().name())
                    .amount(p.getAmount())
                    .installments(p.getInstallments())
                    .pixQrCode(p.getPixQrCode())
                    .pixCopiaCola(p.getPixCopiaCola())
                    .boletoBarcode(p.getBoletoBarcode())
                    .boletoUrl(p.getBoletoUrl())
                    .boletoDueDate(p.getBoletoDueDate())
                    .cardBrand(p.getCardBrand())
                    .cardLastFour(p.getCardLastFour())
                    .createdAt(p.getCreatedAt())
                    .updatedAt(p.getUpdatedAt())
                    .paidAt(p.getPaidAt())
                    .build();
            entity.getPayments().add(paymentEntity);
        }
        orderRepository.save(entity);

        return order;
    }

    private Order toDomain(OrderJpaEntity entity) {
        List<OrderItemJpaEntity> itemEntities = orderItemRepository.findAllByTenantIdAndOrderId(entity.getTenantId(), entity.getId());
        List<OrderPaymentJpaEntity> paymentEntities = orderPaymentRepository.findAllByTenantIdAndOrderId(entity.getTenantId(), entity.getId());

        List<OrderItem> domainItems = itemEntities.stream().map(i -> new OrderItem(
                i.getId(),
                i.getSkuId(),
                i.getSkuCode(),
                i.getProductTitle(),
                i.getQuantity(),
                i.getUnitPrice(),
                i.getDiscount(),
                i.getTotal(),
                i.getNcm(),
                i.getCfop()
        )).toList();

        List<OrderPayment> domainPayments = paymentEntities.stream().map(this::toDomain).toList();

        ShippingAddress address = null;
        if (entity.getShippingAddressStreet() != null || entity.getShippingAddressZipCode() != null) {
            address = new ShippingAddress(
                    entity.getShippingAddressStreet(),
                    entity.getShippingAddressNumber(),
                    entity.getShippingAddressComplement(),
                    entity.getShippingAddressNeighborhood(),
                    entity.getShippingAddressCity(),
                    entity.getShippingAddressState(),
                    entity.getShippingAddressZipCode()
            );
        }

        ShippingCarrier carrier = entity.getShippingCarrier() != null ? ShippingCarrier.valueOf(entity.getShippingCarrier()) : null;
        ShippingService service = entity.getShippingService() != null ? ShippingService.valueOf(entity.getShippingService()) : null;

        Order order = new Order(
                entity.getId(),
                entity.getTenantId(),
                entity.getOrderNumber(),
                entity.getCustomerId(),
                entity.getCustomerName(),
                entity.getCustomerEmail(),
                entity.getCustomerDocument(),
                entity.getCustomerPhone(),
                entity.getOriginCompanyId(),
                OrderStatus.valueOf(entity.getStatus()),
                entity.getSubtotal(),
                entity.getDiscount(),
                entity.getShippingAmount(),
                entity.getTotalAmount(),
                carrier,
                service,
                entity.getTrackingCode(),
                entity.getTrackingUrl(),
                address,
                domainItems,
                domainPayments,
                entity.getNotes(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getPaidAt(),
                entity.getShippedAt(),
                entity.getDeliveredAt(),
                entity.getCanceledAt()
        );
        order.classifyAs(entity.getOrderType() != null ? OrderType.valueOf(entity.getOrderType()) : null);
        return order;
    }

    private OrderPayment toDomain(OrderPaymentJpaEntity p) {
        OrderPayment payment = new OrderPayment(
                p.getId(),
                EcommercePaymentMethod.valueOf(p.getPaymentMethod()),
                PaymentGateway.valueOf(p.getGateway()),
                p.getGatewayTransactionId(),
                PaymentStatus.valueOf(p.getStatus()),
                p.getAmount(),
                p.getInstallments(),
                p.getPixQrCode(),
                p.getPixCopiaCola(),
                p.getBoletoBarcode(),
                p.getBoletoUrl(),
                p.getBoletoDueDate(),
                p.getCardBrand(),
                p.getCardLastFour(),
                p.getCreatedAt(),
                p.getUpdatedAt(),
                p.getPaidAt()
        );
        if (p.getGatewayChargeId() != null) {
            payment.linkGateway(null, p.getGatewayChargeId());
        }
        return payment;
    }
}
