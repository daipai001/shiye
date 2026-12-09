package com.shiye.admin.module.audit.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.admin.module.audit.service.AdminAuditService;
import com.shiye.common.api.PageResult;
import com.shiye.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AdminAuditControllerTest {

    @Mock
    private AdminAuditService auditService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminAuditController(auditService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new ByteArrayHttpMessageConverter(),
                        new MappingJackson2HttpMessageConverter(
                                new ObjectMapper().findAndRegisterModules()))
                .build();
    }

    @Test
    void listPassesTimeRangeAndAction() throws Exception {
        LocalDateTime from = LocalDateTime.of(2026, 12, 1, 0, 0);
        LocalDateTime to = LocalDateTime.of(2026, 12, 9, 0, 0);
        when(auditService.list(2, 10, 3L, "USER_STATUS_UPDATE", from, to))
                .thenReturn(PageResult.empty(2, 10));

        mockMvc.perform(get("/admin/api/v1/audit-logs")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("adminId", "3")
                        .param("action", "USER_STATUS_UPDATE")
                        .param("from", "2026-12-01T00:00:00")
                        .param("to", "2026-12-09T00:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(2));

        verify(auditService).list(2, 10, 3L, "USER_STATUS_UPDATE", from, to);
    }

    @Test
    void invalidDateIsRejectedAsValidationError() throws Exception {
        mockMvc.perform(get("/admin/api/v1/audit-logs").param("from", "not-a-date"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));
    }

    @Test
    void exportReturnsCsvAttachment() throws Exception {
        LocalDateTime from = LocalDateTime.of(2026, 12, 1, 0, 0);
        LocalDateTime to = LocalDateTime.of(2026, 12, 9, 0, 0);
        when(auditService.exportCsv(3L, "LOGIN", from, to))
                .thenReturn("id,action\n1,LOGIN\n");

        mockMvc.perform(get("/admin/api/v1/audit-logs/export")
                        .param("adminId", "3")
                        .param("action", "LOGIN")
                        .param("from", "2026-12-01T00:00:00")
                        .param("to", "2026-12-09T00:00:00"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"shiye-audit-logs.csv\""))
                .andExpect(content().string("id,action\n1,LOGIN\n"));
    }
}
