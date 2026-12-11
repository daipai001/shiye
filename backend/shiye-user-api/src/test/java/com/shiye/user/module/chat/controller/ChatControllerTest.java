package com.shiye.user.module.chat.controller;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.web.GlobalExceptionHandler;
import com.shiye.user.common.ratelimit.MinuteRateLimiter;
import com.shiye.user.common.security.UserContext;
import com.shiye.user.module.chat.domain.dto.ChatStreamRequest;
import com.shiye.user.module.chat.domain.dto.PageChatRequest;
import com.shiye.user.module.chat.service.ChatRateLimitService;
import com.shiye.user.module.chat.service.ChatService;
import com.shiye.user.module.usage.domain.vo.ChatReservation;
import com.shiye.user.module.usage.service.UsageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ChatControllerTest {

    @Mock
    private ChatService chatService;
    @Mock
    private UsageService usageService;
    @Mock
    private ChatRateLimitService rateLimitService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ChatController(chatService, usageService, rateLimitService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .build();
        UserContext.set(new UserContext.UserPrincipal(7L, "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void pageStreamStartsSseAndReservesUsage() throws Exception {
        when(usageService.reserveChat(7L, null))
                .thenReturn(new ChatReservation(1L, null, null, null));

        mockMvc.perform(post("/api/v1/chat/page-stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"url":"https://example.com/a","title":"A","content":"long page","question":"总结"}
                                """))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());

        verify(usageService).assertCanChat(7L);
        verify(usageService).reserveChat(7L, null);
        verify(chatService).streamPage(eq(7L), nullable(String.class), any(PageChatRequest.class),
                any(), any());
    }

    @Test
    void streamStartsSseWithTeamScope() throws Exception {
        when(chatService.resolveTeamId(eq(7L), any(ChatStreamRequest.class))).thenReturn(3L);
        when(usageService.reserveChat(7L, 3L))
                .thenReturn(new ChatReservation(2L, null, null, null));

        mockMvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scope":{"type":"TEAM","id":"3"},"question":"本周结论"}
                                """))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());

        verify(usageService).assertCanChat(7L, 3L);
        verify(usageService).reserveChat(7L, 3L);
        verify(chatService).stream(eq(7L), nullable(String.class), any(ChatStreamRequest.class),
                any(), any());
    }

    @Test
    void chatRateLimitReturns429AndDoesNotReserve() throws Exception {
        when(rateLimitService.hit(7L))
                .thenReturn(new MinuteRateLimiter.RateLimitResult(10, 0, 1_800_000_000L, true));

        mockMvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scope":{"type":"GENERAL"},"question":"你好"}
                                """))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(42901));

        verifyNoInteractions(chatService, usageService);
    }

    @Test
    void invalidChatRequestIsRejectedBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scope":{"type":"GENERAL"},"question":""}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        verifyNoInteractions(chatService, usageService);
    }
}
