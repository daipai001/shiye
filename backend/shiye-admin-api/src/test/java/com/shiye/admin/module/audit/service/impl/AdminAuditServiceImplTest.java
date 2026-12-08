package com.shiye.admin.module.audit.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.admin.module.audit.domain.entity.AdminAuditLogRow;
import com.shiye.admin.module.audit.mapper.AdminAuditMapper;
import com.shiye.common.web.ClientIpResolver;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminAuditServiceImplTest {

    private final AdminAuditMapper mapper = mock(AdminAuditMapper.class);
    private final AdminAuditServiceImpl service = new AdminAuditServiceImpl(
            mapper, new ObjectMapper(), mock(ClientIpResolver.class));

    @Test
    void returnsEmptyPageWhenNoRows() {
        when(mapper.count(any(), any(), any(), any())).thenReturn(0L);

        var result = service.list(0, 500, null, " ", null, null);

        assertEquals(1, result.page());
        assertEquals(100, result.pageSize());
        assertTrue(result.items().isEmpty());
        verify(mapper).count(eq(null), eq(null), eq(null), eq(null));
    }

    @Test
    void parsesDetailJsonAndClampsFilters() {
        AdminAuditLogRow row = new AdminAuditLogRow();
        row.setId(1L);
        row.setAdminId(2L);
        row.setAdminEmail("admin@example.com");
        row.setAction("USER_DISABLE");
        row.setResourceType("USER");
        row.setResourceId("5");
        row.setDetail("{\"reason\":\"test\"}");
        row.setCreatedAt(LocalDateTime.of(2026, 12, 8, 10, 0));
        when(mapper.count(any(), any(), any(), any())).thenReturn(1L);
        when(mapper.findPage(any(), any(), any(), any(), anyInt(), anyInt())).thenReturn(List.of(row));

        var result = service.list(1, 20, null, " USER_DISABLE ", null, null);

        assertEquals(1, result.items().size());
        assertEquals("test", result.items().get(0).detail().get("reason").asText());
        verify(mapper).count(eq(null), eq("USER_DISABLE"), eq(null), eq(null));
    }

    @Test
    void exportsAuditCsvWithHeader() {
        AdminAuditLogRow row = new AdminAuditLogRow();
        row.setId(1L);
        row.setAdminId(2L);
        row.setAction("LOGIN,FAILED");
        row.setResourceType("ADMIN");
        row.setResourceId("2");
        row.setCreatedAt(LocalDateTime.of(2026, 12, 8, 10, 0));
        when(mapper.findForExport(any(), any(), any(), any(), eq(10000))).thenReturn(List.of(row));

        String csv = service.exportCsv(null, null, null, null);

        assertTrue(csv.startsWith("\uFEFFid,createdAt,adminId"));
        assertTrue(csv.contains("\"LOGIN,FAILED\""));
    }
}
