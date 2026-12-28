package com.livraria.ecommerce.infrastructure.adapters.out.persistence.adapter;

import com.livraria.ecommerce.domain.model.catalog.AuthorRole;
import com.livraria.ecommerce.domain.model.catalog.Product;
import com.livraria.ecommerce.domain.model.catalog.ProductAuthor;
import com.livraria.ecommerce.domain.model.catalog.ProductType;
import com.livraria.ecommerce.domain.model.catalog.Sku;
import com.livraria.ecommerce.domain.port.out.ProductRepositoryPort;
import com.livraria.ecommerce.domain.port.out.SkuRepositoryPort;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.AuthorJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.CategoryJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductAuthorJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.PublisherJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataAuthorRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataCategoryRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductAuthorRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataPublisherRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class ProductPersistenceAdapter implements ProductRepositoryPort {

    private final SpringDataProductRepository productRepository;
    private final SpringDataProductAuthorRepository productAuthorRepository;
    private final SpringDataCategoryRepository categoryRepository;
    private final SpringDataPublisherRepository publisherRepository;
    private final SpringDataAuthorRepository authorRepository;
    private final SkuRepositoryPort skuRepository;

    public ProductPersistenceAdapter(SpringDataProductRepository productRepository,
                                     SpringDataProductAuthorRepository productAuthorRepository,
                                     SpringDataCategoryRepository categoryRepository,
                                     SpringDataPublisherRepository publisherRepository,
                                     SpringDataAuthorRepository authorRepository,
                                     SkuRepositoryPort skuRepository) {
        this.productRepository = productRepository;
        this.productAuthorRepository = productAuthorRepository;
        this.categoryRepository = categoryRepository;
        this.publisherRepository = publisherRepository;
        this.authorRepository = authorRepository;
        this.skuRepository = skuRepository;
    }

    @Override
    @Transactional
    public Product save(Product product) {
        ProductJpaEntity entity = ProductJpaEntity.builder()
                .id(product.getId())
                .tenantId(product.getTenantId())
                .categoryId(product.getCategoryId())
                .publisherId(product.getPublisherId())
                .title(product.getTitle())
                .subtitle(product.getSubtitle())
                .slug(product.getSlug())
                .synopsis(product.getSynopsis())
                .productType(product.getProductType() != null ? product.getProductType().name() : ProductType.BOOK.name())
                .active(product.isActive())
                .createdAt(product.getCreatedAt())
                .updatedAt(product.getUpdatedAt())
                .build();

        ProductJpaEntity saved = productRepository.save(entity);

        // Authors
        productAuthorRepository.deleteAllByProductId(saved.getId());
        if (product.getAuthors() != null && !product.getAuthors().isEmpty()) {
            List<ProductAuthorJpaEntity> authorEntities = product.getAuthors().stream()
                    .map(pa -> ProductAuthorJpaEntity.builder()
                            .productId(saved.getId())
                            .authorId(pa.getAuthorId())
                            .role(pa.getRole().name())
                            .tenantId(saved.getTenantId())
                            .displayOrder(pa.getDisplayOrder())
                            .build())
                    .toList();
            productAuthorRepository.saveAll(authorEntities);
        }

        // Skus
        if (product.getSkus() != null) {
            for (Sku sku : product.getSkus()) {
                skuRepository.save(sku);
            }
        }

        return toDomain(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Product> findById(UUID id) {
        return productRepository.findById(id).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Product> findBySlug(UUID tenantId, String slug) {
        return productRepository.findByTenantIdAndSlug(tenantId, slug).map(this::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Product> search(UUID tenantId, String query, UUID categoryId, UUID publisherId, Boolean active, int page, int size) {
        String safeQuery = (query == null) ? "" : query.trim();
        PageRequest pageRequest = PageRequest.of(page, size);
        Page<ProductJpaEntity> result = productRepository.search(tenantId, safeQuery, categoryId, publisherId, active, pageRequest);
        return toDomain(result.getContent());
    }

    @Override
    @Transactional(readOnly = true)
    public long countSearch(UUID tenantId, String query, UUID categoryId, UUID publisherId, Boolean active) {
        String safeQuery = (query == null) ? "" : query.trim();
        PageRequest pageRequest = PageRequest.of(0, 1);
        Page<ProductJpaEntity> result = productRepository.search(tenantId, safeQuery, categoryId, publisherId, active, pageRequest);
        return result.getTotalElements();
    }

    @Override
    @Transactional
    public void setActive(UUID id, boolean active) {
        productRepository.setActive(id, active);
    }

    @Override
    @Transactional
    public void deleteById(UUID id) {
        List<Sku> skus = skuRepository.findAllByProductId(id);
        for (Sku sku : skus) {
            skuRepository.deleteById(sku.getId());
        }
        productAuthorRepository.deleteAllByProductId(id);
        productRepository.deleteById(id);
    }

    private Product toDomain(ProductJpaEntity entity) {
        return toDomain(List.of(entity)).getFirst();
    }

    /** Nomes, autores e SKUs vêm em uma consulta por tabela, e não por produto: uma por produto deixava a vitrine lenta. */
    private List<Product> toDomain(List<ProductJpaEntity> entities) {
        if (entities.isEmpty()) {
            return List.of();
        }
        List<UUID> productIds = entities.stream().map(ProductJpaEntity::getId).toList();
        Map<UUID, String> categoryNames = categoryRepository.findAllById(distinct(entities, ProductJpaEntity::getCategoryId))
                .stream().collect(Collectors.toMap(CategoryJpaEntity::getId, CategoryJpaEntity::getName));
        Map<UUID, String> publisherNames = publisherRepository.findAllById(distinct(entities, ProductJpaEntity::getPublisherId))
                .stream().collect(Collectors.toMap(PublisherJpaEntity::getId, PublisherJpaEntity::getName));

        List<ProductAuthorJpaEntity> links = productAuthorRepository.findAllByProductIdInOrderByDisplayOrderAsc(productIds);
        Map<UUID, String> authorNames = authorRepository.findAllById(distinct(links, ProductAuthorJpaEntity::getAuthorId))
                .stream().collect(Collectors.toMap(AuthorJpaEntity::getId, AuthorJpaEntity::getName));
        Map<UUID, List<ProductAuthor>> authors = links.stream().collect(Collectors.groupingBy(
                ProductAuthorJpaEntity::getProductId,
                Collectors.mapping(link -> new ProductAuthor(
                        link.getProductId(),
                        link.getAuthorId(),
                        authorNames.getOrDefault(link.getAuthorId(), "Autor Desconhecido"),
                        AuthorRole.valueOf(link.getRole()),
                        link.getDisplayOrder()
                ), Collectors.toList())));

        Map<UUID, List<Sku>> skus = skuRepository.findAllByProductIds(productIds).stream()
                .collect(Collectors.groupingBy(Sku::getProductId));

        return entities.stream()
                .map(entity -> toDomain(entity,
                        entity.getCategoryId() != null ? categoryNames.get(entity.getCategoryId()) : null,
                        entity.getPublisherId() != null ? publisherNames.get(entity.getPublisherId()) : null,
                        authors.getOrDefault(entity.getId(), new ArrayList<>()),
                        skus.getOrDefault(entity.getId(), List.of())))
                .toList();
    }

    private static <T> Set<UUID> distinct(List<T> items, Function<T, UUID> id) {
        return items.stream().map(id).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    private static Product toDomain(ProductJpaEntity entity, String categoryName, String publisherName,
                                    List<ProductAuthor> authors, List<Sku> skus) {
        ProductType pType = ProductType.BOOK;
        if (entity.getProductType() != null) {
            try {
                pType = ProductType.valueOf(entity.getProductType());
            } catch (IllegalArgumentException ignored) {}
        }

        return new Product(
                entity.getId(),
                entity.getTenantId(),
                entity.getCategoryId(),
                categoryName,
                entity.getPublisherId(),
                publisherName,
                entity.getTitle(),
                entity.getSubtitle(),
                entity.getSlug(),
                entity.getSynopsis(),
                pType,
                entity.isActive(),
                authors,
                skus,
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}

