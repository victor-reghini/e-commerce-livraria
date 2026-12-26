package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudgetItem;
import com.livraria.ecommerce.domain.model.ecommerce.EcommercePaymentMethod;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OrderItem;
import com.livraria.ecommerce.domain.model.ecommerce.OrderPayment;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentGateway;
import com.livraria.ecommerce.domain.model.ecommerce.PaymentStatus;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CorporateBudgetJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.OrderJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCorporateBudgetItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCorporateBudgetRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataOrderItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataOrderPaymentRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataOrderRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * As coleções do agregado usam orphanRemoval: se o pai for salvo com a coleção vazia, o Hibernate apaga os filhos já
 * gravados. Por isso itens e pagamentos precisam ir na própria entidade salva.
 */
@DisplayName("Atualizar pedido ou orçamento não apaga itens e pagamentos")
class OrderAndBudgetPersistenceTest {

    @Test
    void orderIsSavedWithItsItemsAndPayments() {
        OrderItem item = mock(OrderItem.class, RETURNS_DEFAULTS);
        when(item.getId()).thenReturn(UUID.randomUUID());
        OrderPayment payment = mock(OrderPayment.class);
        when(payment.getPaymentMethod()).thenReturn(EcommercePaymentMethod.PIX);
        when(payment.getGateway()).thenReturn(PaymentGateway.values()[0]);
        when(payment.getStatus()).thenReturn(PaymentStatus.PENDENTE);
        Order order = mock(Order.class);
        when(order.getStatus()).thenReturn(OrderStatus.PAGO);
        when(order.getItems()).thenReturn(List.of(item));
        when(order.getPayments()).thenReturn(List.of(payment));
        SpringDataOrderRepository repository = mock(SpringDataOrderRepository.class);

        new OrderPersistenceAdapter(repository, mock(SpringDataOrderItemRepository.class),
                mock(SpringDataOrderPaymentRepository.class)).save(order);

        ArgumentCaptor<OrderJpaEntity> saved = ArgumentCaptor.forClass(OrderJpaEntity.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getItems()).singleElement()
                .satisfies(i -> assertThat(i.getOrder()).isSameAs(saved.getValue()));
        assertThat(saved.getValue().getPayments()).hasSize(1);
    }

    @Test
    void budgetIsSavedWithItsItems() {
        CorporateBudget budget = mock(CorporateBudget.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
        when(budget.getItems()).thenReturn(List.of(mock(CorporateBudgetItem.class)));
        SpringDataCorporateBudgetRepository repository = mock(SpringDataCorporateBudgetRepository.class);

        new CorporateBudgetPersistenceAdapter(repository, mock(SpringDataCorporateBudgetItemRepository.class)).save(budget);

        ArgumentCaptor<CorporateBudgetJpaEntity> saved = ArgumentCaptor.forClass(CorporateBudgetJpaEntity.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getItems()).hasSize(1);
    }
}
