package com.livraria.ecommerce.domain.port.in;

import com.livraria.ecommerce.application.dto.catalog.CatalogDto;
import com.livraria.ecommerce.domain.model.catalog.Author;
import com.livraria.ecommerce.domain.model.catalog.Category;
import com.livraria.ecommerce.domain.model.catalog.EbookMetadata;
import com.livraria.ecommerce.domain.model.catalog.FiscalDecompositionItem;
import com.livraria.ecommerce.domain.model.catalog.Product;
import com.livraria.ecommerce.domain.model.catalog.ProductImage;
import com.livraria.ecommerce.domain.model.catalog.Publisher;
import com.livraria.ecommerce.domain.model.catalog.Sku;
import com.livraria.ecommerce.domain.model.catalog.SkuDistribution;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface CatalogUseCase {

    Product createProduct(CatalogDto.CreateProductRequest request);

    Product updateProduct(UUID productId, CatalogDto.UpdateProductRequest request);

    /** Coloca ou tira o produto da loja sem alterar os demais dados. Num kit, a variação acompanha. */
    void setProductActive(UUID productId, boolean active);

    Product getProductById(UUID productId);

    Product getProductBySlug(UUID tenantId, String slug);

    List<Product> searchProducts(UUID tenantId, String query, UUID categoryId, UUID publisherId, Boolean active, int page, int size);

    long countProducts(UUID tenantId, String query, UUID categoryId, UUID publisherId, Boolean active);

    void deleteProduct(UUID productId);

    Sku addSku(UUID productId, CatalogDto.CreateSkuRequest request);

    Sku updateSku(UUID skuId, CatalogDto.UpdateSkuRequest request);

    /** Coloca ou tira a variação da venda sem alterar os demais dados. */
    void setSkuActive(UUID skuId, boolean active);

    Sku getSkuById(UUID skuId);

    Sku getSkuByBarcode(UUID tenantId, String barcode);

    Sku getSkuByIsbn(UUID tenantId, String isbn);

    /** Define se a variação é vendida, doada mediante aprovação ou baixada de graça. */
    void setSkuDistribution(UUID skuId, SkuDistribution distribution);

    void deleteSku(UUID skuId);

    Category createCategory(UUID tenantId, CatalogDto.CategoryRequest request);

    List<Category> listCategories(UUID tenantId);

    Author createAuthor(UUID tenantId, CatalogDto.AuthorRequest request);

    List<Author> listAuthors(UUID tenantId);

    Publisher createPublisher(UUID tenantId, CatalogDto.PublisherRequest request);

    List<Publisher> listPublishers(UUID tenantId);

    CatalogDto.PresignedUrlResponse generateCoverUploadUrl(UUID tenantId, UUID productId, String fileName, String contentType);

    CatalogDto.PresignedUrlResponse generateEbookUploadUrl(UUID tenantId, UUID skuId, String fileName, String contentType);

    String generateEbookDownloadUrl(UUID tenantId, UUID skuId);

    String generateEbookDownloadUrl(UUID tenantId, UUID skuId, String s3Key);

    ProductImage registerProductImage(UUID tenantId, UUID productId, CatalogDto.RegisterProductImageRequest request);

    void deleteProductImage(UUID productId, UUID imageId);

    EbookMetadata registerSkuEbook(UUID tenantId, UUID skuId, CatalogDto.RegisterSkuEbookRequest request);

    int calculateAvailableStock(UUID tenantId, UUID companyId, UUID skuId);

    /** Saldo disponível de cada SKU na filial, com uma só consulta. */
    Map<UUID, Integer> calculateAvailableStock(UUID tenantId, UUID companyId, Collection<Sku> skus);

    List<FiscalDecompositionItem> decomposeBundle(UUID skuId, BigDecimal invoicedTotal);
}

