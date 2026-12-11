package com.shiye.admin.module.imports.controller;

import com.shiye.admin.module.audit.service.AdminAuditService;
import com.shiye.admin.module.imports.domain.vo.AdminImportRetryResponse;
import com.shiye.admin.module.imports.domain.vo.AdminImportStatusResponse;
import com.shiye.admin.module.imports.service.AdminImportService;
import com.shiye.common.api.PageResult;
import com.shiye.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AdminImportControllerTest {

    @Mock
    private AdminImportService importService;
    @Mock
    private AdminAuditService auditService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new AdminImportController(importService, auditService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listPassesFilters() throws Exception {
        when(importService.list(2, 10, 9L, "FAILED")).thenReturn(PageResult.empty(2, 10));

        mockMvc.perform(get("/admin/api/v1/imports")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("userId", "9")
                        .param("status", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(2));

        verify(importService).list(2, 10, 9L, "FAILED");
    }

    @Test
    void retryReturnsCountAndWritesAudit() throws Exception {
        when(importService.retry(11L, java.util.List.of(1L, 2L)))
                .thenReturn(new AdminImportRetryResponse(2));

        mockMvc.perform(post("/admin/api/v1/imports/11/retry")
                        .contentType("application/json")
                        .content("""
                                {"itemIds":[1,2]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.retried").value(2));

        verify(importService).retry(11L, java.util.List.of(1L, 2L));
        verify(auditService).record("IMPORT_RETRY", "BOOKMARK_IMPORT", "11",
                Map.of("retried", 2));
    }

    @Test
    void pauseReturnsStatusAndWritesAudit() throws Exception {
        when(importService.pause(11L)).thenReturn(new AdminImportStatusResponse("PAUSED"));

        mockMvc.perform(post("/admin/api/v1/imports/11/pause"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"));

        verify(auditService).record("IMPORT_PAUSE", "BOOKMARK_IMPORT", "11", null);
    }

    @Test
    void cancelReturnsStatusAndWritesAudit() throws Exception {
        when(importService.cancel(11L)).thenReturn(new AdminImportStatusResponse("CANCELED"));

        mockMvc.perform(post("/admin/api/v1/imports/11/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"));

        verify(auditService).record("IMPORT_CANCEL", "BOOKMARK_IMPORT", "11", null);
    }
}
