package com.shiye.admin.module.models.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.admin.module.models.domain.dto.AdminModelUpdateRequest;
import com.shiye.admin.module.models.domain.vo.AdminModelConfigVO;
import com.shiye.admin.module.models.domain.vo.ModelTestVO;
import com.shiye.admin.module.models.service.AdminModelSettingsService;
import com.shiye.admin.module.settings.service.AdminSettingsService;
import com.shiye.common.ai.ModelConfig;
import com.shiye.common.settings.SystemSettings;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminModelServiceImplTest {

    private final AdminModelSettingsService modelSettingsService = mock(AdminModelSettingsService.class);
    private final AdminSettingsService systemSettingsService = mock(AdminSettingsService.class);
    private final AdminModelServiceImpl service = new AdminModelServiceImpl(
            new ObjectMapper(), modelSettingsService, systemSettingsService);

    @Test
    void configMasksKeysAndReportsBudgetAndSource() {
        ModelConfig config = config("sk-1234567890", "http", "embed-key-12345", true, "short");
        when(modelSettingsService.current()).thenReturn(config);
        when(modelSettingsService.fromDatabase()).thenReturn(true);
        when(systemSettingsService.current()).thenReturn(system());

        AdminModelConfigVO vo = service.config();

        assertEquals("DeepSeek", vo.chat().provider());
        assertEquals("sk-1****7890", vo.chat().apiKeyMasked());
        assertTrue(vo.chat().configured());
        assertEquals("http", vo.embedding().provider());
        assertEquals("embe****2345", vo.embedding().apiKeyMasked());
        assertTrue(vo.embedding().configured());
        assertEquals("****", vo.rerank().apiKeyMasked());
        assertTrue(vo.rerank().configured());
        assertEquals(5000L, vo.budget().globalMonthlyTokens());
        assertEquals(30.00, vo.budget().globalMonthlyCost().doubleValue());
        assertEquals(1000L, vo.budget().defaultUserTokens());
        assertEquals("DATABASE", vo.source());
    }

    @Test
    void configHandlesEmptyKeysDevEmbeddingAndDisabledRerank() {
        ModelConfig config = config("", "dev", "", false, "");
        when(modelSettingsService.current()).thenReturn(config);
        when(modelSettingsService.fromDatabase()).thenReturn(false);
        when(systemSettingsService.current()).thenReturn(system());

        AdminModelConfigVO vo = service.config();

        assertNull(vo.chat().apiKeyMasked());
        assertFalse(vo.chat().configured());
        assertNull(vo.embedding().apiKeyMasked());
        assertTrue(vo.embedding().configured());
        assertNull(vo.rerank().apiKeyMasked());
        assertFalse(vo.rerank().configured());
        assertEquals("ENV", vo.source());
    }

    @Test
    void updateKeepsExistingKeysAndFallbacksWhenBlank() {
        ModelConfig current = config("old-chat-key", "http", "old-embed-key", true, "old-rerank-key");
        AtomicReference<ModelConfig> savedRef = new AtomicReference<>();
        when(modelSettingsService.current()).thenAnswer(invocation ->
                savedRef.get() == null ? current : savedRef.get());
        when(modelSettingsService.save(any(ModelConfig.class), anyLong())).thenAnswer(invocation -> {
            ModelConfig saved = invocation.getArgument(0);
            savedRef.set(saved);
            return saved;
        });
        when(modelSettingsService.fromDatabase()).thenReturn(true);
        when(systemSettingsService.current()).thenReturn(system());

        AdminModelUpdateRequest request = new AdminModelUpdateRequest(
                new AdminModelUpdateRequest.ChatUpdate(
                        " https://new.example/v1 ", " new-model ", "  ",
                        1024, 0.3, new BigDecimal("1.5"), new BigDecimal("3.5")),
                new AdminModelUpdateRequest.EmbeddingUpdate(
                        " https://embed.example/v1 ", " embed-model ", null, 768, 8),
                new AdminModelUpdateRequest.RerankUpdate(
                        true, "   ", "", "  "));

        service.update(request, 9L);

        ArgumentCaptor<ModelConfig> captor = ArgumentCaptor.forClass(ModelConfig.class);
        verify(modelSettingsService).save(captor.capture(), eq(9L));
        ModelConfig saved = captor.getValue();
        assertEquals("https://new.example/v1", saved.chat().baseUrl());
        assertEquals("old-chat-key", saved.chat().apiKey());
        assertEquals("new-model", saved.chat().model());
        assertEquals(1024, saved.chat().maxTokens());
        assertEquals("old-embed-key", saved.embedding().apiKey());
        assertEquals("embed-model", saved.embedding().model());
        assertEquals(768, saved.embedding().dimension());
        assertEquals(8, saved.embedding().batchSize());
        assertTrue(saved.rerank().enabled());
        assertEquals("https://rerank.example/v1", saved.rerank().baseUrl());
        assertEquals("old-rerank-key", saved.rerank().apiKey());
        assertEquals("rerank-model", saved.rerank().model());
    }

    @Test
    void updateReplacesKeysWhenProvided() {
        ModelConfig current = config("old-chat-key", "http", "old-embed-key", false, "");
        AtomicReference<ModelConfig> savedRef = new AtomicReference<>();
        when(modelSettingsService.current()).thenAnswer(invocation ->
                savedRef.get() == null ? current : savedRef.get());
        when(modelSettingsService.save(any(ModelConfig.class), anyLong())).thenAnswer(invocation -> {
            ModelConfig saved = invocation.getArgument(0);
            savedRef.set(saved);
            return saved;
        });
        when(modelSettingsService.fromDatabase()).thenReturn(true);
        when(systemSettingsService.current()).thenReturn(system());

        AdminModelUpdateRequest request = new AdminModelUpdateRequest(
                new AdminModelUpdateRequest.ChatUpdate(
                        "https://new.example/v1", "model", " new-chat-key ",
                        2048, 0.2, BigDecimal.ONE, new BigDecimal("2")),
                new AdminModelUpdateRequest.EmbeddingUpdate(
                        "https://embed.example/v1", "embed", " new-embed-key ", 1024, 16),
                new AdminModelUpdateRequest.RerankUpdate(
                        true, "https://rerank.example/v1", "rerank-model", "rerank-key"));

        service.update(request, 9L);

        ArgumentCaptor<ModelConfig> captor = ArgumentCaptor.forClass(ModelConfig.class);
        verify(modelSettingsService).save(captor.capture(), eq(9L));
        ModelConfig saved = captor.getValue();
        assertEquals("new-chat-key", saved.chat().apiKey());
        assertEquals("new-embed-key", saved.embedding().apiKey());
        assertEquals("rerank-key", saved.rerank().apiKey());
        assertEquals("https://rerank.example/v1", saved.rerank().baseUrl());
    }

    @Test
    void testReturnsValidationMessagesWithoutCallingNetwork() {
        ModelConfig config = config("", "dev", "", false, "");
        when(modelSettingsService.current()).thenReturn(config);

        ModelTestVO chat = service.test("CHAT");
        assertFalse(chat.ok());
        assertEquals("未配置 DeepSeek API Key", chat.message());

        ModelTestVO devEmbed = service.test("embedding");
        assertTrue(devEmbed.ok());
        assertTrue(devEmbed.message().contains("dev"));

        ModelTestVO rerank = service.test("RERANK");
        assertFalse(rerank.ok());
        assertEquals("Rerank 当前未启用", rerank.message());

        ModelTestVO unknown = service.test("OTHER");
        assertFalse(unknown.ok());
        assertEquals("不支持的测试类型", unknown.message());
        assertEquals(0, unknown.latencyMs());
    }

    @Test
    void testReportsMissingHttpKeysAndMapsExceptions() {
        when(modelSettingsService.current()).thenReturn(
                config("chat-key", "http", "", true, ""));
        assertFalse(service.test("EMBEDDING").ok());
        assertEquals("未配置 Embedding API Key", service.test("EMBEDDING").message());
        assertFalse(service.test("RERANK").ok());
        assertEquals("未配置 Rerank API Key", service.test("RERANK").message());

        ModelConfig invalidUrl = new ModelConfig(
                new ModelConfig.Chat("bad url", "chat-key", "deepseek-chat",
                        1600, 0.25, BigDecimal.ONE, BigDecimal.ONE),
                new ModelConfig.Embedding("dev", "https://embed.example/v1", "",
                        "bge-m3", 1024, 16),
                new ModelConfig.Rerank(false, "", "", ""));
        when(modelSettingsService.current()).thenReturn(invalidUrl);
        ModelTestVO failed = service.test("CHAT");
        assertFalse(failed.ok());
        assertTrue(failed.message().startsWith("测试失败："));
    }

    private static ModelConfig config(String chatKey, String embeddingProvider,
            String embeddingKey, boolean rerankEnabled, String rerankKey) {
        return new ModelConfig(
                new ModelConfig.Chat(
                        "https://api.deepseek.com/v1", chatKey, "deepseek-chat",
                        1600, 0.25, new BigDecimal("2.0"), new BigDecimal("8.0")),
                new ModelConfig.Embedding(
                        embeddingProvider, "https://embed.example/v1", embeddingKey,
                        "bge-m3", 1024, 16),
                new ModelConfig.Rerank(
                        rerankEnabled, "https://rerank.example/v1", rerankKey, "rerank-model")
        );
    }

    private static SystemSettings system() {
        return new SystemSettings(
                true, 1000L, new BigDecimal("5.00"), 5000L, new BigDecimal("30.00"),
                0.8, 10, 0L, 700, 100, 8, true, true, true, false, "",
                false, "");
    }
}
