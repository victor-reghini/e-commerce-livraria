package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import com.livraria.ecommerce.domain.model.catalog.Product;
import com.livraria.ecommerce.domain.model.catalog.Sku;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.AuthorJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.BundleItemJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CategoryJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.EbookMetadataJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductAuthorJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductImageJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.SkuJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataAuthorRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataBundleItemRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCategoryRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataEbookMetadataRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductAuthorRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductImageRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPublisherRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataSkuRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

@DisplayName("Listagem de produtos: consultas em bloco")
class ProductPersistenceAdapterTest {

    private static final int PRODUCTS = 60;

    private final UUID tenantId = UUID.randomUUID();
    private final SpringDataProductRepository products = mock(SpringDataProductRepository.class);
    private final SpringDataProductAuthorRepository productAuthors = mock(SpringDataProductAuthorRepository.class);
    private final SpringDataCategoryRepository categories = mock(SpringDataCategoryRepository.class);
    private final SpringDataPublisherRepository publishers = mock(SpringDataPublisherRepository.class);
    private final SpringDataAuthorRepository authors = mock(SpringDataAuthorRepository.class);
    private final SpringDataSkuRepository skus = mock(SpringDataSkuRepository.class);
    private final SpringDataBundleItemRepository bundleItems = mock(SpringDataBundleItemRepository.class);
    private final SpringDataEbookMetadataRepository ebooks = mock(SpringDataEbookMetadataRepository.class);
    private final SpringDataProductImageRepository images = mock(SpringDataProductImageRepository.class);

    private final List<ProductJpaEntity> productRows = new ArrayList<>();
    private final List<SkuJpaEntity> skuRows = new ArrayList<>();
    private ProductPersistenceAdapter adapter;

    @BeforeEach
    void setUp() {
        SkuPersistenceAdapter skuAdapter = new SkuPersistenceAdapter(skus, bundleItems, ebooks, images, JsonMapper.builder().build());
        ReflectionTestUtils.setField(skuAdapter, "productRepository", products);
        adapter = new ProductPersistenceAdapter(products, productAuthors, categories, publishers, authors, skuAdapter);

        UUID categoryId = UUID.randomUUID();
        for (int i = 0; i < PRODUCTS; i++) {
            ProductJpaEntity product = ProductJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId)
                    .categoryId(i % 2 == 0 ? categoryId : null).title("Livro " + i).slug("livro-" + i).active(true).build();
            productRows.add(product);
            skuRows.add(SkuJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId).productId(product.getId())
                    .skuCode("SKU" + i).price(BigDecimal.TEN).costPrice(BigDecimal.ONE).active(true).build());
        }
        when(products.search(any(), any(), any(), any(), any(), any())).thenReturn(new PageImpl<>(productRows));
        when(skus.findAllByProductIdInOrderByCreatedAtAscIdAsc(any())).thenReturn(skuRows);
        when(categories.findAllById(any())).thenReturn(List.of(CategoryJpaEntity.builder().id(categoryId).name("Ficção").build()));
    }

    private List<Product> search() {
        return adapter.search(tenantId, "", null, null, true, 0, PRODUCTS);
    }

    @Test
    @DisplayName("A quantidade de consultas não cresce com a de livros")
    void queryCountDoesNotGrowWithProducts() {
        assertThat(search()).hasSize(PRODUCTS);

        int queries = List.of(products, productAuthors, categories, publishers, authors, skus, bundleItems, ebooks, images)
                .stream().mapToInt(repo -> mockingDetails(repo).getInvocations().size()).sum();
        assertThat(queries).isLessThanOrEqualTo(10);
    }

    @Test
    @DisplayName("Cada livro recebe só os próprios dados")
    void eachProductGetsItsOwnData() {
        UUID authorId = UUID.randomUUID();
        when(productAuthors.findAllByProductIdInOrderByDisplayOrderAsc(any())).thenReturn(List.of(
                ProductAuthorJpaEntity.builder().productId(productRows.get(1).getId()).authorId(authorId).role("AUTHOR").build(),
                ProductAuthorJpaEntity.builder().productId(productRows.get(2).getId()).authorId(UUID.randomUUID()).role("AUTHOR").build()));
        when(authors.findAllById(any())).thenReturn(List.of(AuthorJpaEntity.builder().id(authorId).name("Machado").build()));
        when(ebooks.findAllBySkuIdIn(any())).thenReturn(List.of(
                EbookMetadataJpaEntity.builder().id(UUID.randomUUID()).skuId(skuRows.get(3).getId()).fileS3Key("e.pdf").build()));

        List<Product> result = search();

        assertThat(result).extracting(Product::getTitle).startsWith("Livro 0", "Livro 1", "Livro 2");
        assertThat(result.get(0).getCategoryName()).isEqualTo("Ficção");
        assertThat(result.get(1).getCategoryName()).isNull();
        assertThat(result.get(0).getAuthors()).isEmpty();
        assertThat(result.get(1).getAuthors()).singleElement().satisfies(a -> assertThat(a.getAuthorName()).isEqualTo("Machado"));
        assertThat(result.get(2).getAuthors()).singleElement()
                .satisfies(a -> assertThat(a.getAuthorName()).isEqualTo("Autor Desconhecido"));
        assertThat(result.get(3).getSkus()).singleElement().satisfies(s -> {
            assertThat(s.getSkuCode()).isEqualTo("SKU3");
            assertThat(s.getEbookMetadata()).isNotNull();
        });
        assertThat(result.get(4).getSkus().getFirst().getEbookMetadata()).isNull();
    }

    @Test
    @DisplayName("Imagem da variação vale antes da do livro, e o kit mostra a capa do componente")
    void imagesFallBackToProductAndBundlesShowComponentCover() {
        SkuJpaEntity own = skuRows.get(0);
        SkuJpaEntity inherited = skuRows.get(1);
        SkuJpaEntity bundle = skuRows.get(2);
        when(images.findAllByProductIdInOrderByDisplayOrderAscIdAsc(any())).thenReturn(List.of(
                image(own.getProductId(), null, "livro0", true), image(own.getProductId(), own.getId(), "sku0", false),
                image(inherited.getProductId(), null, "livro1", true)));
        when(bundleItems.findAllByBundleSkuIdInOrderByCreatedAtAscIdAsc(any())).thenReturn(List.of(
                BundleItemJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId).bundleSkuId(bundle.getId())
                        .itemSkuId(inherited.getId()).quantity(2).bundleType("DYNAMIC_VIRTUAL").build()));
        when(skus.findAllByIdIn(any())).thenReturn(List.of(inherited));
        when(products.findAllById(any())).thenReturn(List.of(productRows.get(1)));

        List<Sku> result = search().stream().flatMap(p -> p.getSkus().stream()).toList();

        assertThat(result.get(0).getImages()).extracting(i -> i.getImageUrl()).containsExactly("sku0");
        assertThat(result.get(1).getImages()).extracting(i -> i.getImageUrl()).containsExactly("livro1");
        assertThat(result.get(2).getBundleItems()).singleElement().satisfies(item -> {
            assertThat(item.getItemTitle()).isEqualTo("Livro 1");
            assertThat(item.getItemCoverUrl()).isEqualTo("livro1");
        });
        assertThat(result.get(3).getBundleItems()).isEmpty();
    }

    private ProductImageJpaEntity image(UUID productId, UUID skuId, String url, boolean primary) {
        return ProductImageJpaEntity.builder().id(UUID.randomUUID()).tenantId(tenantId).productId(productId).skuId(skuId)
                .imageUrl(url).primary(primary).build();
    }
}
