package com.shiye.user.common.ai.embedding;

import com.shiye.common.ai.ModelConfig;
import com.shiye.user.common.ai.config.RuntimeModelConfigService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmbeddingServiceTest {

    private final EmbeddingClient client = mock(EmbeddingClient.class);
    private final RuntimeModelConfigService modelConfig = mock(RuntimeModelConfigService.class);
    private final EmbeddingService service = new EmbeddingService(client, modelConfig);

    @Test
    void embedReturnsEmptyForNullAndEmptyInput() {
        assertTrue(service.embed(null).isEmpty());
        assertTrue(service.embed(List.of()).isEmpty());
        verify(client, never()).embed(anyList());
    }

    @Test
    void embedSplitsBatchesAndNormalizesVectors() {
        stubBatchSize(2);
        when(client.embed(anyList())).thenAnswer(invocation -> {
            List<String> batch = invocation.getArgument(0);
            List<float[]> result = new ArrayList<>();
            for (int i = 0; i < batch.size(); i++) {
                result.add(new float[]{3.0f, 4.0f});
            }
            return result;
        });

        List<float[]> vectors = service.embed(List.of("a", "b", "c", "d", "e"));

        assertEquals(5, vectors.size());
        for (float[] vector : vectors) {
            assertEquals(0.6f, vector[0], 0.0001f);
            assertEquals(0.8f, vector[1], 0.0001f);
        }
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> batches = ArgumentCaptor.forClass(List.class);
        verify(client, times(3)).embed(batches.capture());
        assertEquals(List.of(List.of("a", "b"), List.of("c", "d"), List.of("e")),
                batches.getAllValues());
    }

    @Test
    void embedRetriesTransientFailuresAndNormalizesResult() {
        stubBatchSize(2);
        when(client.embed(List.of("a")))
                .thenThrow(new EmbeddingException("E1", "temporary-1"))
                .thenThrow(new EmbeddingException("E2", "temporary-2"))
                .thenReturn(List.of(new float[]{0.0f, 5.0f}));

        List<float[]> vectors = service.embed(List.of("a"));

        assertEquals(1, vectors.size());
        assertEquals(0.0f, vectors.get(0)[0], 0.0001f);
        assertEquals(1.0f, vectors.get(0)[1], 0.0001f);
        verify(client, times(3)).embed(List.of("a"));
    }

    @Test
    void embedFailsAfterThreeAttempts() {
        stubBatchSize(2);
        when(client.embed(List.of("a")))
                .thenThrow(new EmbeddingException("E_DOWN", "down"));

        EmbeddingException ex = assertThrows(EmbeddingException.class,
                () -> service.embed(List.of("a")));

        assertEquals("E_DOWN", ex.getCode());
        verify(client, times(3)).embed(List.of("a"));
    }

    @Test
    void embedRetriesSizeMismatchAndZeroVectors() {
        stubBatchSize(2);
        when(client.embed(List.of("a"))).thenReturn(List.of());
        assertEquals("EMBEDDING_BAD_RESPONSE",
                assertThrows(EmbeddingException.class,
                        () -> service.embed(List.of("a"))).getCode());

        when(client.embed(List.of("b"))).thenReturn(List.of(new float[]{0.0f, 0.0f}));
        assertEquals("EMBEDDING_BAD_VECTOR",
                assertThrows(EmbeddingException.class,
                        () -> service.embed(List.of("b"))).getCode());

        verify(client, times(3)).embed(List.of("a"));
        verify(client, times(3)).embed(List.of("b"));
    }

    @Test
    void embedStopsRetryingWhenBackoffIsInterrupted() {
        stubBatchSize(2);
        when(client.embed(List.of("a"))).thenThrow(new EmbeddingException("E1", "temporary"));
        Thread.currentThread().interrupt();
        try {
            EmbeddingException ex = assertThrows(EmbeddingException.class,
                    () -> service.embed(List.of("a")));
            assertEquals("EMBEDDING_INTERRUPTED", ex.getCode());
            verify(client, times(1)).embed(List.of("a"));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void delegatesModelAndDimension() {
        when(client.model()).thenReturn("bge-m3");
        when(client.dimension()).thenReturn(1024);
        assertEquals("bge-m3", service.model());
        assertEquals(1024, service.dimension());
    }

    private void stubBatchSize(int batchSize) {
        when(modelConfig.embedding()).thenReturn(new ModelConfig.Embedding(
                "http", "http://127.0.0.1", "key", "bge-m3", 2, batchSize));
    }
}
