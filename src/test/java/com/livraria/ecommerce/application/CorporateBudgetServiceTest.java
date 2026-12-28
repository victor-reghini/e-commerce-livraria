package com.livraria.ecommerce.application;

import com.livraria.ecommerce.application.dto.ecommerce.CorporateBudgetDto;
import com.livraria.ecommerce.application.dto.ecommerce.EcommerceDto;
import com.livraria.ecommerce.application.service.CorporateBudgetService;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.ecommerce.BudgetStatus;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudget;
import com.livraria.ecommerce.domain.model.ecommerce.CorporateBudgetItem;
import com.livraria.ecommerce.domain.model.ecommerce.Order;
import com.livraria.ecommerce.domain.model.ecommerce.OpenInvoice;
import com.livraria.ecommerce.domain.model.ecommerce.OrderStatus;
import com.livraria.ecommerce.domain.model.ecommerce.ShippingAddress;
import com.livraria.ecommerce.domain.model.ecommerce.TaxDocument;
import com.livraria.ecommerce.domain.port.out.CorporateBudgetRepositoryPort;
import com.livraria.ecommerce.domain.port.out.OrderNumberPort;
import com.livraria.ecommerce.domain.port.out.OrderRepositoryPort;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CorporateBudgetServiceTest {

    @Mock private CorporateBudgetRepositoryPort budgetRepository;
    @Mock private OrderRepositoryPort orderRepository;
    @Mock private OrderNumberPort orderNumbers;
    @Mock private SpringDataSkuRepository skuRepository;
    @Mock private SpringDataProductRepository productRepository;
    @Mock private SpringDataStockItemRepository stockItemRepository;
    @Mock private SpringDataStockMovementRepository stockMovementRepository;
    @Mock private SpringDataCompanyRepository companyRepository;

    private CorporateBudgetService budgetService;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID budgetId = UUID.randomUUID();
    private final UUID skuId = UUID.randomUUID();
    private final UUID productId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();

    private static final OpenInvoice OPEN = new OpenInvoice(UUID.randomUUID(), "PED-FAT-1", BigDecimal.TEN, LocalDate.now().plusDays(5));
    private static final EcommerceDto.ShippingAddressDto ADDRESS =
            new EcommerceDto.ShippingAddressDto("Rua A", "1", null, "Centro", "Recife", "PE", "50000-000");

    private CompanyJpaEntity matriz() {
        return CompanyJpaEntity.builder().id(companyId).name("Matriz").headquarters(true).build();
    }

    private CorporateBudget approvedBudget() {
        CorporateBudgetItem item = new CorporateBudgetItem(UUID.randomUUID(), skuId, "SKU-CORP", "Livro", 2, new BigDecimal("50.00"), BigDecimal.ZERO, new BigDecimal("100.00"));
        CorporateBudget budget = CorporateBudget.create(tenantId, "ORC-1", null, "Empresa", null,
                "11.222.333/0001-81", null, "Financeiro", "fin@email.com", null, 30, BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(item), null);
        budget.deliverFrom(companyId, new ShippingAddress("Rua A", "1", null, "Centro", "Recife", "PE", "50000-000"));
        budget.approve(false);
        when(budgetRepository.findByIdForUpdate(budgetId)).thenReturn(Optional.of(budget));
        return budget;
    }

    @BeforeEach
    void setUp() {
        lenient().when(orderNumbers.next(any(), any())).thenAnswer(i -> i.getArgument(1) + "-20261228-00001");
        budgetService = new CorporateBudgetService(
                budgetRepository, orderRepository, orderNumbers, skuRepository, productRepository,
                stockItemRepository, stockMovementRepository, companyRepository
        );
    }

    @Test
    @DisplayName("Deve criar orçamento corporativo com itens")
    void shouldCreateCorporateBudget() {
        when(companyRepository.findAllByTenantId(tenantId)).thenReturn(List.of(matriz()));
        SkuJpaEntity sku = SkuJpaEntity.builder().id(skuId).productId(productId).skuCode("SKU-CORP").price(new BigDecimal("70.00")).build();
        ProductJpaEntity prod = ProductJpaEntity.builder().id(productId).title("Livro Técnico").build();
        when(skuRepository.findById(skuId)).thenReturn(Optional.of(sku));
        when(productRepository.findById(productId)).thenReturn(Optional.of(prod));
        when(budgetRepository.save(any(CorporateBudget.class))).thenAnswer(i -> i.getArgument(0));

        CorporateBudgetDto.BudgetItemRequest item = new CorporateBudgetDto.BudgetItemRequest(skuId, 5, null, null);
        CorporateBudgetDto.CreateBudgetRequest request = new CorporateBudgetDto.CreateBudgetRequest(
                UUID.randomUUID(), "Tech Corp", "Tech", "11.222.333/0001-81", null,
                "Gerente", "gerente@tech.com", null, 30, BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(item), "Orçamento corporativo", null, ADDRESS, null);

        CorporateBudget budget = budgetService.createBudget(tenantId, request);

        assertThat(budget.getBudgetNumber()).isEqualTo("ORC-20261228-00001");
        assertThat(budget.getCorporateName()).isEqualTo("Tech Corp");
        assertThat(budget.getCnpj()).isEqualTo("11222333000181");
        assertThat(budget.getTotalAmount()).isEqualByComparingTo(new BigDecimal("350.00"));
        assertThat(budget.getStatus()).isEqualTo(BudgetStatus.RASCUNHO);
        verify(budgetRepository).save(any(CorporateBudget.class));
    }

    @Test
    @DisplayName("Trava de Inadimplência: Deve lançar BusinessException e bloquear aprovação de orçamento se houver boleto a prazo em aberto")
    void shouldBlockApprovalDueToDefaultLock() {
        CorporateBudgetItem item = new CorporateBudgetItem(UUID.randomUUID(), skuId, "SKU-CORP", "Livro", 5, new BigDecimal("50.00"), BigDecimal.ZERO, new BigDecimal("250.00"));
        CorporateBudget budget = CorporateBudget.create(tenantId, "ORC-1", null, "Universidade ABC", null,
                "99.888.777/0001-66", null, "Reitor", "reitor@abc.edu.br", null, 30, BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(item), null);
        budget.submitForApproval();

        when(budgetRepository.findByIdForUpdate(budgetId)).thenReturn(Optional.of(budget));
        // Trava de inadimplência ativada pelo repositório
        when(orderRepository.findOpenTermInvoices(tenantId, "99888777000166")).thenReturn(List.of(OPEN));

        assertThatThrownBy(() -> budgetService.approveBudget(tenantId, budgetId))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Trava de Inadimplência ativada");

        assertThat(budget.getStatus()).isEqualTo(BudgetStatus.AGUARDANDO_APROVACAO);
    }

    @Test
    @DisplayName("Deve aprovar orçamento com sucesso quando cliente estiver totalmente adimplente")
    void shouldApproveBudgetSuccessfully() {
        CorporateBudgetItem item = new CorporateBudgetItem(UUID.randomUUID(), skuId, "SKU-CORP", "Livro", 5, new BigDecimal("50.00"), BigDecimal.ZERO, new BigDecimal("250.00"));
        CorporateBudget budget = CorporateBudget.create(tenantId, "ORC-1", null, "Cliente Bom Pagador", null,
                "11.222.333/0001-44", null, "Financeiro", "fin@bom.com.br", null, 30, BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(item), null);
        budget.submitForApproval();

        when(budgetRepository.findByIdForUpdate(budgetId)).thenReturn(Optional.of(budget));
        when(orderRepository.findOpenTermInvoices(tenantId, "11222333000144")).thenReturn(List.of());
        when(budgetRepository.save(any(CorporateBudget.class))).thenAnswer(i -> i.getArgument(0));

        CorporateBudget approved = budgetService.approveBudget(tenantId, budgetId);

        assertThat(approved.getStatus()).isEqualTo(BudgetStatus.APROVADO);
        assertThat(approved.getDueDate()).isEqualTo(LocalDate.now().plusDays(30));
        verify(budgetRepository).save(approved);
    }

    @Test
    @DisplayName("Deve faturar orçamento aprovado: cria pedido a prazo com boleto de 30 dias e debita estoque")
    void shouldInvoiceApprovedBudget() {
        CorporateBudgetItem item = new CorporateBudgetItem(UUID.randomUUID(), skuId, "SKU-CORP", "Livro", 2, new BigDecimal("50.00"), BigDecimal.ZERO, new BigDecimal("100.00"));
        CorporateBudget budget = CorporateBudget.create(tenantId, "ORC-1", null, "Empresa", null,
                "11.222.333/0001-44", null, "Financeiro", "fin@email.com", null, 30, BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(item), null);
        budget.submitForApproval();
        budget.approve(false);

        when(budgetRepository.findByIdForUpdate(budgetId)).thenReturn(Optional.of(budget));

        budget.deliverFrom(companyId, new ShippingAddress("Rua A", "1", null, "Centro", "Recife", "PE", "50000-000"));

        StockItemJpaEntity stock = StockItemJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId)
                .companyId(companyId).skuId(skuId).quantity(10).reservedQuantity(0).build();
        when(stockItemRepository.findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, skuId)).thenReturn(Optional.of(stock));

        when(orderRepository.save(any(Order.class))).thenAnswer(i -> i.getArgument(0));
        when(budgetRepository.save(any(CorporateBudget.class))).thenAnswer(i -> i.getArgument(0));

        Order order = budgetService.invoiceBudget(tenantId, budgetId);
        assertThat(order.getOrderNumber()).isEqualTo("PED-FAT-20261228-00001");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.FATURADO_A_PRAZO);
        assertThat(stock.getQuantity()).isEqualTo(8); // Baixa no estoque
        assertThat(budget.getStatus()).isEqualTo(BudgetStatus.FATURADO);
        assertThat(budget.getInvoicedOrderId()).isEqualTo(order.getId());
        verify(stockItemRepository).save(stock);
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    @DisplayName("Trava: boleto aberto depois da aprovação impede o faturamento, e o estoque não é tocado")
    void invoiceIsBlockedByOpenInvoice() {
        approvedBudget();
        when(orderRepository.findOpenTermInvoices(tenantId, "11222333000181")).thenReturn(List.of(OPEN));

        assertThatThrownBy(() -> budgetService.invoiceBudget(tenantId, budgetId))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Trava de Inadimplência ativada");
        verifyNoInteractions(stockItemRepository);
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    @DisplayName("Liberação excepcional: guarda quem e por quê, e só então o orçamento segue")
    void releasedBudgetPassesTheLock() {
        CorporateBudget budget = approvedBudget();
        UUID manager = UUID.randomUUID();
        when(orderRepository.findOpenTermInvoices(tenantId, "11222333000181")).thenReturn(List.of(OPEN));
        when(budgetRepository.save(any(CorporateBudget.class))).thenAnswer(i -> i.getArgument(0));
        when(stockItemRepository.findByTenantIdAndCompanyIdAndSkuId(tenantId, companyId, skuId)).thenReturn(Optional.of(
                StockItemJpaEntity.builder().quantity(10).build()));

        assertThatThrownBy(() -> budgetService.releaseLock(tenantId, budgetId, manager, " "))
                .hasMessageContaining("motivo");
        budgetService.releaseLock(tenantId, budgetId, manager, "Acordo com a escola");

        assertThat(budget.getLockRelease().releasedBy()).isEqualTo(manager);
        assertThat(budgetService.invoiceBudget(tenantId, budgetId).getStatus()).isEqualTo(OrderStatus.FATURADO_A_PRAZO);
    }

    @Test
    @DisplayName("Vencimento do boleto não pode ser passado")
    void invoiceRejectsPastDueDate() {
        approvedBudget();
        assertThatThrownBy(() -> budgetService.invoiceBudget(tenantId, budgetId, null, LocalDate.now().minusDays(1)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("vencimento");
    }

    @Test
    @DisplayName("Orçamento com CNPJ de dígito errado é recusado (a trava compara o documento)")
    void createRejectsInvalidDocument() {
        CorporateBudgetDto.CreateBudgetRequest request = new CorporateBudgetDto.CreateBudgetRequest(
                null, "Tech Corp", null, "11.222.333/0001-82", null, "Gerente", "gerente@tech.com", null, 30,
                null, null, List.of(new CorporateBudgetDto.BudgetItemRequest(skuId, 1, null, null)), null, null, ADDRESS, null);
        assertThatThrownBy(() -> budgetService.createBudget(tenantId, request)).hasMessageContaining("inválido");
    }

    @Test
    @DisplayName("CPF e CNPJ: dígitos verificadores")
    void taxDocumentCheckDigits() {
        assertThat(TaxDocument.isValid("529.982.247-25")).isTrue();
        assertThat(TaxDocument.isValid("11.444.777/0001-61")).isTrue();
        assertThat(TaxDocument.isValid("529.982.247-26")).isFalse();
        assertThat(TaxDocument.isValid("111.111.111-11")).isFalse();
        assertThat(TaxDocument.isValid(null)).isFalse();
    }

    private CorporateBudget draftSentToBuyer(String[] token) {
        CorporateBudget budget = CorporateBudget.create(tenantId, "ORC-1", null, "Empresa", null,
                "11.222.333/0001-81", null, "Financeiro", "fin@email.com", null, 30, BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(new CorporateBudgetItem(UUID.randomUUID(), skuId, "SKU-CORP", "Livro", 2, new BigDecimal("50.00"), BigDecimal.ZERO, new BigDecimal("100.00"))), null);
        when(budgetRepository.findByIdForUpdate(budgetId)).thenReturn(Optional.of(budget));
        when(budgetRepository.save(any(CorporateBudget.class))).thenAnswer(i -> i.getArgument(0));
        token[0] = budgetService.issueApprovalToken(tenantId, budgetId);
        when(budgetRepository.findByApprovalTokenHashForUpdate(tenantId, budget.getApprovalLink().tokenHash()))
                .thenReturn(Optional.of(budget));
        return budget;
    }

    @Test
    @DisplayName("Link do comprador: guarda só o hash, vale uma vez e registra quem aprovou")
    void buyerApprovesOnce() {
        String[] token = new String[1];
        CorporateBudget budget = draftSentToBuyer(token);
        assertThat(token[0]).hasSize(43);
        assertThat(budget.getApprovalLink().tokenHash()).hasSize(64).doesNotContain(token[0]);

        budgetService.approveByBuyer(tenantId, token[0], "Ana");

        assertThat(budget.getStatus()).isEqualTo(BudgetStatus.APROVADO);
        assertThat(budget.getBuyerDecision().name()).isEqualTo("Ana");
        assertThat(budget.getApprovalLink()).isNull();
        assertThatThrownBy(() -> budgetService.approveByBuyer(tenantId, token[0], "Ana"))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    @DisplayName("Comprador com boleto em aberto não aprova, mas o link continua valendo para depois da quitação")
    void buyerIsLockedWithoutSpendingTheLink() {
        String[] token = new String[1];
        CorporateBudget budget = draftSentToBuyer(token);
        when(orderRepository.findOpenTermInvoices(tenantId, "11222333000181")).thenReturn(List.of(OPEN), List.of());

        assertThatThrownBy(() -> budgetService.approveByBuyer(tenantId, token[0], "Ana"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("não quitado");
        assertThat(budget.acceptsBuyerDecision()).isTrue();

        budgetService.approveByBuyer(tenantId, token[0], "Ana");
        assertThat(budget.getStatus()).isEqualTo(BudgetStatus.APROVADO);
    }

    @Test
    @DisplayName("Link vencido não mostra nem aprova")
    void expiredLinkIsRefused() {
        String[] token = new String[1];
        CorporateBudget budget = draftSentToBuyer(token);
        budget.sendToBuyer(new CorporateBudget.ApprovalLink(budget.getApprovalLink().tokenHash(), java.time.Instant.now().minusSeconds(1)));

        assertThatThrownBy(() -> budgetService.findByApprovalToken(tenantId, token[0])).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> budgetService.approveByBuyer(tenantId, token[0], "Ana")).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    @DisplayName("Orçamento respondido não gera novo link")
    void answeredBudgetHasNoNewLink() {
        approvedBudget();
        assertThatThrownBy(() -> budgetService.issueApprovalToken(tenantId, budgetId)).hasMessageContaining("já foi respondido");
    }
}
