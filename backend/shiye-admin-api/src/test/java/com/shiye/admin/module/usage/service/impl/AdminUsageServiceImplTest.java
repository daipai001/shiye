package com.shiye.admin.module.usage.service.impl;

import com.shiye.admin.module.usage.domain.entity.AdminUsageRowEntity;
import com.shiye.admin.module.usage.domain.entity.AdminUsageSummaryRow;
import com.shiye.admin.module.usage.mapper.AdminUsageMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminUsageServiceImplTest {

    private final AdminUsageMapper mapper = mock(AdminUsageMapper.class);
    private final AdminUsageServiceImpl service = new AdminUsageServiceImpl(mapper);

    @Test
    void clampsPaginationAndComputesErrorRate() {
        when(mapper.count(any(), any(), any(), any(), any(), any(), any())).thenReturn(12L);
        when(mapper.findPage(any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of());
        AdminUsageSummaryRow summary = new AdminUsageSummaryRow();
        summary.setCalls(10L);
        summary.setTokens(1000L);
        summary.setCost(new BigDecimal("0.5"));
        summary.setErrors(2L);
        when(mapper.summary(any(), any(), any(), any(), any(), any(), any())).thenReturn(summary);
        when(mapper.sourceSplit(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of());
        when(mapper.modelSplit(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of());

        var result = service.list(0, 1000, null, " web ", null, null, null, null, null);

        assertEquals(1, result.page());
        assertEquals(100, result.pageSize());
        assertEquals(0.2, result.summary().errorRate(), 0.0001);
        assertEquals(1000, result.summary().tokens());
        verify(mapper).count(eq(null), eq("WEB"), eq(null), eq(null), eq(null), eq(null), eq(null));
        verify(mapper).findPage(
                eq(null), eq("WEB"), eq(null), eq(null), eq(null), eq(null), eq(null), eq(0), eq(100));
    }

    @Test
    void treatsMissingSummaryAsZero() {
        when(mapper.count(any(), any(), any(), any(), any(), any(), any())).thenReturn(0L);
        when(mapper.findPage(any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(List.of());
        when(mapper.summary(any(), any(), any(), any(), any(), any(), any())).thenReturn(null);
        when(mapper.sourceSplit(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of());
        when(mapper.modelSplit(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of());

        var result = service.list(1, 20, null, null, null, null, null, null, null);

        assertEquals(0, result.summary().calls());
        assertEquals(0, result.summary().tokens());
        assertEquals(BigDecimal.ZERO, result.summary().cost());
        assertEquals(0.0, result.summary().errorRate(), 0.0001);
    }

    @Test
    void exportsCsvWithHeaderAndEscapedRows() {
        AdminUsageRowEntity row = new AdminUsageRowEntity();
        row.setId(1L);
        row.setCreatedAt(LocalDateTime.of(2026, 12, 8, 10, 0));
        row.setUserEmail("a,b@example.com");
        row.setSource("WEB");
        row.setScene("CHAT");
        row.setModel("deepseek-chat");
        row.setPromptTokens(null);
        row.setCompletionTokens(10);
        row.setTotalTokens(10);
        row.setCost(new BigDecimal("0.001"));
        row.setLatencyMs(100);
        row.setStatus("SUCCESS");
        row.setRequestId("req-1");
        when(mapper.findPage(any(), any(), any(), any(), any(), any(), any(), eq(0), eq(5000)))
                .thenReturn(List.of(row));

        String csv = service.exportCsv(null, null, null, null, null, null, null);

        assertTrue(csv.startsWith("\uFEFFid,createdAt,userEmail"));
        assertTrue(csv.contains("\"a,b@example.com\""));
        assertTrue(csv.contains(",0,10,10,0.001,100,SUCCESS,req-1"));
    }
}
