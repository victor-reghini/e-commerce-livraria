package com.livraria.ecommerce.application.service;

import com.livraria.ecommerce.domain.model.catalog.SkuDistribution;
import com.livraria.ecommerce.application.dto.catalog.CatalogDto;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.model.catalog.Author;
import com.livraria.ecommerce.domain.model.catalog.AuthorRole;
import com.livraria.ecommerce.domain.model.catalog.BindingType;
import com.livraria.ecommerce.domain.model.catalog.BundleItem;
import com.livraria.ecommerce.domain.model.catalog.Category;
import com.livraria.ecommerce.domain.model.catalog.Dimensions;
import com.livraria.ecommerce.domain.model.catalog.EbookMetadata;
import com.livraria.ecommerce.domain.model.catalog.FiscalDecompositionItem;
import com.livraria.ecommerce.domain.model.catalog.IsbnValidator;
import com.livraria.ecommerce.domain.model.catalog.Product;
import com.livraria.ecommerce.domain.model.catalog.ProductAuthor;
import com.livraria.ecommerce.domain.model.catalog.ProductImage;
import com.livraria.ecommerce.domain.model.catalog.Promotion;
import com.livraria.ecommerce.domain.model.catalog.Publisher;
import com.livraria.ecommerce.domain.model.catalog.ProductType;
import com.livraria.ecommerce.domain.model.catalog.Sku;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.EbookMetadataJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.entity.ProductImageJpaEntity;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataEbookMetadataRepository;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.repository.SpringDataProductImageRepository;
import com.livraria.ecommerce.domain.port.in.AuditUseCase;
import com.livraria.ecommerce.domain.port.in.CatalogUseCase;
import com.livraria.ecommerce.domain.port.out.AuthorRepositoryPort;
import com.livraria.ecommerce.domain.port.out.CategoryRepositoryPort;
import com.livraria.ecommerce.domain.port.out.ProductRepositoryPort;
import com.livraria.ecommerce.domain.port.out.PublisherRepositoryPort;
import com.livraria.ecommerce.domain.port.out.SkuRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StockRepositoryPort;
import com.livraria.ecommerce.domain.port.out.StoragePort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class CatalogService implements CatalogUseCase {

    private final ProductRepositoryPort productRepository;
    private final SkuRepositoryPort skuRepository;
    private final CategoryRepositoryPort categoryRepository;
    private final AuthorRepositoryPort authorRepository;
    private final PublisherRepositoryPort publisherRepository;
    private final StockRepositoryPort stockRepository;
    private final StoragePort storagePort;
    private final AuditUseCase auditUseCase;

    @Value("${aws.s3.bucket-media:ecommerce-media}")
    private String mediaBucket;

    @Value("${aws.s3.bucket-ebooks:ecommerce-ebooks}")
    private String ebooksBucket;

    @Value("${app.storage.public-endpoint-url:}")
    private String publicEndpointUrl;

    @Value("${app.storage.endpoint-url:http://localhost:9000}")
    private String storageEndpointUrl;

    @Autowired(required = false)
    private SpringDataProductImageRepository productImageRepository;

    @Autowired(required = false)
    private SpringDataEbookMetadataRepository ebookMetadataRepository;

    @Autowired
    public CatalogService(ProductRepositoryPort productRepository,
                          SkuRepositoryPort skuRepository,
                          CategoryRepositoryPort categoryRepository,
                          AuthorRepositoryPort authorRepository,
                          PublisherRepositoryPort publisherRepository,
                          StockRepositoryPort stockRepository,
                          StoragePort storagePort,
                          @Autowired(required = false) AuditUseCase auditUseCase) {
        this.productRepository = productRepository;
        this.skuRepository = skuRepository;
        this.categoryRepository = categoryRepository;
        this.authorRepository = authorRepository;
        this.publisherRepository = publisherRepository;
        this.stockRepository = stockRepository;
        this.storagePort = storagePort;
        this.auditUseCase = auditUseCase;
    }

    public CatalogService(ProductRepositoryPort productRepository,
                          SkuRepositoryPort skuRepository,
                          CategoryRepositoryPort categoryRepository,
                          AuthorRepositoryPort authorRepository,
                          PublisherRepositoryPort publisherRepository,
                          StockRepositoryPort stockRepository,
                          StoragePort storagePort) {
        this(productRepository, skuRepository, categoryRepository, authorRepository, publisherRepository, stockRepository, storagePort, null);
    }

    @Override
    @Transactional
    public Product createProduct(CatalogDto.CreateProductRequest request) {
        String slug = (request.slug() != null && !request.slug().isBlank())
                ? request.slug().trim()
                : Product.generateSlug(request.title());

        if (productRepository.findBySlug(request.tenantId(), slug).isPresent()) {
            slug = slug + "-" + UUID.randomUUID().toString().substring(0, 8);
        }

        Product product = Product.create(
                request.tenantId(),
                request.categoryId(),
                request.publisherId(),
                request.title(),
                request.subtitle(),
                slug,
                request.synopsis(),
                request.productType()
        );

        if (request.authors() != null) {
            for (CatalogDto.AuthorAssignmentRequest authorReq : request.authors()) {
                authorRepository.findById(authorReq.authorId()).ifPresent(author ->
                        product.addAuthor(author.getId(), author.getName(),
                                authorReq.role() != null ? authorReq.role() : AuthorRole.AUTHOR,
                                authorReq.displayOrder())
                );
            }
        }

        Product savedProduct = productRepository.save(product);

        if (auditUseCase != null) {
            auditUseCase.recordEvent("PRODUCT_CREATED", "PRODUCT", savedProduct.getId().toString(), Map.of(
                    "title", savedProduct.getTitle(),
                    "slug", savedProduct.getSlug(),
                    "productType", savedProduct.getProductType().name()
            ));
        }

        if (request.initialSkus() != null && !request.initialSkus().isEmpty()) {
            for (CatalogDto.CreateSkuRequest skuReq : request.initialSkus()) {
                addSku(savedProduct.getId(), skuReq);
            }
            return productRepository.findById(savedProduct.getId()).orElse(savedProduct);
        }

        return savedProduct;
    }

    @Override
    @Transactional
    public Product updateProduct(UUID productId, CatalogDto.UpdateProductRequest request) {
        Product product = getProductById(productId);

        product.update(
                request.title(),
                request.subtitle(),
                request.slug(),
                request.synopsis(),
                request.categoryId(),
                request.publisherId(),
                request.productType(),
                request.active()
        );

        if (request.authors() != null) {
            List<ProductAuthor> authors = new ArrayList<>();
            for (CatalogDto.AuthorAssignmentRequest aReq : request.authors()) {
                authorRepository.findById(aReq.authorId()).ifPresent(author ->
                        authors.add(new ProductAuthor(product.getId(), author.getId(), author.getName(),
                                aReq.role() != null ? aReq.role() : AuthorRole.AUTHOR, aReq.displayOrder()))
                );
            }
            product.setAuthors(authors);
        }

        Product saved = productRepository.save(product);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("PRODUCT_UPDATED", "PRODUCT", saved.getId().toString(), Map.of(
                    "title", saved.getTitle(),
                    "active", saved.isActive()
            ));
        }
        return saved;
    }

    @Override
    @Transactional
    public void setProductActive(UUID productId, boolean active) {
        Product product = getProductById(productId);
        productRepository.setActive(productId, active);
        // A tela de kits trata kit e variação como uma coisa só; separados, o kit reativado não voltaria a ser vendido
        if (product.getProductType() == ProductType.BUNDLE || product.getSkus().stream().anyMatch(Sku::isBundle)) {
            product.getSkus().forEach(sku -> skuRepository.setActive(sku.getId(), active));
        }
        if (auditUseCase != null) {
            auditUseCase.recordEvent("PRODUCT_UPDATED", "PRODUCT", productId.toString(), Map.of(
                    "title", product.getTitle(),
                    "active", active
            ));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Product getProductById(UUID productId) {
        return productRepository.findById(productId)
                .orElseThrow(() -> new EntityNotFoundException("Produto", productId));
    }

    @Override
    @Transactional(readOnly = true)
    public Product getProductBySlug(UUID tenantId, String slug) {
        return productRepository.findBySlug(tenantId, slug)
                .orElseThrow(() -> new BusinessException("Produto não encontrado para o slug: " + slug));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Product> searchProducts(UUID tenantId, String query, UUID categoryId, UUID publisherId, Boolean active, int page, int size) {
        return productRepository.search(tenantId, query, categoryId, publisherId, active, page, size);
    }

    @Override
    @Transactional(readOnly = true)
    public long countProducts(UUID tenantId, String query, UUID categoryId, UUID publisherId, Boolean active) {
        return productRepository.countSearch(tenantId, query, categoryId, publisherId, active);
    }

    @Override
    @Transactional
    public void deleteProduct(UUID productId) {
        getProductById(productId);
        productRepository.deleteById(productId);
    }

    @Override
    @Transactional
    public Sku addSku(UUID productId, CatalogDto.CreateSkuRequest request) {
        Product product = getProductById(productId);

        if (skuRepository.findBySkuCode(product.getTenantId(), request.skuCode()).isPresent()) {
            throw new BusinessException("Já existe uma variação com o SKU: " + request.skuCode());
        }

        if (request.isbn() != null && !request.isbn().isBlank()) {
            String cleanedIsbn = IsbnValidator.clean(request.isbn());
            if (!IsbnValidator.isValid(cleanedIsbn)) {
                throw new BusinessException("O ISBN informado (" + request.isbn() + ") é inválido.");
            }
        }

        BindingType resolvedBinding = request.bindingType() != null ? request.bindingType() : BindingType.BROCHURA;
        boolean isDigital = resolvedBinding == BindingType.DIGITAL_EBOOK;

        Dimensions dimensions = isDigital
                ? Dimensions.zero()
                : new Dimensions(
                        request.height() != null ? request.height() : 0.0,
                        request.width() != null ? request.width() : 0.0,
                        request.depth() != null ? request.depth() : 0.0
                );
        int resolvedWeightGrams = isDigital ? 0 : Math.max(0, request.weightGrams());

        List<BundleItem> bundleItems = new ArrayList<>();
        if (request.bundleItems() != null && !request.bundleItems().isEmpty()) {
            for (CatalogDto.BundleItemRequest bReq : request.bundleItems()) {
                Sku itemSku = skuRepository.findById(bReq.itemSkuId())
                        .orElseThrow(() -> new BusinessException("Item constituinte do kit não encontrado: " + bReq.itemSkuId()));

                String itemTitle = productRepository.findById(itemSku.getProductId())
                        .map(Product::getTitle)
                        .orElse("Componente " + itemSku.getSkuCode());

                bundleItems.add(new BundleItem(
                        UUID.randomUUID(),
                        product.getTenantId(),
                        null,
                        itemSku.getId(),
                        itemSku.getSkuCode(),
                        itemTitle,
                        itemSku.getPrice(),
                        itemSku.getNcm(),
                        itemSku.getCfop(),
                        bReq.quantity(),
                        bReq.bundleType(),
                        bReq.discountPercentage(),
                        bReq.fiscalAllocationPercentage(),
                        bReq.fiscalAllocatedAmount()
                ));
            }
        }

        Sku sku = new Sku(
                UUID.randomUUID(),
                product.getTenantId(),
                product.getId(),
                request.skuCode().trim(),
                request.barcode(),
                request.isbn(),
                resolvedBinding,
                request.editionYear(),
                request.volume(),
                request.pages(),
                request.catalogingSheetText(),
                resolvedWeightGrams,
                dimensions,
                request.price(),
                request.promotionalPrice(),
                request.costPrice() != null ? request.costPrice() : BigDecimal.ZERO,
                request.ncm() != null ? request.ncm() : "4901.99.00",
                request.cfop() != null ? request.cfop() : "5102",
                true,
                bundleItems,
                null,
                Collections.emptyList(),
                Instant.now(),
                Instant.now()
        );

        Sku saved = skuRepository.save(sku);
        product.addSku(saved);

        if (auditUseCase != null) {
            auditUseCase.recordEvent("SKU_CREATED", "SKU", saved.getId().toString(), Map.of(
                    "skuCode", saved.getSkuCode(),
                    "price", saved.getPrice(),
                    "isbn", saved.getIsbn() != null ? saved.getIsbn() : ""
            ));
        }

        return saved;
    }

    @Override
    @Transactional
    public Sku updateSku(UUID skuId, CatalogDto.UpdateSkuRequest request) {
        Sku sku = getSkuById(skuId);

        BigDecimal oldPrice = sku.getPrice();
        Promotion oldPromotion = sku.getPromotion();
        BigDecimal oldCost = sku.getCostPrice();

        BindingType effectiveBinding = request.bindingType() != null ? request.bindingType() : sku.getBindingType();
        boolean isDigital = effectiveBinding == BindingType.DIGITAL_EBOOK;

        Dimensions dimensions = isDigital
                ? Dimensions.zero()
                : new Dimensions(
                        request.height() != null ? request.height() : sku.getDimensions().height(),
                        request.width() != null ? request.width() : sku.getDimensions().width(),
                        request.depth() != null ? request.depth() : sku.getDimensions().depth()
                );
        int resolvedWeightGrams = isDigital ? 0 : Math.max(0, request.weightGrams());

        if (request.bundleItems() != null) {
            List<BundleItem> bundleItems = new ArrayList<>();
            for (CatalogDto.BundleItemRequest bReq : request.bundleItems()) {
                Sku itemSku = skuRepository.findById(bReq.itemSkuId())
                        .orElseThrow(() -> new BusinessException("Item constituinte do kit não encontrado: " + bReq.itemSkuId()));

                String itemTitle = productRepository.findById(itemSku.getProductId())
                        .map(Product::getTitle)
                        .orElse("Componente " + itemSku.getSkuCode());

                bundleItems.add(new BundleItem(
                        UUID.randomUUID(),
                        sku.getTenantId(),
                        sku.getId(),
                        itemSku.getId(),
                        itemSku.getSkuCode(),
                        itemTitle,
                        itemSku.getPrice(),
                        itemSku.getNcm(),
                        itemSku.getCfop(),
                        bReq.quantity(),
                        bReq.bundleType(),
                        bReq.discountPercentage(),
                        bReq.fiscalAllocationPercentage(),
                        bReq.fiscalAllocatedAmount()
                ));
            }
            sku.setBundleItems(bundleItems);
        }

        sku.updateDetails(
                request.barcode(),
                request.isbn(),
                request.bindingType(),
                request.editionYear(),
                request.volume(),
                request.pages(),
                request.catalogingSheetText(),
                resolvedWeightGrams,
                dimensions,
                request.price(),
                request.promotionalPrice(),
                request.costPrice(),
                request.ncm(),
                request.cfop(),
                request.active()
        );

        Sku saved = skuRepository.save(sku);

        if (auditUseCase != null) {
            boolean priceChanged = (request.price() != null && !request.price().equals(oldPrice));
            boolean promoChanged = !saved.getPromotion().sameAs(oldPromotion);
            boolean costChanged = (request.costPrice() != null && !request.costPrice().equals(oldCost));

            if (priceChanged || promoChanged || costChanged) {
                Map<String, Object> diff = new HashMap<>();
                diff.put("skuCode", saved.getSkuCode());
                diff.put("isbn", saved.getIsbn());
                if (priceChanged) {
                    diff.put("oldPrice", oldPrice);
                    diff.put("newPrice", saved.getPrice());
                }
                if (promoChanged) {
                    diff.put("oldPromotionalPrice", oldPromotion.price());
                    diff.put("newPromotionalPrice", saved.getPromotion().price());
                }
                if (costChanged) {
                    diff.put("oldCostPrice", oldCost);
                    diff.put("newCostPrice", saved.getCostPrice());
                }
                auditUseCase.recordEvent("PRICE_UPDATE", "SKU", saved.getId().toString(), diff);
            } else {
                auditUseCase.recordEvent("SKU_UPDATE", "SKU", saved.getId().toString(), Map.of(
                        "skuCode", saved.getSkuCode(),
                        "active", saved.isActive()
                ));
            }
        }

        return saved;
    }

    @Override
    @Transactional
    public void setSkuActive(UUID skuId, boolean active) {
        Sku sku = getSkuById(skuId);
        skuRepository.setActive(skuId, active);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("SKU_UPDATE", "SKU", skuId.toString(), Map.of(
                    "skuCode", sku.getSkuCode(),
                    "active", active
            ));
        }
    }

    @Override
    @Transactional
    public void setSkuDistribution(UUID skuId, SkuDistribution distribution) {
        Sku sku = getSkuById(skuId);
        if (distribution == SkuDistribution.DOWNLOAD_GRATUITO
                && (sku.getBindingType() != BindingType.DIGITAL_EBOOK || sku.getEbookMetadata() == null)) {
            throw new BusinessException("Para liberar o download gratuito, a variação precisa ser digital e já ter o arquivo enviado.");
        }
        if (distribution != SkuDistribution.VENDA && sku.isBundle()) {
            throw new BusinessException("Kit não pode ser doado nem baixado. Marque os livros separadamente.");
        }
        skuRepository.setDistribution(skuId, distribution);
        if (auditUseCase != null) {
            auditUseCase.recordEvent("SKU_UPDATE", "SKU", skuId.toString(), Map.of(
                    "skuCode", sku.getSkuCode(),
                    "distribution", distribution.name()
            ));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Sku getSkuById(UUID skuId) {
        return skuRepository.findById(skuId)
                .orElseThrow(() -> new EntityNotFoundException("Variação (SKU)", skuId));
    }

    @Override
    @Transactional(readOnly = true)
    public Sku getSkuByBarcode(UUID tenantId, String barcode) {
        return skuRepository.findByBarcode(tenantId, barcode)
                .orElseThrow(() -> new BusinessException("Variação não encontrada para o código de barras: " + barcode));
    }

    @Override
    @Transactional(readOnly = true)
    public Sku getSkuByIsbn(UUID tenantId, String isbn) {
        String cleaned = IsbnValidator.clean(isbn);
        return skuRepository.findByIsbn(tenantId, cleaned)
                .orElseThrow(() -> new BusinessException("Variação não encontrada para o ISBN: " + isbn));
    }

    @Override
    @Transactional
    public void deleteSku(UUID skuId) {
        getSkuById(skuId);
        skuRepository.deleteById(skuId);
    }

    @Override
    @Transactional
    public Category createCategory(UUID tenantId, CatalogDto.CategoryRequest request) {
        Category category = Category.create(tenantId, request.name(), request.slug(), request.parentId());
        return categoryRepository.save(category);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Category> listCategories(UUID tenantId) {
        return categoryRepository.findAllByTenantId(tenantId);
    }

    @Override
    @Transactional
    public Author createAuthor(UUID tenantId, CatalogDto.AuthorRequest request) {
        Author author = Author.create(tenantId, request.name(), request.biography());
        return authorRepository.save(author);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Author> listAuthors(UUID tenantId) {
        return authorRepository.findAllByTenantId(tenantId);
    }

    @Override
    @Transactional
    public Publisher createPublisher(UUID tenantId, CatalogDto.PublisherRequest request) {
        Publisher publisher = Publisher.create(tenantId, request.name());
        return publisherRepository.save(publisher);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Publisher> listPublishers(UUID tenantId) {
        return publisherRepository.findAllByTenantId(tenantId);
    }

    @Override
    public CatalogDto.PresignedUrlResponse generateCoverUploadUrl(UUID tenantId, UUID productId, String fileName, String contentType) {
        String key = "tenants/" + tenantId + "/products/" + productId + "/covers/" + UUID.randomUUID() + "-" + fileName;
        Duration duration = Duration.ofMinutes(15);
        String uploadUrl = storagePort.generatePresignedUploadUrl(mediaBucket, key, duration);
        return new CatalogDto.PresignedUrlResponse(uploadUrl, key, duration.toSeconds());
    }

    @Override
    public CatalogDto.PresignedUrlResponse generateEbookUploadUrl(UUID tenantId, UUID skuId, String fileName, String contentType) {
        String safeFileName = (fileName != null && !fileName.isBlank()) ? fileName.replace(",", "_") : "ebook.pdf";
        String key = "tenants/" + tenantId + "/ebooks/" + skuId + "/" + UUID.randomUUID() + "-" + safeFileName;
        Duration duration = Duration.ofMinutes(15);
        String uploadUrl = storagePort.generatePresignedUploadUrl(ebooksBucket, key, duration);
        return new CatalogDto.PresignedUrlResponse(uploadUrl, key, duration.toSeconds());
    }

    @Override
    public String generateEbookDownloadUrl(UUID tenantId, UUID skuId) {
        return generateEbookDownloadUrl(tenantId, skuId, null);
    }

    @Override
    public String generateEbookDownloadUrl(UUID tenantId, UUID skuId, String s3Key) {
        Sku sku = getSkuById(skuId);
        String targetKey;
        if (s3Key != null && !s3Key.isBlank()) {
            String expectedPrefix = "tenants/" + tenantId + "/ebooks/" + skuId + "/";
            if (!s3Key.startsWith(expectedPrefix) || s3Key.contains("..")) {
                throw new BusinessException("Chave de arquivo digital inválida para esta variação.");
            }
            targetKey = s3Key;
        } else {
            if (sku.getEbookMetadata() == null) {
                throw new BusinessException("Esta variação não possui arquivo digital / e-book associado.");
            }
            targetKey = sku.getEbookMetadata().getFileS3Key();
        }
        return storagePort.generatePresignedDownloadUrl(ebooksBucket, targetKey, Duration.ofMinutes(15));
    }

    @Override
    @Transactional
    public ProductImage registerProductImage(UUID tenantId, UUID productId, CatalogDto.RegisterProductImageRequest request) {
        Product product = getProductById(productId);
        UUID resolvedSkuId = request.skuId();
        if (resolvedSkuId == null && !product.getSkus().isEmpty()) {
            resolvedSkuId = product.getSkus().get(0).getId();
        }

        List<ProductImageJpaEntity> existing = productImageRepository.findAllByProductIdOrderByDisplayOrderAsc(productId);
        if (request.primary()) {
            for (ProductImageJpaEntity img : existing) {
                if (img.isPrimary()) {
                    img.setPrimary(false);
                }
            }
            if (!existing.isEmpty()) {
                productImageRepository.saveAll(existing);
            }
        }

        String baseUrl = (publicEndpointUrl != null && !publicEndpointUrl.isBlank())
                ? publicEndpointUrl
                : storageEndpointUrl;
        String cleanBase = baseUrl != null ? baseUrl.replaceAll("/+$", "") : "http://localhost:9000";
        String cleanKey = request.s3Key().replaceAll("^/+", "");
        String resolvedUrl = (request.imageUrl() != null && !request.imageUrl().isBlank())
                ? request.imageUrl().trim()
                : cleanBase + "/" + mediaBucket + "/" + cleanKey;

        int nextOrder = existing.size();
        boolean shouldBePrimary = request.primary() || existing.isEmpty();

        ProductImageJpaEntity entity = ProductImageJpaEntity.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .productId(productId)
                .skuId(resolvedSkuId)
                .imageUrl(resolvedUrl)
                .s3Key(cleanKey)
                .primary(shouldBePrimary)
                .displayOrder(nextOrder)
                .createdAt(Instant.now())
                .build();

        ProductImageJpaEntity saved = productImageRepository.save(entity);
        return new ProductImage(
                saved.getId(),
                saved.getTenantId(),
                saved.getProductId(),
                saved.getSkuId(),
                saved.getImageUrl(),
                saved.getS3Key(),
                saved.isPrimary(),
                saved.getDisplayOrder()
        );
    }

    @Override
    @Transactional
    public void deleteProductImage(UUID productId, UUID imageId) {
        productImageRepository.findById(imageId).ifPresent(img -> {
            if (!img.getProductId().equals(productId)) {
                throw new BusinessException("Imagem não pertence ao produto informado.");
            }
            productImageRepository.deleteById(imageId);
        });
    }

    @Override
    @Transactional
    public EbookMetadata registerSkuEbook(UUID tenantId, UUID skuId, CatalogDto.RegisterSkuEbookRequest request) {
        getSkuById(skuId);
        String cleanKey = request.fileS3Key().replaceAll("^/+", "");
        String rawFormat = request.fileFormat();
        final String format = (rawFormat == null || rawFormat.isBlank())
                ? (cleanKey.toLowerCase().endsWith(".epub") ? "EPUB" : "PDF")
                : rawFormat.trim().toUpperCase();

        EbookMetadataJpaEntity entity = ebookMetadataRepository.findBySkuId(skuId)
                .map(existing -> {
                    existing.setFileS3Key(cleanKey);
                    existing.setFileFormat(format);
                    existing.setFileSizeBytes(Math.max(0L, request.fileSizeBytes()));
                    existing.setDrmEnabled(request.drmEnabled());
                    return existing;
                })
                .orElseGet(() -> EbookMetadataJpaEntity.builder()
                        .id(UUID.randomUUID())
                        .tenantId(tenantId)
                        .skuId(skuId)
                        .fileS3Key(cleanKey)
                        .fileFormat(format)
                        .fileSizeBytes(Math.max(0L, request.fileSizeBytes()))
                        .drmEnabled(request.drmEnabled())
                        .createdAt(Instant.now())
                        .build());

        EbookMetadataJpaEntity saved = ebookMetadataRepository.save(entity);
        return new EbookMetadata(
                saved.getId(),
                saved.getTenantId(),
                saved.getSkuId(),
                saved.getFileS3Key(),
                saved.getFileFormat(),
                saved.getFileSizeBytes(),
                saved.isDrmEnabled()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public int calculateAvailableStock(UUID tenantId, UUID companyId, UUID skuId) {
        return calculateAvailableStock(tenantId, companyId, List.of(getSkuById(skuId))).get(skuId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Integer> calculateAvailableStock(UUID tenantId, UUID companyId, Collection<Sku> skus) {
        // O saldo de um kit vem dos componentes
        List<UUID> ids = skus.stream()
                .flatMap(sku -> sku.isBundle() ? sku.getBundleItems().stream().map(BundleItem::getItemSkuId) : Stream.of(sku.getId()))
                .distinct()
                .toList();
        Map<UUID, Integer> stock = stockRepository.findAvailableStockBySkuIds(tenantId, companyId, ids);
        return skus.stream().collect(Collectors.toMap(Sku::getId, sku -> sku.calculateVirtualStock(stock)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<FiscalDecompositionItem> decomposeBundle(UUID skuId, BigDecimal invoicedTotal) {
        Sku sku = getSkuById(skuId);
        return sku.decomposeBundleForFiscal(invoicedTotal);
    }
}

