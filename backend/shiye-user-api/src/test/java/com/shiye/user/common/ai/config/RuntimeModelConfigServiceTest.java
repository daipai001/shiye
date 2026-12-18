package com.shiye.user.common.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.ai.ModelConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RuntimeModelConfigServiceTest {

    private ModelConfigMapper mapper;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        mapper = mock(ModelConfigMapper.class);
        objectMapper = new ObjectMapper();
    }

    private RuntimeModelConfigService newService(ModelConfigMapper targetMapper, long refreshMs) {
        return new RuntimeModelConfigService(
                targetMapper,
                objectMapper,
                "https://chat.default/v1",
                "chat-key",
                "chat-default",
                1600,
                0.25,
                new BigDecimal("2.0"),
                new BigDecimal("8.0"),
                "dev",
                "https://embed.default/v1",
                "embed-key",
                "embed-default",
                1024,
                16,
                false,
                "https://rerank.default/v1",
                "rerank-key",
                "rerank-default",
                refreshMs);
    }

    private void assertDefaultConfig(ModelConfig config) {
        assertEquals("https://chat.default/v1", config.chat().baseUrl());
        assertEquals("chat-key", config.chat().apiKey());
        assertEquals("chat-default", config.chat().model());
        assertEquals(1600, config.chat().maxTokens());
        assertEquals(0.25, config.chat().temperature(), 0.0001);
        assertEquals(new BigDecimal("2.0"), config.chat().inputPrice());
        assertEquals(new BigDecimal("8.0"), config.chat().outputPrice());
        assertEquals("dev", config.embedding().provider());
        assertEquals("https://embed.default/v1", config.embedding().baseUrl());
        assertEquals("embed-key", config.embedding().apiKey());
        assertEquals("embed-default", config.embedding().model());
        assertEquals(1024, config.embedding().dimension());
        assertEquals(16, config.embedding().batchSize());
        assertFalse(config.rerank().enabled());
        assertEquals("https://rerank.default/v1", config.rerank().baseUrl());
        assertEquals("rerank-key", config.rerank().apiKey());
        assertEquals("rerank-default", config.rerank().model());
    }

    @Test
    void currentLoadsNormalizedOverridesAndCachesResultWithinRefreshWindow() {
        String json = """
                {
                  "chat": {
                    "baseUrl": "  https://chat.custom/v1  ",
                    "apiKey": "  chat-secret  ",
                    "model": "   ",
                    "maxTokens": 16,
                    "temperature": 9.5,
                    "inputPrice": -0.5
                  },
                  "embedding": {
                    "provider": "ignored-provider",
                    "baseUrl": " ",
                    "apiKey": "   ",
                    "model": " embed-custom ",
                    "dimension": 99999,
                    "batchSize": 0
                  },
                  "rerank": {
                    "enabled": true,
                    "baseUrl": " https://rerank.custom/v1 ",
                    "apiKey": "   ",
                    "model": "   "
                  }
                }
                """;
        when(mapper.findModelConfig()).thenReturn(json);
        RuntimeModelConfigService service = newService(mapper, 60000L);

        ModelConfig config = service.current();

        assertEquals("https://chat.custom/v1", config.chat().baseUrl());
        assertEquals("chat-secret", config.chat().apiKey());
        assertEquals("chat-default", config.chat().model());
        assertEquals(64, config.chat().maxTokens());
        assertEquals(2.0, config.chat().temperature(), 0.0001);
        assertEquals(BigDecimal.ZERO, config.chat().inputPrice());
        assertEquals(new BigDecimal("8.0"), config.chat().outputPrice());
        assertEquals("dev", config.embedding().provider());
        assertEquals("https://embed.default/v1", config.embedding().baseUrl());
        assertEquals("", config.embedding().apiKey());
        assertEquals("embed-custom", config.embedding().model());
        assertEquals(4096, config.embedding().dimension());
        assertEquals(16, config.embedding().batchSize());
        assertTrue(config.rerank().enabled());
        assertEquals("https://rerank.custom/v1", config.rerank().baseUrl());
        assertEquals("", config.rerank().apiKey());
        assertEquals("rerank-default", config.rerank().model());

        assertSame(config, service.current());
        assertEquals(config.chat(), service.chat());
        assertEquals(config.embedding(), service.embedding());
        assertEquals(config.rerank(), service.rerank());
        verify(mapper, times(1)).findModelConfig();
    }

    @Test
    void currentReloadsConfigAfterRefreshWindowExpires() {
        when(mapper.findModelConfig())
                .thenReturn("{\"chat\":{\"model\":\"first-model\"}}")
                .thenReturn("{\"chat\":{\"model\":\"second-model\"}}");
        RuntimeModelConfigService service = newService(mapper, 5000L);

        ModelConfig first = service.current();
        assertEquals("first-model", first.chat().model());
        assertSame(first, service.current());

        ReflectionTestUtils.setField(service, "loadedAt",
                System.currentTimeMillis() - 10_000L);
        ModelConfig second = service.current();

        assertEquals("second-model", second.chat().model());
        assertNotSame(first, second);
        verify(mapper, times(2)).findModelConfig();
    }

    @Test
    void currentReturnsCachedConfigToConcurrentWaiterAfterRefresh() throws Exception {
        CountDownLatch loadStarted = new CountDownLatch(1);
        CountDownLatch releaseLoad = new CountDownLatch(1);
        String json = "{\"chat\":{\"model\":\"loaded-once\"}}";
        when(mapper.findModelConfig()).thenAnswer(invocation -> {
            loadStarted.countDown();
            if (!releaseLoad.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("load release timed out");
            }
            return json;
        });
        RuntimeModelConfigService service = newService(mapper, 60000L);
        AtomicReference<ModelConfig> firstResult = new AtomicReference<>();
        AtomicReference<ModelConfig> secondResult = new AtomicReference<>();
        AtomicReference<Throwable> firstFailure = new AtomicReference<>();
        AtomicReference<Throwable> secondFailure = new AtomicReference<>();
        Thread firstThread = new Thread(() -> {
            try {
                firstResult.set(service.current());
            } catch (Throwable ex) {
                firstFailure.set(ex);
            }
        }, "model-config-loader");
        Thread secondThread = new Thread(() -> {
            try {
                secondResult.set(service.current());
            } catch (Throwable ex) {
                secondFailure.set(ex);
            }
        }, "model-config-waiter");

        boolean waiterBlocked = false;
        try {
            firstThread.start();
            assertTrue(loadStarted.await(5, TimeUnit.SECONDS));
            secondThread.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                if (secondThread.getState() == Thread.State.BLOCKED) {
                    waiterBlocked = true;
                    break;
                }
                if (!secondThread.isAlive()) {
                    break;
                }
                Thread.sleep(5L);
            }
            releaseLoad.countDown();
            firstThread.join(5000L);
            secondThread.join(5000L);

            assertTrue(waiterBlocked);
            assertNull(firstFailure.get());
            assertNull(secondFailure.get());
            assertFalse(firstThread.isAlive());
            assertFalse(secondThread.isAlive());
            assertSame(firstResult.get(), secondResult.get());
            assertEquals("loaded-once", secondResult.get().chat().model());
            verify(mapper, times(1)).findModelConfig();
        } finally {
            releaseLoad.countDown();
            firstThread.join(5000L);
            secondThread.join(5000L);
        }
    }

    @Test
    void currentFallsBackToDefaultsForNullBlankMalformedConfigAndMapperFailure() {
        when(mapper.findModelConfig())
                .thenReturn(null)
                .thenReturn("   ")
                .thenReturn("{\"chat\":")
                .thenThrow(new RuntimeException("db down"));
        RuntimeModelConfigService service = newService(mapper, 60000L);

        ModelConfig defaults = service.current();
        assertDefaultConfig(defaults);
        for (int i = 0; i < 3; i++) {
            ReflectionTestUtils.setField(service, "loadedAt", 0L);
            assertSame(defaults, service.current());
        }
        verify(mapper, times(4)).findModelConfig();
    }

    @Test
    void loadNormalizesEmptyAndNullJsonObjectsToDefaultValues() {
        when(mapper.findModelConfig()).thenReturn("{}").thenReturn("null");
        RuntimeModelConfigService service = newService(mapper, 60000L);

        ModelConfig empty = service.current();
        assertDefaultConfig(empty);
        ReflectionTestUtils.setField(service, "loadedAt", 0L);
        ModelConfig nullConfig = service.current();

        assertDefaultConfig(nullConfig);
        assertEquals(empty, nullConfig);
        verify(mapper, times(2)).findModelConfig();
    }

    @Test
    void constructorDefaultsNullPricesToZeroAndClampsRefreshInterval() {
        RuntimeModelConfigService service = new RuntimeModelConfigService(
                mapper,
                objectMapper,
                "https://chat.default/v1",
                "chat-key",
                "chat-default",
                1600,
                0.25,
                null,
                null,
                "dev",
                "https://embed.default/v1",
                "embed-key",
                "embed-default",
                1024,
                16,
                false,
                "https://rerank.default/v1",
                "rerank-key",
                "rerank-default",
                500L);
        when(mapper.findModelConfig()).thenReturn("{}");

        ModelConfig config = service.current();

        assertEquals(1000L, ReflectionTestUtils.getField(service, "refreshMs"));
        assertEquals(BigDecimal.ZERO, config.chat().inputPrice());
        assertEquals(BigDecimal.ZERO, config.chat().outputPrice());
        verify(mapper).findModelConfig();
    }
}
