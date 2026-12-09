package com.shiye.admin.module.auth.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.admin.common.security.AdminRateLimitService;
import com.shiye.admin.module.auth.domain.dto.AdminLoginRequest;
import com.shiye.admin.module.auth.domain.vo.AdminTokenResponse;
import com.shiye.admin.module.auth.service.AdminAuthService;
import com.shiye.common.web.ClientIpResolver;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AdminAuthControllerTest {

    @Mock
    private AdminAuthService adminAuthService;
    @Mock
    private AdminRateLimitService rateLimitService;
    @Mock
    private ClientIpResolver clientIpResolver;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new AdminAuthController(adminAuthService, rateLimitService, clientIpResolver))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(
                        new ObjectMapper().findAndRegisterModules()))
                .build();
    }

    @Test
    void loginReturnsAdminToken() throws Exception {
        when(clientIpResolver.resolve(any())).thenReturn("127.0.0.1");
        when(adminAuthService.login(any(AdminLoginRequest.class), nullable(String.class),
                eq("127.0.0.1")))
                .thenReturn(new AdminTokenResponse("admin-access", "admin-refresh", 7200,
                        "Bearer", null));

        mockMvc.perform(post("/admin/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","password":"Password123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("admin-access"))
                .andExpect(jsonPath("$.data.expiresIn").value(7200));

        verify(adminAuthService).login(any(AdminLoginRequest.class), nullable(String.class),
                eq("127.0.0.1"));
    }

    @Test
    void invalidLoginIsRejectedBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/admin/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"bad","password":""}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        verifyNoInteractions(adminAuthService);
    }

    @Test
    void rateLimitedLoginReturns429() throws Exception {
        when(clientIpResolver.resolve(any())).thenReturn("127.0.0.1");
        when(rateLimitService.hitAuth("127.0.0.1"))
                .thenReturn(new AdminRateLimitService.RateLimitResult(10, 0, 1_800_000_000L, true));

        mockMvc.perform(post("/admin/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@example.com","password":"Password123"}
                                """))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(42901));

        verifyNoInteractions(adminAuthService);
    }
}
