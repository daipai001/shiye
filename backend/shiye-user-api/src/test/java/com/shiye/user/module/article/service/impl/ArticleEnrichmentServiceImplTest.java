package com.shiye.user.module.article.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.user.common.ai.chat.ChatCompletion;
import com.shiye.user.common.ai.chat.ChatException;
import com.shiye.user.common.ai.chat.ChatMessage;
import com.shiye.user.common.ai.chat.DeepSeekChatClient;
import com.shiye.user.module.article.domain.entity.ArticleEntity;
import com.shiye.user.module.article.mapper.ArticleMapper;
import com.shiye.user.module.tag.service.TagService;
import com.shiye.user.module.usage.service.UsageService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ArticleEnrichmentServiceImplTest {

    private final ArticleMapper articleMapper = mock(ArticleMapper.class);
    private final TagService tagService = mock(TagService.class);
    private final DeepSeekChatClient chatClient = mock(DeepSeekChatClient.class);
    private final UsageService usageService = mock(UsageService.class);
    private final ArticleEnrichmentServiceImpl service = service(Runnable::run, true, true);

    private ArticleEnrichmentServiceImpl service(Executor executor, boolean aiEnabled,
                                                 boolean enabled) {
        return new ArticleEnrichmentServiceImpl(
                articleMapper, tagService, chatClient, usageService, executor,
                aiEnabled, enabled, 1000, 5, 500);
    }

    private ArticleEntity article(long id, long userId, String status, String title,
                                  String content) {
        ArticleEntity entity = new ArticleEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setStatus(status);
        entity.setTitle(title);
        entity.setContentText(content);
        return entity;
    }

    private void stubModel() {
        when(chatClient.model()).thenReturn("chat-model");
        when(chatClient.inputPrice()).thenReturn(new BigDecimal("2"));
        when(chatClient.outputPrice()).thenReturn(new BigDecimal("8"));
    }

    @Test
    void enrichAsyncSkipsWhenInactiveAndCatchesExecutorRejection() {
        AtomicInteger executions = new AtomicInteger();
        Executor counting = command -> {
            executions.incrementAndGet();
            command.run();
        };
        when(chatClient.isConfigured()).thenReturn(true);

        service(counting, false, true).enrichAsync(7L, 10L);
        service(counting, true, false).enrichAsync(7L, 10L);
        when(chatClient.isConfigured()).thenReturn(false);
        service(counting, true, true).enrichAsync(7L, 10L);
        assertEquals(0, executions.get());

        when(chatClient.isConfigured()).thenReturn(true);
        Executor rejecting = command -> {
            throw new RuntimeException("busy");
        };
        assertDoesNotThrow(() -> service(rejecting, true, true).enrichAsync(7L, 10L));
        verify(articleMapper, never()).findByIdAndUser(anyLong(), anyLong());
    }

    @Test
    void enrichSkipsMissingNonReadyBlankContentAndQuotaRejection() {
        when(chatClient.isConfigured()).thenReturn(true);
        when(articleMapper.findByIdAndUser(10L, 7L)).thenReturn(
                null,
                article(10L, 7L, "FAILED", "title", "content"),
                article(10L, 7L, "READY", "title", "   "),
                article(10L, 7L, "READY", "title", "content"));
        doThrow(new BizException(ErrorCode.USER_QUOTA_EXCEEDED, "quota"))
                .when(usageService).assertCanChat(7L);

        service.enrichAsync(7L, 10L);
        service.enrichAsync(7L, 10L);
        service.enrichAsync(7L, 10L);
        service.enrichAsync(7L, 10L);

        verify(usageService, times(1)).assertCanChat(7L);
        verify(chatClient, never()).complete(anyList(), anyInt(), anyBoolean());
        verify(articleMapper, never()).updateSummary(anyLong(), anyLong(), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void enrichSuccessParsesPayloadRecordsUsageAndUpdatesSummaryTags() {
        stubModel();
        when(chatClient.isConfigured()).thenReturn(true);
        when(articleMapper.findByIdAndUser(10L, 7L))
                .thenReturn(article(10L, 7L, "READY", null, "a".repeat(1500)));
        when(chatClient.complete(anyList(), eq(500), eq(true))).thenReturn(
                new ChatCompletion(
                        "{\"summary\":\"这是一段中文摘要\",\"tags\":[\"RAG\",\"向量检索\"]}",
                        100, 50, 150, false, "stop"));

        service.enrichAsync(7L, 10L);

        ArgumentCaptor<List<ChatMessage>> messagesCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(chatClient).complete(messagesCaptor.capture(), eq(500), eq(true));
        List<ChatMessage> messages = messagesCaptor.getValue();
        assertEquals(2, messages.size());
        assertEquals("system", messages.get(0).role());
        assertTrue(messages.get(0).content().contains("JSON"));
        assertEquals("user", messages.get(1).role());
        String prefix = "标题：未命名资料\n\n正文：\n";
        assertEquals(prefix.length() + 1000, messages.get(1).content().length());
        assertTrue(messages.get(1).content().startsWith(prefix + "a".repeat(1000)));
        verify(usageService).assertCanChat(7L);
        verify(usageService).recordSummary(
                eq(7L),
                argThat(id -> id.startsWith("enrich_") && id.length() == 31),
                eq("WEB"),
                eq("chat-model"),
                eq(100),
                eq(50),
                eq(new BigDecimal("2")),
                eq(new BigDecimal("8")),
                anyInt(),
                eq(false),
                eq(10L));
        verify(articleMapper).updateSummary(10L, 7L, "这是一段中文摘要");
        verify(tagService).replaceArticleTags(7L, 10L, List.of("RAG", "向量检索"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void enrichHandlesLongTitlePlainTextAndUsageAndTagFailures() {
        stubModel();
        when(chatClient.isConfigured()).thenReturn(true);
        when(articleMapper.findByIdAndUser(10L, 7L))
                .thenReturn(article(10L, 7L, "READY", "t".repeat(250), "正文内容"));
        when(chatClient.complete(anyList(), eq(500), eq(true)))
                .thenReturn(new ChatCompletion("  纯文本摘要  ", 10, 5, 15, true, "stop"));
        doThrow(new RuntimeException("usage down")).when(usageService).recordSummary(
                anyLong(), anyString(), anyString(), anyString(), anyInt(), anyInt(),
                any(), any(), anyInt(), anyBoolean(), anyLong());
        doThrow(new RuntimeException("tag down")).when(tagService)
                .replaceArticleTags(anyLong(), anyLong(), anyList());

        service.enrichAsync(7L, 10L);

        ArgumentCaptor<List<ChatMessage>> messagesCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(chatClient).complete(messagesCaptor.capture(), eq(500), eq(true));
        String expectedUser = "标题：" + "t".repeat(200) + "\n\n正文：\n正文内容";
        assertEquals(expectedUser, messagesCaptor.getValue().get(1).content());
        verify(articleMapper).updateSummary(10L, 7L, "纯文本摘要");
        verify(tagService).replaceArticleTags(7L, 10L, List.of());
    }

    @Test
    @SuppressWarnings("unchecked")
    void enrichSkipsUpdateWhenSummaryBlankAndSwallowsModelErrors() {
        stubModel();
        when(chatClient.isConfigured()).thenReturn(true);
        when(articleMapper.findByIdAndUser(10L, 7L))
                .thenReturn(article(10L, 7L, "READY", "title", "content"));
        when(chatClient.complete(anyList(), eq(500), eq(true)))
                .thenReturn(new ChatCompletion("   ", 1, 1, 2, false, "stop"))
                .thenThrow(new ChatException("AI_FAILED", "down"))
                .thenThrow(new RuntimeException("boom"));

        service.enrichAsync(7L, 10L);
        service.enrichAsync(7L, 10L);
        service.enrichAsync(7L, 10L);

        verify(chatClient, times(3)).complete(anyList(), eq(500), eq(true));
        verify(articleMapper, never()).updateSummary(anyLong(), anyLong(), anyString());
        verify(tagService, never()).replaceArticleTags(anyLong(), anyLong(), anyList());
    }
}
