package com.shiye.admin.module.models.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.admin.module.models.mapper.AdminModelConfigMapper;
import com.shiye.common.ai.ModelConfig;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminModelSettingsServiceImplTest {

    private final AdminModelConfigMapper mapper = mock(AdminModelConfigMapper.class);
    private final AdminModelSettingsServiceImpl service = new AdminModelSettingsServiceImpl(
            mapper,
            new ObjectMapper(),
            "https://api.deepseek.com/v1",
            "env-chat-key",
            "deepseek-chat",
            1600,
            0.25,
            new BigDecimal("2.0"),
            new BigDecimal("8.0"),
            "http",
            "https://api.siliconflow.cn/v1",
            "env-embed-key",
            "BAAI/bge-m3",
            1024,
            16,
            true,
            "https://api.siliconflow.cn/v1",
            "env-rerank-key",
            "BAAI/bge-reranker-v2-m3"
    );

    @Test
    void currentFallsBackToEnvironmentDefaults() {
        when(mapper.findModelConfig()).thenReturn(null);

        ModelConfig config = service.current();

        assertEquals("deepseek-chat", config.chat().model());
        assertEquals("env-chat-key", config.chat().apiKey());
        assertEquals("BAAI/bge-m3", config.embedding().model());
        assertEquals(1024, config.embedding().dimension());
        assertTrue(config.rerank().enabled());
    }

    @Test
    void saveNormalizesAndPersistsConfig() {
        ModelConfig input = new ModelConfig(
                new ModelConfig.Chat("https://custom.example/v1", "", "custom-model",
                        800, 0.1, new BigDecimal("1.5"), new BigDecimal("3.5")),
                new ModelConfig.Embedding("http", "https://embed.example/v1", "embed-key",
                        "custom-embed", 768, 8),
                new ModelConfig.Rerank(false, "https://rerank.example/v1", "", "rerank-model")
        );

        ModelConfig saved = service.save(input, 9L);

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(mapper).upsertModelConfig(json.capture(), eq(9L));
        assertEquals("custom-model", saved.chat().model());
        assertEquals("https://custom.example/v1", saved.chat().baseUrl());
        assertTrue(json.getValue().contains("custom-model"));
        assertFalse(json.getValue().contains("env-chat-key"));
    }

    @Test
    void fromDatabaseIsFalseWhenQueryFails() {
        when(mapper.findModelConfig()).thenThrow(new RuntimeException("db down"));

        assertFalse(service.fromDatabase());
    }

    @Test
    void fromDatabaseIsTrueWhenRowExists() {
        when(mapper.findModelConfig()).thenReturn("{}");

        assertTrue(service.fromDatabase());
    }
}
