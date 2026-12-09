package com.shiye.user.module.usage.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.api.PageResult;
import com.shiye.common.web.GlobalExceptionHandler;
import com.shiye.user.common.security.UserContext;
import com.shiye.user.module.usage.domain.vo.QuotaVO;
import com.shiye.user.module.usage.domain.vo.UsageSummaryVO;
import com.shiye.user.module.usage.service.UsageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class UsageControllerTest {

    @Mock
    private UsageService usageService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new UsageController(usageService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new ByteArrayHttpMessageConverter(),
                        new MappingJackson2HttpMessageConverter(
                                new ObjectMapper().findAndRegisterModules()))
                .build();
        UserContext.set(new UserContext.UserPrincipal(7L, "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void quotaReturnsCurrentUserQuota() throws Exception {
        when(usageService.quota(7L)).thenReturn(new QuotaVO(
                "2026-12", 100_000, 1_200, 98_800,
                new BigDecimal("5.00"), new BigDecimal("0.10"), new BigDecimal("4.90"),
                LocalDateTime.of(2027, 1, 1, 0, 0)));

        mockMvc.perform(get("/api/v1/usage/quota"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.month").value("2026-12"))
                .andExpect(jsonPath("$.data.tokenRemaining").value(98_800));

        verify(usageService).quota(7L);
    }

    @Test
    void exportReturnsCsvAttachment() throws Exception {
        when(usageService.exportCsv(7L, "ARTICLE", "CHAT", "deepseek", "SUCCESS"))
                .thenReturn("id,tokens\n1,10\n");

        mockMvc.perform(get("/api/v1/usage/export")
                        .param("source", "ARTICLE")
                        .param("scene", "CHAT")
                        .param("model", "deepseek")
                        .param("status", "SUCCESS"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"shiye-usage.csv\""))
                .andExpect(content().string("id,tokens\n1,10\n"));
    }

    @Test
    void recordsPassPaginationAndFilters() throws Exception {
        when(usageService.records(7L, 2, 10, "ARTICLE", "CHAT", "deepseek", "SUCCESS"))
                .thenReturn(PageResult.empty(2, 10));

        mockMvc.perform(get("/api/v1/usage/records")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("source", "ARTICLE")
                        .param("scene", "CHAT")
                        .param("model", "deepseek")
                        .param("status", "SUCCESS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(10));

        verify(usageService).records(7L, 2, 10, "ARTICLE", "CHAT", "deepseek", "SUCCESS");
    }

    @Test
    void summaryUsesRequestedWindow() throws Exception {
        when(usageService.summary(7L, 30)).thenReturn(new UsageSummaryVO(
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7), 7,
                3, 100, new BigDecimal("0.01"), 0, List.of(), List.of(), List.of()));

        mockMvc.perform(get("/api/v1/usage/summary").param("days", "30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days").value(7))
                .andExpect(jsonPath("$.data.calls").value(3));

        verify(usageService).summary(7L, 30);
    }
}
