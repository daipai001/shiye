package com.shiye.admin.module.usage.controller;

import com.shiye.admin.module.usage.domain.vo.AdminUsageResponse;
import com.shiye.admin.module.usage.service.AdminUsageService;
import com.shiye.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AdminUsageControllerTest {

    @Mock
    private AdminUsageService usageService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminUsageController(usageService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listPassesAdminFilters() throws Exception {
        when(usageService.list(2, 10, 9L, "ARTICLE", "CHAT", "deepseek",
                "SUCCESS", "2026-12-01", "2026-12-09"))
                .thenReturn(new AdminUsageResponse(List.of(), 0, 2, 10, null));

        mockMvc.perform(get("/admin/api/v1/usage")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("userId", "9")
                        .param("source", "ARTICLE")
                        .param("scene", "CHAT")
                        .param("model", "deepseek")
                        .param("status", "SUCCESS")
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-09"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(10));

        verify(usageService).list(2, 10, 9L, "ARTICLE", "CHAT", "deepseek",
                "SUCCESS", "2026-12-01", "2026-12-09");
    }

    @Test
    void exportReturnsCsvAttachment() throws Exception {
        when(usageService.exportCsv(9L, "ARTICLE", "CHAT", "deepseek",
                "SUCCESS", "2026-12-01", "2026-12-09"))
                .thenReturn("id,tokens\n1,10\n");

        mockMvc.perform(get("/admin/api/v1/usage/export")
                        .param("userId", "9")
                        .param("source", "ARTICLE")
                        .param("scene", "CHAT")
                        .param("model", "deepseek")
                        .param("status", "SUCCESS")
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-09"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"shiye-usage.csv\""))
                .andExpect(content().string("id,tokens\n1,10\n"));
    }
}
