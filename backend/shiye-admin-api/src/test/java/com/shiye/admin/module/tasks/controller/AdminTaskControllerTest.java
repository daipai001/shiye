package com.shiye.admin.module.tasks.controller;

import com.shiye.admin.module.audit.service.AdminAuditService;
import com.shiye.admin.module.tasks.domain.vo.AdminTaskVO;
import com.shiye.admin.module.tasks.service.AdminTaskService;
import com.shiye.common.api.PageResult;
import com.shiye.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AdminTaskControllerTest {

    @Mock
    private AdminTaskService taskService;
    @Mock
    private AdminAuditService auditService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new AdminTaskController(taskService, auditService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listPassesFilters() throws Exception {
        when(taskService.list(2, 10, 9L, "FAILED"))
                .thenReturn(PageResult.of(List.of(task()), 1, 2, 10));

        mockMvc.perform(get("/admin/api/v1/tasks")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("userId", "9")
                        .param("status", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].status").value("FAILED"));

        verify(taskService).list(2, 10, 9L, "FAILED");
    }

    @Test
    void retryReturnsTaskAndWritesAudit() throws Exception {
        when(taskService.retry(11L)).thenReturn(task());

        mockMvc.perform(post("/admin/api/v1/tasks/11/retry"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("11"));

        verify(auditService).record("TASK_RETRY", "INGEST_TASK", "11", null);
    }

    @Test
    void ingestTaskListUsesIngestService() throws Exception {
        when(taskService.listIngest(1, 20, 9L, "RUNNING"))
                .thenReturn(PageResult.empty(1, 20));

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new AdminIngestTaskController(taskService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mockMvc.perform(get("/admin/api/v1/ingest-tasks")
                        .param("userId", "9")
                        .param("status", "RUNNING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1));

        verify(taskService).listIngest(1, 20, 9L, "RUNNING");
    }

    private static AdminTaskVO task() {
        return new AdminTaskVO("11", "3", "9", "user@example.com", "Title",
                "https://example.com", "FETCH", "URL", "FAILED", 1,
                "TIMEOUT", "timeout", LocalDateTime.of(2026, 12, 9, 10, 0),
                LocalDateTime.of(2026, 12, 9, 10, 1));
    }
}
