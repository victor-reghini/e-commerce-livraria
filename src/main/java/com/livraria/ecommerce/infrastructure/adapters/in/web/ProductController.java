package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.domain.model.catalog.SkuDistribution;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;
import com.livraria.ecommerce.infrastructure.security.UserPrincipal;
import com.livraria.ecommerce.domain.port.in.EcommerceUseCase;
import com.livraria.ecommerce.application.dto.catalog.CatalogDto;
import com.livraria.ecommerce.application.dto.catalog.CatalogResponseMapper;
import com.livraria.ecommerce.domain.model.catalog.EbookMetadata;
import com.livraria.ecommerce.domain.model.catalog.FiscalDecompositionItem;
import com.livraria.ecommerce.domain.model.catalog.Product;
import com.livraria.ecommerce.domain.model.catalog.ProductImage;
import com.livraria.ecommerce.domain.model.catalog.Sku;
import com.livraria.ecommerce.domain.port.in.BatchImportUseCase;
import com.livraria.ecommerce.domain.port.in.CatalogUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/products")
@Tag(name = "Catálogo de Produtos & Estoque", description = "Endpoints para gestão de produtos, variações (SKU), kits, mídias e importação em lote")
public class ProductController {

    private final CatalogUseCase catalogUseCase;
    private final BatchImportUseCase batchImportUseCase;
    private final EcommerceUseCase ecommerceUseCase;

    public ProductController(CatalogUseCase catalogUseCase, BatchImportUseCase batchImportUseCase,
                             EcommerceUseCase ecommerceUseCase) {
        this.ecommerceUseCase = ecommerceUseCase;
        this.catalogUseCase = catalogUseCase;
        this.batchImportUseCase = batchImportUseCase;
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Criar novo Produto Pai com metadados gerais e SKUs iniciais opcionais")
    public ResponseEntity<CatalogDto.ProductResponse> createProduct(
            @Valid @RequestBody CatalogDto.CreateProductRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        CatalogDto.CreateProductRequest scopedRequest = new CatalogDto.CreateProductRequest(
                tenantId,
                request.title(),
                request.subtitle(),
                request.slug(),
                request.synopsis(),
                request.categoryId(),
                request.publisherId(),
                request.productType(),
                request.authors(),
                request.initialSkus()
        );
        Product product = catalogUseCase.createProduct(scopedRequest);
        return ResponseEntity.status(HttpStatus.CREATED).body(toProductResponse(product));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Atualizar Produto Pai existente")
    public ResponseEntity<CatalogDto.ProductResponse> updateProduct(
            @PathVariable UUID id,
            @Valid @RequestBody CatalogDto.UpdateProductRequest request) {
        Product updated = catalogUseCase.updateProduct(id, request);
        return ResponseEntity.ok(toProductResponse(updated));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Colocar ou tirar o produto de venda na loja (num kit, a variação acompanha)")
    public ResponseEntity<Void> setProductActive(@PathVariable UUID id, @RequestParam boolean active) {
        catalogUseCase.setProductActive(id, active);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Buscar Produto por ID com todas as variações e autores")
    public ResponseEntity<CatalogDto.ProductResponse> getProductById(@PathVariable UUID id) {
        Product product = catalogUseCase.getProductById(id);
        return ResponseEntity.ok(toProductResponse(product));
    }

    @GetMapping("/slug/{slug}")
    @Operation(summary = "Buscar Produto pelo slug legível (SEO / Loja pública)")
    public ResponseEntity<CatalogDto.ProductResponse> getProductBySlug(
            @PathVariable String slug,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        Product product = catalogUseCase.getProductBySlug(tenantId, slug);
        return ResponseEntity.ok(toProductResponse(product));
    }

    @GetMapping
    @Operation(summary = "Listar/Pesquisar Produtos com filtros facetados e paginação")
    public ResponseEntity<List<CatalogDto.ProductResponse>> searchProducts(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID publisherId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        List<Product> products = catalogUseCase.searchProducts(tenantId, query, categoryId, publisherId,
                canManageCatalog() ? active : Boolean.TRUE, page, size);
        List<CatalogDto.ProductResponse> responses = products.stream()
                .map(this::toProductResponse)
                .toList();
        return ResponseEntity.ok(responses);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Remover Produto e suas variações associadas")
    public ResponseEntity<Void> deleteProduct(@PathVariable UUID id) {
        catalogUseCase.deleteProduct(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/skus")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Adicionar nova variação (SKU) a um produto pai")
    public ResponseEntity<CatalogDto.SkuResponse> addSku(
            @PathVariable UUID id,
            @Valid @RequestBody CatalogDto.CreateSkuRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        CatalogDto.CreateSkuRequest scopedRequest = new CatalogDto.CreateSkuRequest(
                tenantId,
                request.skuCode(),
                request.barcode(),
                request.isbn(),
                request.bindingType(),
                request.editionYear(),
                request.volume(),
                request.pages(),
                request.catalogingSheetText(),
                request.weightGrams(),
                request.height(),
                request.width(),
                request.depth(),
                request.price(),
                request.promotionalPrice(),
                request.costPrice(),
                request.ncm(),
                request.cfop(),
                request.bundleItems()
        );
        Sku sku = catalogUseCase.addSku(id, scopedRequest);
        return ResponseEntity.status(HttpStatus.CREATED).body(toSkuResponse(sku, null));
    }

    @PutMapping("/skus/{skuId}")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Atualizar atributos de uma variação (SKU)")
    public ResponseEntity<CatalogDto.SkuResponse> updateSku(
            @PathVariable UUID skuId,
            @Valid @RequestBody CatalogDto.UpdateSkuRequest request) {
        Sku updated = catalogUseCase.updateSku(skuId, request);
        return ResponseEntity.ok(toSkuResponse(updated, null));
    }

    @PatchMapping("/skus/{skuId}/status")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Colocar ou tirar a variação (SKU) de venda, na loja e no PDV")
    public ResponseEntity<Void> setSkuActive(@PathVariable UUID skuId, @RequestParam boolean active) {
        catalogUseCase.setSkuActive(skuId, active);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/skus/{skuId}/distribution")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Definir se a variação (SKU) é vendida, doada mediante aprovação ou baixada de graça")
    public ResponseEntity<Void> setSkuDistribution(@PathVariable UUID skuId, @RequestParam SkuDistribution value) {
        catalogUseCase.setSkuDistribution(skuId, value);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/skus/{skuId}")
    @Operation(summary = "Buscar SKU por ID")
    public ResponseEntity<CatalogDto.SkuResponse> getSkuById(
            @PathVariable UUID skuId,
            @RequestParam(required = false) UUID companyId) {
        Sku sku = catalogUseCase.getSkuById(skuId);
        Integer stock = (companyId != null) ? catalogUseCase.calculateAvailableStock(sku.getTenantId(), companyId, skuId) : null;
        return ResponseEntity.ok(toSkuResponse(sku, stock));
    }

    @GetMapping("/skus/barcode/{barcode}")
    @Operation(summary = "Buscar SKU por código de barras / EAN-13 (para PDV e bipagem rápida)")
    public ResponseEntity<CatalogDto.SkuResponse> getSkuByBarcode(
            @PathVariable String barcode,
            @RequestParam(required = false) UUID companyId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        Sku sku = catalogUseCase.getSkuByBarcode(tenantId, barcode);
        Integer stock = (companyId != null) ? catalogUseCase.calculateAvailableStock(sku.getTenantId(), companyId, sku.getId()) : null;
        return ResponseEntity.ok(toSkuResponse(sku, stock));
    }

    @GetMapping("/skus/isbn/{isbn}")
    @Operation(summary = "Buscar SKU pelo ISBN (formato ISBN-10 ou ISBN-13)")
    public ResponseEntity<CatalogDto.SkuResponse> getSkuByIsbn(
            @PathVariable String isbn,
            @RequestParam(required = false) UUID companyId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        Sku sku = catalogUseCase.getSkuByIsbn(tenantId, isbn);
        Integer stock = (companyId != null) ? catalogUseCase.calculateAvailableStock(sku.getTenantId(), companyId, sku.getId()) : null;
        return ResponseEntity.ok(toSkuResponse(sku, stock));
    }

    @DeleteMapping("/skus/{skuId}")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Remover uma variação (SKU)")
    public ResponseEntity<Void> deleteSku(@PathVariable UUID skuId) {
        catalogUseCase.deleteSku(skuId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/skus/{skuId}/stock")
    @PreAuthorize("hasAuthority('STOCK_READ')")
    @Operation(summary = "Consultar saldo de estoque disponível (calcula dinamicamente para Kits Virtuais)")
    public ResponseEntity<Integer> getSkuStock(
            @PathVariable UUID skuId,
            @RequestParam UUID companyId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        int stock = catalogUseCase.calculateAvailableStock(tenantId, companyId, skuId);
        return ResponseEntity.ok(stock);
    }

    @GetMapping("/skus/{skuId}/fiscal-decomposition")
    @PreAuthorize("hasAuthority('STOCK_READ')")
    @Operation(summary = "Calcular rateio fiscal proporcional de Kit para emissão de NF-e/NFC-e")
    public ResponseEntity<List<FiscalDecompositionItem>> decomposeKitFiscal(
            @PathVariable UUID skuId,
            @RequestParam(required = false) BigDecimal invoicedTotal) {
        List<FiscalDecompositionItem> items = catalogUseCase.decomposeBundle(skuId, invoicedTotal);
        return ResponseEntity.ok(items);
    }

    @PostMapping("/{id}/upload-cover-url")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Gerar URL pré-assinada do S3 para upload direto de capa de livro")
    public ResponseEntity<CatalogDto.PresignedUrlResponse> generateCoverUploadUrl(
            @PathVariable UUID id,
            @RequestParam String fileName,
            @RequestParam(defaultValue = "image/jpeg") String contentType,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        CatalogDto.PresignedUrlResponse response = catalogUseCase.generateCoverUploadUrl(tenantId, id, fileName, contentType);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/skus/{skuId}/upload-ebook-url")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Gerar URL pré-assinada do S3 para upload seguro do arquivo digital do E-book")
    public ResponseEntity<CatalogDto.PresignedUrlResponse> generateEbookUploadUrl(
            @PathVariable UUID skuId,
            @RequestParam String fileName,
            @RequestParam(defaultValue = "application/epub+zip") String contentType,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        CatalogDto.PresignedUrlResponse response = catalogUseCase.generateEbookUploadUrl(tenantId, skuId, fileName, contentType);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/{id}/images")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Vincular imagem de capa ou galeria enviada ao MinIO/S3 ao produto")
    public ResponseEntity<CatalogDto.ProductImageResponse> registerProductImage(
            @PathVariable UUID id,
            @Valid @RequestBody CatalogDto.RegisterProductImageRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        ProductImage saved = catalogUseCase.registerProductImage(tenantId, id, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(new CatalogDto.ProductImageResponse(
                saved.getId(), saved.getSkuId(), saved.getImageUrl(), saved.getS3Key(), saved.isPrimary(), saved.getDisplayOrder()
        ));
    }

    @DeleteMapping("/{id}/images/{imageId}")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Remover vínculo de imagem do produto")
    public ResponseEntity<Void> deleteProductImage(
            @PathVariable UUID id,
            @PathVariable UUID imageId) {
        catalogUseCase.deleteProductImage(id, imageId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/skus/{skuId}/ebook")
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Registrar metadados do arquivo digital / e-book após upload no MinIO/S3")
    public ResponseEntity<CatalogDto.EbookMetadataResponse> registerSkuEbook(
            @PathVariable UUID skuId,
            @Valid @RequestBody CatalogDto.RegisterSkuEbookRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        EbookMetadata saved = catalogUseCase.registerSkuEbook(tenantId, skuId, request);
        String key = saved.getFileS3Key();
        String fileName = key != null && key.contains("/") ? key.substring(key.lastIndexOf('/') + 1) : key;
        return ResponseEntity.status(HttpStatus.CREATED).body(new CatalogDto.EbookMetadataResponse(
                saved.getId(), saved.getFileS3Key(), saved.getFileFormat(), saved.getFileSizeBytes(), saved.isDrmEnabled(), fileName
        ));
    }

    @GetMapping("/skus/{skuId}/download-ebook-url")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Gerar link temporário pré-assinado de download para cliente com compra autorizada")
    public ResponseEntity<String> generateEbookDownloadUrl(
            @PathVariable UUID skuId,
            @RequestParam(required = false) String s3Key,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader,
            @AuthenticationPrincipal UserPrincipal principal) {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        if (!canManageCatalog() && !isFreeDownload(tenantId, skuId)
                && !ecommerceUseCase.hasPurchased(tenantId, principal.getId(), skuId)) {
            throw new AccessDeniedException("Download disponível só para quem comprou este e-book, após a confirmação do pagamento.");
        }
        String url = catalogUseCase.generateEbookDownloadUrl(tenantId, skuId, s3Key);
        return ResponseEntity.ok(url);
    }

    private boolean isFreeDownload(UUID tenantId, UUID skuId) {
        Sku sku = catalogUseCase.getSkuById(skuId);
        return sku.getTenantId().equals(tenantId) && sku.isActive() && sku.getDistribution() == SkuDistribution.DOWNLOAD_GRATUITO
                && catalogUseCase.getProductById(sku.getProductId()).isActive();
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
    @Operation(summary = "Importação em lote de planilha Excel (XLSX) ou CSV em chunks de 500 itens com rollback isolado")
    public ResponseEntity<CatalogDto.BatchImportResult> importSpreadsheet(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "companyId", required = false) UUID companyId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) throws IOException {
        UUID tenantId = TenantContext.resolve(tenantHeader);
        CatalogDto.BatchImportResult result = batchImportUseCase.importSpreadsheet(
                tenantId, companyId, file.getInputStream(), file.getOriginalFilename()
        );
        return ResponseEntity.ok(result);
    }

    /** Rotas de leitura são públicas: preço de custo e produtos inativos só para quem gerencia o catálogo. */
    private static boolean canManageCatalog() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> "CATALOG_WRITE".equals(a.getAuthority()));
    }

    private CatalogDto.ProductResponse toProductResponse(Product product) {
        CatalogDto.ProductResponse response = CatalogResponseMapper.toProductResponse(product, null);
        return canManageCatalog() ? response : response.withoutCost();
    }

    private CatalogDto.SkuResponse toSkuResponse(Sku sku, Integer stock) {
        CatalogDto.SkuResponse response = CatalogResponseMapper.toSkuResponse(sku, stock);
        return canManageCatalog() ? response : response.withoutCost();
    }
}
