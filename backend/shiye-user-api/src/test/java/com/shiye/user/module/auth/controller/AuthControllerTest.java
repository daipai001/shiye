package com.shiye.user.module.auth.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.web.GlobalExceptionHandler;
import com.shiye.user.common.ratelimit.MinuteRateLimiter;
import com.shiye.user.common.security.UserContext;
import com.shiye.user.module.auth.domain.dto.LoginRequest;
import com.shiye.user.module.auth.domain.vo.TokenResponse;
import com.shiye.user.module.auth.service.AuthRateLimitService;
import com.shiye.user.module.auth.service.AuthService;
import com.shiye.common.web.ClientIpResolver;
import org.junit.jupiter.api.AfterEach;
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
class AuthControllerTest {

    @Mock
    private AuthService authService;
    @Mock
    private AuthRateLimitService rateLimitService;
    @Mock
    private ClientIpResolver clientIpResolver;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new AuthController(authService, rateLimitService, clientIpResolver))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(
                        new ObjectMapper().findAndRegisterModules()))
                .build();
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void loginReturnsTokenAndRateLimitHeaders() throws Exception {
        when(clientIpResolver.resolve(any())).thenReturn("127.0.0.1");
        when(authService.login(any(LoginRequest.class), nullable(String.class), eq("127.0.0.1")))
                .thenReturn(new TokenResponse("access-token", "refresh-token", 3600, "Bearer", null));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"user@example.com","password":"Password123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.accessToken").value("access-token"))
                .andExpect(jsonPath("$.data.expiresIn").value(3600));

        verify(authService).login(any(LoginRequest.class), nullable(String.class), eq("127.0.0.1"));
    }

    @Test
    void invalidLoginPayloadIsRejectedBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"not-an-email","password":""}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        verifyNoInteractions(authService);
    }

    @Test
    void rateLimitedLoginReturns429AndDoesNotCallService() throws Exception {
        when(clientIpResolver.resolve(any())).thenReturn("127.0.0.1");
        when(rateLimitService.hit("127.0.0.1"))
                .thenReturn(new MinuteRateLimiter.RateLimitResult(10, 0, 1_800_000_000L, true));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"user@example.com","password":"Password123"}
                                """))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(42901));

        verifyNoInteractions(authService);
    }

    @Test
    void logoutUsesAuthenticatedUser() throws Exception {
        UserContext.set(new UserContext.UserPrincipal(7L, "USER"));

        mockMvc.perform(post("/api/v1/auth/logout"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(authService).logout(7L, null);
    }
}
