package com.shiye.admin.module.users.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.admin.module.audit.service.AdminAuditService;
import com.shiye.admin.module.users.domain.dto.AdminUserStatusRequest;
import com.shiye.admin.module.users.domain.vo.AdminUserVO;
import com.shiye.admin.module.users.service.AdminUserService;
import com.shiye.common.api.PageResult;
import com.shiye.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AdminUserControllerTest {

    @Mock
    private AdminUserService adminUserService;
    @Mock
    private AdminAuditService auditService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new AdminUserController(adminUserService, auditService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(
                        new ObjectMapper().findAndRegisterModules()))
                .build();
    }

    @Test
    void listPassesFilters() throws Exception {
        when(adminUserService.list(2, 10, "alice", "ACTIVE", "createdAt"))
                .thenReturn(PageResult.empty(2, 10));

        mockMvc.perform(get("/admin/api/v1/users")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("q", "alice")
                        .param("status", "ACTIVE")
                        .param("sort", "createdAt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.page").value(2));

        verify(adminUserService).list(2, 10, "alice", "ACTIVE", "createdAt");
    }

    @Test
    void statusUpdateWritesAuditRecord() throws Exception {
        when(adminUserService.updateStatus(9L, new AdminUserStatusRequest("DISABLED")))
                .thenReturn(new AdminUserVO("9", "user@example.com", "User", "DISABLED",
                        "USER", 100_000, 0, new BigDecimal("5.00"), BigDecimal.ZERO,
                        0, null, LocalDateTime.of(2026, 12, 1, 10, 0)));

        mockMvc.perform(put("/admin/api/v1/users/9/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status":"DISABLED"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISABLED"));

        verify(adminUserService).updateStatus(9L, new AdminUserStatusRequest("DISABLED"));
        verify(auditService).record("USER_STATUS_UPDATE", "USER", "9",
                Map.of("status", "DISABLED"));
    }

    @Test
    void invalidStatusIsRejectedBeforeServiceCall() throws Exception {
        mockMvc.perform(put("/admin/api/v1/users/9/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status":"DELETED"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        verifyNoInteractions(adminUserService, auditService);
    }
}
