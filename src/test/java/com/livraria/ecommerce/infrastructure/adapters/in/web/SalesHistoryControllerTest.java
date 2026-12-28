package com.livraria.ecommerce.infrastructure.adapters.in.web;

import com.livraria.ecommerce.domain.model.common.DateRange;
import com.livraria.ecommerce.domain.model.common.PageSlice;
import com.livraria.ecommerce.domain.model.ecommerce.SalesHistory;
import com.livraria.ecommerce.domain.port.in.SalesHistoryUseCase;
import com.livraria.ecommerce.domain.port.in.SalesHistoryUseCase.Access;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class SalesHistoryControllerTest {

    @Mock private SalesHistoryUseCase salesHistoryUseCase;
    @InjectMocks private SalesHistoryController controller;

    private final UUID tenantId = UUID.randomUUID();

    @Test
    @DisplayName("Repassa período, filtros e página, e devolve o total e o resumo")
    void passesFilters() throws Exception {
        search("?from=2026-12-01&to=2026-12-31&channel=BALCAO&paymentStatus=PAGO&query=ana&page=2&size=9999", "FINANCIAL_VIEW");

        verify(salesHistoryUseCase).search(tenantId, new Access(true, false, false, false),
                new SalesHistory.Filter(new DateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)),
                        SalesHistory.Channel.BALCAO, null, SalesHistory.Payment.PAGO, "ana"),
                new PageSlice(2, PageSlice.MAX_SIZE));
    }

    @Test
    @DisplayName("Quem só consulta estoque vê os eventos, mas não o balcão")
    void stockReaderSeesOnlyEvents() throws Exception {
        search("", "STOCK_READ");
        verify(salesHistoryUseCase).search(eq(tenantId), eq(new Access(false, false, true, false)), any(), any());
    }

    @Test
    @DisplayName("Operador de caixa vê balcão e eventos; a permissão fiscal libera as notas")
    void sellerSeesCounterAndEvents() throws Exception {
        search("", "PDV_SELL", "FISCAL_EMIT_NFCE");
        verify(salesHistoryUseCase).search(eq(tenantId), eq(new Access(false, true, true, true)), any(), any());
    }

    private void search(String query, String... authorities) throws Exception {
        when(salesHistoryUseCase.search(any(), any(), any(), any())).thenReturn(new SalesHistory.View(List.of(), 1234,
                new SalesHistory.Summary(5000, Map.of(SalesHistory.Channel.BALCAO, 5000L), 0, 0, BigDecimal.TEN)));
        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/api/v1/sales-history" + query).header("X-Tenant-ID", tenantId.toString())
                        .principal(new UsernamePasswordAuthenticationToken("u", null, AuthorityUtils.createAuthorityList(authorities))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1234))
                .andExpect(jsonPath("$.summary.channelCounts.BALCAO").value(5000));
    }
}
