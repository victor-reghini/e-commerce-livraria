package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.application.dto.catalog.PromotionDto;
import com.livraria.ecommerce.domain.model.catalog.Promotion;
import com.livraria.ecommerce.domain.port.in.PromotionUseCase;
import com.livraria.ecommerce.infrastructure.adapters.out.persistence.tenancy.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/promotions")
@PreAuthorize("hasAnyAuthority('CATALOG_WRITE', 'ROLE_TENANT_ADMIN', 'ROLE_SUPER_ADMIN')")
@Tag(name = "Central de Promoções", description = "Preço Promocional das variações, em tabela, em lote e por planilha")
public class PromotionController {

    private final PromotionUseCase promotionUseCase;

    public PromotionController(PromotionUseCase promotionUseCase) {
        this.promotionUseCase = promotionUseCase;
    }

    @GetMapping
    @Operation(summary = "Listar variações com Preço de Capa, Preço Promocional e situação da promoção")
    public ResponseEntity<PromotionDto.ItemPage> list(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) Promotion.Status status,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID publisherId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        return ResponseEntity.ok(promotionUseCase.list(TenantContext.resolve(tenantHeader),
                new PromotionDto.Filter(query, status, categoryId, publisherId), page, size));
    }

    @GetMapping("/ids")
    @Operation(summary = "Listar os IDs de todas as variações do filtro, para ações em lote")
    public ResponseEntity<List<UUID>> listIds(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) Promotion.Status status,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID publisherId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        return ResponseEntity.ok(promotionUseCase.listIds(TenantContext.resolve(tenantHeader),
                new PromotionDto.Filter(query, status, categoryId, publisherId)));
    }

    @PutMapping
    @Operation(summary = "Definir ou encerrar promoções em lote",
            description = "Tudo ou nada. Com erro em algum item responde 422, com os motivos em validationErrors por skuId.")
    public ResponseEntity<PromotionDto.UpdateResult> update(
            @Valid @RequestBody PromotionDto.UpdateRequest request,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        return ResponseEntity.ok(promotionUseCase.update(TenantContext.resolve(tenantHeader), request.items()));
    }

    @GetMapping("/export")
    @Operation(summary = "Exportar a planilha de promoções (xlsx ou csv) com os filtros da tela")
    public ResponseEntity<byte[]> export(
            @RequestParam(defaultValue = "xlsx") String format,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) Promotion.Status status,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID publisherId,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) {
        PromotionDto.ExportFile file = promotionUseCase.export(TenantContext.resolve(tenantHeader),
                new PromotionDto.Filter(query, status, categoryId, publisherId), format);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.fileName() + "\"")
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }

    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Conferir uma planilha de promoções sem gravar",
            description = "Devolve o efeito e o erro de cada linha. Para gravar, envie as linhas conferidas ao PUT.")
    public ResponseEntity<PromotionDto.ImportPreview> previewImport(
            @RequestParam("file") MultipartFile file,
            @RequestHeader(value = "X-Tenant-ID", required = false) String tenantHeader) throws IOException {
        return ResponseEntity.ok(promotionUseCase.previewImport(
                TenantContext.resolve(tenantHeader), file.getInputStream(), file.getOriginalFilename()));
    }
}
