package com.shiye.user.common.ai.vector;

import io.lettuce.core.RedisFuture;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.protocol.CommandArgs;
import io.lettuce.core.protocol.ProtocolKeyword;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RediSearchVectorSearcherCoverageTest {

    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final RediSearchVectorIndex index = mock(RediSearchVectorIndex.class);
    private final RedisConnectionFactory connectionFactory = mock(RedisConnectionFactory.class);
    private final RedisConnection connection = mock(RedisConnection.class);

    private byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @SuppressWarnings("unchecked")
    private RedisFuture<Object> future(Object result, Throwable error) throws Exception {
        RedisFuture<Object> future = mock(RedisFuture.class);
        if (error != null) {
            when(future.get()).thenThrow(error);
        } else {
            when(future.get()).thenReturn(result);
        }
        return future;
    }

    @SuppressWarnings("unchecked")
    private void stubSearch(RedisFuture<Object> future) {
        RedisAsyncCommands<byte[], byte[]> commands = mock(RedisAsyncCommands.class);
        when(redisTemplate.getConnectionFactory()).thenReturn(connectionFactory);
        when(connectionFactory.getConnection()).thenReturn(connection);
        when(connection.getNativeConnection()).thenReturn(commands);
        doAnswer(invocation -> future).when(commands).dispatch(
                any(ProtocolKeyword.class), any(), any(CommandArgs.class));
    }

    @Test
    void reportsEnabledConfiguredAndAuthoritativeStates() {
        RediSearchVectorSearcher searcher =
                new RediSearchVectorSearcher(redisTemplate, index, null);

        when(index.isEnabled()).thenReturn(false, true, true, true, true, true);
        when(index.isRedisearchEnabled()).thenReturn(true);
        when(index.isBackfillComplete()).thenReturn(false, true, true);
        when(index.isTeamBackfillComplete()).thenReturn(false, true);

        assertFalse(searcher.isEnabled());
        assertTrue(searcher.isConfigured());

        assertFalse(searcher.isAuthoritative());
        assertTrue(searcher.isAuthoritative());
        assertFalse(searcher.isAuthoritative(9L));
        assertTrue(searcher.isAuthoritative(9L));
    }

    @Test
    void recordsFallbackMetricsWithUnknownReasonAndToleratesNullRegistry() {
        new RediSearchVectorSearcher(redisTemplate, index, null).recordFallback("ignored");

        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        RediSearchVectorSearcher searcher =
                new RediSearchVectorSearcher(redisTemplate, index, registry);

        searcher.recordFallback(null);
        searcher.recordFallback("knn_error");

        assertEquals(1.0, registry.find("shiye.vector.hnsw.fallback")
                .tag("reason", "unknown").counter().count());
        assertEquals(1.0, registry.find("shiye.vector.hnsw.fallback")
                .tag("reason", "knn_error").counter().count());
        assertEquals("", RediSearchVectorSearcher.escapeTag(null));
        assertEquals("", RediSearchVectorSearcher.escapeTag("   "));
    }

    @Test
    void searchReturnsEmptyForDisabledNullVectorNonPositiveTopKAndLargeFilter() {
        RediSearchVectorSearcher searcher =
                new RediSearchVectorSearcher(redisTemplate, index, new SimpleMeterRegistry());
        Set<Long> largeFilter = new LinkedHashSet<>();
        for (long i = 1; i <= 201; i++) {
            largeFilter.add(i);
        }

        when(index.isEnabled()).thenReturn(false, true, true, true, true);
        assertTrue(searcher.search(5L, null, null, "model", new float[] { 1f }, 10).isEmpty());
        assertTrue(searcher.search(5L, null, null, "model", null, 10).isEmpty());
        assertTrue(searcher.search(5L, null, null, "model", new float[] { 1f }, 0).isEmpty());
        assertTrue(searcher.search(5L, null, null, "model", new float[] { 1f }, -1).isEmpty());
        assertTrue(searcher.search(5L, null, largeFilter, "model",
                new float[] { 1f }, 10).isEmpty());
        verify(redisTemplate, never()).getConnectionFactory();
    }

    @Test
    void searchParsesHitsAndClosesConnection() throws Exception {
        List<Object> attrs = List.of(
                bytes("score"), bytes("0.25"),
                bytes("article_id"), bytes("3"),
                bytes("chunk_id"), bytes("7"),
                bytes("content"), bytes("hello"),
                bytes("char_start"), bytes("10"),
                bytes("char_end"), bytes("20"));
        List<Object> entry = List.of(
                bytes("id"), bytes("kb:chunk:7"),
                bytes("extra_attributes"), attrs);
        Object reply = List.of(bytes("results"), List.of(entry));
        stubSearch(future(reply, null));
        when(index.isEnabled()).thenReturn(true);

        RediSearchVectorSearcher searcher =
                new RediSearchVectorSearcher(redisTemplate, index, new SimpleMeterRegistry());
        List<VectorSearchHit> hits = searcher.search(5L, null, null, "model",
                new float[] { 1f, 0f }, 10);

        assertEquals(1, hits.size());
        assertEquals(3, hits.get(0).articleId());
        assertEquals(7, hits.get(0).chunkId());
        assertEquals("hello", hits.get(0).content());
        assertEquals(0.75, hits.get(0).score(), 0.0001);
        verify(connection).close();
    }

    @Test
    void searchMarksIndexUnavailableAndRecordsFallbackWhenKnnFails() throws Exception {
        stubSearch(future(null, new ExecutionException(new RuntimeException("knn down"))));
        when(index.isEnabled()).thenReturn(true);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        RediSearchVectorSearcher searcher =
                new RediSearchVectorSearcher(redisTemplate, index, registry);

        assertTrue(searcher.search(5L, 9L, Set.of(1L), "model",
                new float[] { 1f }, 300).isEmpty());

        verify(index).markUnavailable();
        assertEquals(1.0, registry.find("shiye.vector.hnsw.fallback")
                .tag("reason", "knn_error").counter().count());
        verify(connection).close();
    }

    @Test
    void searchHandlesConnectionFailure() {
        when(index.isEnabled()).thenReturn(true);
        when(redisTemplate.getConnectionFactory()).thenReturn(connectionFactory);
        when(connectionFactory.getConnection()).thenThrow(new RuntimeException("redis down"));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        RediSearchVectorSearcher searcher =
                new RediSearchVectorSearcher(redisTemplate, index, registry);

        assertTrue(searcher.search(5L, null, null, "model",
                new float[] { 1f }, 10).isEmpty());

        verify(index).markUnavailable();
        assertEquals(1.0, registry.find("shiye.vector.hnsw.fallback")
                .tag("reason", "knn_error").counter().count());
        verify(connection, never()).close();
    }

    @Test
    void parseSupportsMapReplyLegacyReplyAndFallbackChunkId() {
        RediSearchVectorSearcher searcher =
                new RediSearchVectorSearcher(null, null, new SimpleMeterRegistry());

        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("article_id", 4);
        attrs.put("chunk_id", 9);
        attrs.put("content", "map-content");
        attrs.put("score", 0.3);
        attrs.put("char_start", 1);
        attrs.put("char_end", 2);
        Map<String, Object> entry = Map.of("id", "kb:chunk:9", "extra_attributes", attrs);
        Map<String, Object> reply = Map.of("results", List.of(entry));

        List<VectorSearchHit> mapHits = searcher.parse(reply);

        assertEquals(1, mapHits.size());
        assertEquals(4, mapHits.get(0).articleId());
        assertEquals(9, mapHits.get(0).chunkId());
        assertEquals("map-content", mapHits.get(0).content());
        assertEquals(0.7, mapHits.get(0).score(), 0.0001);
        assertEquals(1, mapHits.get(0).charStart());
        assertEquals(2, mapHits.get(0).charEnd());

        List<Object> fallbackEntries = new ArrayList<>();
        fallbackEntries.add(Map.of(
                "id", "kb:chunk:77",
                "extra_attributes", Arrays.asList(
                        null, "ignored",
                        bytes("content"), bytes("fallback"),
                        bytes("score"), bytes("0.2"))));
        fallbackEntries.add(Map.of(
                "id", "invalid-key",
                "extra_attributes", List.of(bytes("content"), bytes("skip"))));
        Map<String, Object> noKeyEntry = new LinkedHashMap<>();
        noKeyEntry.put("extra_attributes", List.of(bytes("content"), bytes("skip")));
        fallbackEntries.add(noKeyEntry);
        fallbackEntries.add(Map.of(
                "id", "kb:chunk:78",
                "extra_attributes", List.of(bytes("score"), bytes("-0.5"))));
        fallbackEntries.add(Map.of(
                "id", "kb:chunk:79",
                "extra_attributes", List.of(bytes("score"), bytes("not-number"))));
        Map<String, Object> fallbackReply = Map.of("results", fallbackEntries);

        List<VectorSearchHit> fallbackHits = searcher.parse(fallbackReply);

        assertEquals(3, fallbackHits.size());
        assertEquals(0, fallbackHits.get(0).articleId());
        assertEquals(77, fallbackHits.get(0).chunkId());
        assertEquals("fallback", fallbackHits.get(0).content());
        assertEquals(0.8, fallbackHits.get(0).score(), 0.0001);
        assertEquals(1.0, fallbackHits.get(1).score(), 0.0001);
        assertEquals(1.0, fallbackHits.get(2).score(), 0.0001);

        List<Object> legacyAttrs = List.of(
                bytes("article_id"), bytes("5"),
                bytes("chunk_id"), bytes("55"),
                bytes("content"), bytes("legacy"),
                bytes("score"), bytes("0.25"),
                bytes("char_start"), bytes("3"),
                bytes("char_end"), bytes("4"));
        List<Object> legacyReply = List.of(1L, bytes("kb:chunk:55"), legacyAttrs);

        List<VectorSearchHit> legacyHits = searcher.parse(legacyReply);

        assertEquals(1, legacyHits.size());
        assertEquals(5, legacyHits.get(0).articleId());
        assertEquals(55, legacyHits.get(0).chunkId());
        assertEquals("legacy", legacyHits.get(0).content());
        assertEquals(0.75, legacyHits.get(0).score(), 0.0001);
        assertEquals(3, legacyHits.get(0).charStart());
        assertEquals(4, legacyHits.get(0).charEnd());

        assertTrue(searcher.parse("not-a-list").isEmpty());
        assertTrue(searcher.parse(List.of(bytes("single"))).isEmpty());
        assertTrue(searcher.parse(null).isEmpty());
    }
}
