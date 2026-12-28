package com.livraria.ecommerce.domain.port.in;

import com.livraria.ecommerce.application.dto.catalog.PromotionDto;

import java.io.InputStream;
import java.util.List;
import java.util.UUID;

public interface PromotionUseCase {
    PromotionDto.ItemPage list(UUID tenantId, PromotionDto.Filter filter, int page, int size);

    /** Todas as variações do filtro, para ações em lote além da página na tela. */
    List<UUID> listIds(UUID tenantId, PromotionDto.Filter filter);

    /** Tudo ou nada: se um item tiver erro, nenhum é gravado e todos os erros são informados. */
    PromotionDto.UpdateResult update(UUID tenantId, List<PromotionDto.Change> changes);

    PromotionDto.ExportFile export(UUID tenantId, PromotionDto.Filter filter, String format);

    /** Confere a planilha sem gravar nada. */
    PromotionDto.ImportPreview previewImport(UUID tenantId, InputStream file, String fileName);
}
