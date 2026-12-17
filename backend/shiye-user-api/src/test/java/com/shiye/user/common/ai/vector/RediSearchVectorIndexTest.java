package com.shiye.user.common.ai.vector;

import io.lettuce.core.RedisFuture;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.protocol.CommandArgs;
import io.lettuce.core.protocol.ProtocolKeyword;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RediSearchVectorIndexTest {

    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final RedisConnectionFactory connectionFactory = mock(RedisConnectionFactory.class);
    private final RedisConnection connection = mock(RedisConnection.class);
    @SuppressWarnings({"rawtypes", "unchecked"})
    private final RedisAsyncCommands commands = mock(RedisAsyncCommands.class);
    private final ValueOperations<String, String> valueOps = mock(ValueOperations.class);
    @SuppressWarnings("unchecked")
    private final HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
    private final SetOperations<String, String> setOps = mock(SetOperations.class);

    private RediSearchVectorIndex index() {
        return new RediSearchVectorIndex(redisTemplate, "redisearch", 2);
    }

    private void stubEnabledIndex(Object infoResult) throws Exception {
        when(redisTemplate.getConnectionFactory()).thenReturn(connectionFactory);
        when(connectionFactory.getConnection()).thenReturn(connection);
        when(connection.getNativeConnection()).thenReturn(commands);
        stubCommands(infoResult, null, null, null);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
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

    private void stubCommands(Object infoResult, Throwable infoError,
                              Object createResult, Throwable createError) throws Exception {
        RedisFuture<Object> infoFuture = future(infoResult, infoError);
        RedisFuture<Object> createFuture = future(createResult, createError);
        RedisFuture<Object> doneFuture = future(null, null);
        doAnswer(invocation -> {
            ProtocolKeyword type = invocation.getArgument(0);
            if (type == RediSearchVectorIndex.Ft.FT_INFO) {
                return infoFuture;
            }
            if (type == RediSearchVectorIndex.Ft.FT_DROPINDEX) {
                return doneFuture;
            }
            return createFuture;
        }).when(commands).dispatch(any(ProtocolKeyword.class), any(), any(CommandArgs.class));
    }

    private List<Object> infoReply(int dim, boolean includeTeam) {
        Map<String, Object> userId = new LinkedHashMap<>();
        userId.put("identifier", "user_id");
        userId.put("type", "TAG");
        Map<String, Object> teamId = new LinkedHashMap<>();
        teamId.put("identifier", "team_id");
        teamId.put("type", "TAG");
        Map<String, Object> articleId = new LinkedHashMap<>();
        articleId.put("identifier", "article_id");
        articleId.put("type", "TAG");
        Map<String, Object> chunkId = new LinkedHashMap<>();
        chunkId.put("identifier", "chunk_id");
        chunkId.put("type", "NUMERIC");
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("identifier", "embedding_model");
        model.put("type", "TAG");
        Map<String, Object> vector = new LinkedHashMap<>();
        vector.put("identifier", "vector_bin");
        vector.put("type", "VECTOR");
        vector.put("dim", dim);
        List<Object> attributes = new ArrayList<>(List.of(userId, articleId, chunkId, model, vector));
        if (includeTeam) {
            attributes.add(1, teamId);
        }
        return List.of("attributes", attributes);
    }

    private String base64Bytes(int size) {
        byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++) {
            bytes[i] = (byte) (i + 1);
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Test
    void staticHelpersAndIndexInfoParsing() {
        RediSearchVectorIndex hash = new RediSearchVectorIndex(redisTemplate, "hash", 0);
        assertFalse(hash.isRedisearchEnabled());
        assertFalse(hash.isEnabled());
        assertEquals(1, hash.dimension());
        assertEquals(1024, new RediSearchVectorIndex(redisTemplate, "redisearch", 1024).dimension());

        Map<String, Object> fromList = RediSearchVectorIndex.toMap(
                java.util.Arrays.asList("a", 1, "b", null, "dangling"));
        assertEquals(1, fromList.get("a"));
        assertNull(fromList.get("b"));
        Map<String, Object> fromMap = RediSearchVectorIndex.toMap(Map.of("k", "v"));
        assertEquals("v", fromMap.get("k"));
        assertTrue(RediSearchVectorIndex.toMap("other").isEmpty());

        assertEquals("abc", RediSearchVectorIndex.string("abc".getBytes(StandardCharsets.UTF_8)));
        assertNull(RediSearchVectorIndex.string((Object) null));
        assertEquals(12L, RediSearchVectorIndex.longValue("12"));
        assertNull(RediSearchVectorIndex.longValue(" "));
        assertNull(RediSearchVectorIndex.longValue("bad"));

        RediSearchVectorIndex.IndexInfo info =
                new RediSearchVectorIndex.IndexInfo(Set.of(
                        "user_id", "team_id", "article_id", "chunk_id",
                        "embedding_model", "vector_bin"), 2);
        assertTrue(info.valid(2));
        assertFalse(info.valid(3));
        assertFalse(new RediSearchVectorIndex.IndexInfo(Set.of("user_id"), 2).valid(2));
        assertFalse(new RediSearchVectorIndex.IndexInfo(info.fields(), null).valid(2));
    }

    @Test
    void backfillFlagsHandleValuesAndRedisFailures() {
        RediSearchVectorIndex index = index();
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("shiye:vector:backfill:done")).thenReturn("2", "1");
        assertTrue(index.isBackfillComplete());
        assertFalse(index.isBackfillComplete());

        index.markBackfillComplete();
        verify(valueOps).set("shiye:vector:backfill:done", "2");

        when(valueOps.get("shiye:vector:backfill:done"))
                .thenThrow(new RuntimeException("redis down"));
        assertFalse(index.isBackfillComplete());
        doThrow(new RuntimeException("write down"))
                .when(valueOps).set(eq("shiye:vector:backfill:done"), anyString());
        assertDoesNotThrow(index::markBackfillComplete);

        when(valueOps.get("shiye:vector:teams:backfill:done")).thenReturn("1");
        assertTrue(index.isTeamBackfillComplete());
        index.markTeamBackfillComplete();
        verify(valueOps).set("shiye:vector:teams:backfill:done", "1");

        when(valueOps.get("shiye:vector:teams:backfill:done"))
                .thenThrow(new RuntimeException("read down"));
        assertFalse(index.isTeamBackfillComplete());
        doThrow(new RuntimeException("write down"))
                .when(valueOps).set(eq("shiye:vector:teams:backfill:done"), anyString());
        assertDoesNotThrow(index::markTeamBackfillComplete);
    }

    @Test
    void isEnabledReusesValidIndexAndCachesConnection() throws Exception {
        RediSearchVectorIndex index = index();
        stubEnabledIndex(infoReply(2, true));

        assertTrue(index.isEnabled());
        assertTrue(index.isEnabled());

        verify(connectionFactory, times(1)).getConnection();
        verify(connection, times(1)).close();
        verify(commands, never()).dispatch(eq(RediSearchVectorIndex.Ft.FT_CREATE), any(), any());
    }

    @Test
    void isEnabledCreatesMissingOrMismatchedIndex() throws Exception {
        RediSearchVectorIndex missing = index();
        stubEnabledIndex(infoReply(2, true));
        stubCommands(null, new ExecutionException("Unknown Index name", new RuntimeException()),
                null, null);
        when(redisTemplate.getConnectionFactory()).thenReturn(connectionFactory);
        when(connectionFactory.getConnection()).thenReturn(connection);
        when(connection.getNativeConnection()).thenReturn(commands);

        assertTrue(missing.isEnabled());
        verify(commands).dispatch(eq(RediSearchVectorIndex.Ft.FT_CREATE), any(), any());
        verify(commands, never()).dispatch(eq(RediSearchVectorIndex.Ft.FT_DROPINDEX), any(), any());

        RediSearchVectorIndex mismatched = index();
        stubEnabledIndex(infoReply(3, true));
        assertTrue(mismatched.isEnabled());
        verify(commands).dispatch(eq(RediSearchVectorIndex.Ft.FT_DROPINDEX), any(), any());
        verify(commands, times(2)).dispatch(eq(RediSearchVectorIndex.Ft.FT_CREATE), any(), any());
    }

    @Test
    void isEnabledToleratesExistingIndexAndConnectionFailure() throws Exception {
        RediSearchVectorIndex existing = index();
        stubEnabledIndex(infoReply(2, true));
        stubCommands(null, new ExecutionException("Unknown Index", new RuntimeException()),
                null, new ExecutionException("already exists", new RuntimeException()));
        when(redisTemplate.getConnectionFactory()).thenReturn(connectionFactory);
        when(connectionFactory.getConnection()).thenReturn(connection);
        when(connection.getNativeConnection()).thenReturn(commands);
        assertTrue(existing.isEnabled());

        RediSearchVectorIndex failing = index();
        RedisConnectionFactory failingFactory = mock(RedisConnectionFactory.class);
        when(redisTemplate.getConnectionFactory()).thenReturn(failingFactory);
        when(failingFactory.getConnection()).thenThrow(new RuntimeException("redis down"));
        assertFalse(failing.isEnabled());
        assertFalse(failing.isEnabled());
        verify(failingFactory, times(1)).getConnection();
        failing.markUnavailable();
        assertFalse(failing.isEnabled());
        verify(failingFactory, times(1)).getConnection();
    }

    @Test
    void backfillExistingVectorsCopiesValidVectorsAndCountsInvalid() throws Exception {
        RediSearchVectorIndex index = index();
        stubEnabledIndex(infoReply(2, true));
        Cursor<String> cursor = mockCursor(
                "kb:chunk:1", "kb:chunk:2", "kb:chunk:3", "kb:chunk:4");
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(hashOps.hasKey("kb:chunk:1", "vector_bin")).thenReturn(true);
        when(hashOps.hasKey("kb:chunk:2", "vector_bin")).thenReturn(false);
        when(hashOps.hasKey("kb:chunk:3", "vector_bin")).thenReturn(false);
        when(hashOps.hasKey("kb:chunk:4", "vector_bin")).thenReturn(false);
        when(hashOps.get("kb:chunk:2", "vector")).thenReturn(null);
        when(hashOps.get("kb:chunk:3", "vector")).thenReturn(base64Bytes(8));
        when(hashOps.get("kb:chunk:4", "vector")).thenReturn(base64Bytes(4));
        doAnswer(invocation -> {
            RedisCallback<?> callback = invocation.getArgument(0);
            callback.doInRedis(connection);
            return null;
        }).when(redisTemplate).execute(any(RedisCallback.class));

        int migrated = index.backfillExistingVectors();

        assertEquals(1, migrated);
        verify(connection, times(1)).hSet(any(byte[].class), any(byte[].class), any(byte[].class));
        verify(cursor).close();
        verify(valueOps, never()).set(eq("shiye:vector:backfill:done"), anyString());
    }

    @Test
    void backfillExistingVectorsMarksCompleteWhenNoFailuresAndHandlesScanError() throws Exception {
        RediSearchVectorIndex index = index();
        stubEnabledIndex(infoReply(2, true));
        Cursor<String> cursor = mockCursor("kb:chunk:3");
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(hashOps.hasKey("kb:chunk:3", "vector_bin")).thenReturn(false);
        when(hashOps.get("kb:chunk:3", "vector")).thenReturn(base64Bytes(8));
        doAnswer(invocation -> {
            RedisCallback<?> callback = invocation.getArgument(0);
            callback.doInRedis(connection);
            return null;
        }).when(redisTemplate).execute(any(RedisCallback.class));

        int migrated = index.backfillExistingVectors();

        assertEquals(1, migrated);
        verify(connection, times(1)).hSet(any(byte[].class), any(byte[].class), any(byte[].class));
        verify(valueOps).set("shiye:vector:backfill:done", "2");

        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenThrow(new RuntimeException("scan down"));
        assertEquals(0, index.backfillExistingVectors());
    }

    @Test
    void backfillTeamMembershipsLinksChunksAndMarksComplete() throws Exception {
        RediSearchVectorIndex index = index();
        stubEnabledIndex(infoReply(2, true));
        Cursor<String> cursor = mockCursor(
                "kb:team:9:chunks", "bad-key", "kb:team:x:chunks", "kb:team:10:chunks");
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(setOps.members("kb:team:9:chunks")).thenReturn(Set.of("100", "101"));
        when(setOps.members("kb:team:10:chunks")).thenReturn(null);
        when(hashOps.hasKey("kb:chunk:100", "vector_bin")).thenReturn(true);
        when(hashOps.hasKey("kb:chunk:101", "vector_bin")).thenReturn(false);
        when(hashOps.get("kb:chunk:101", "vector")).thenReturn(base64Bytes(8));
        doAnswer(invocation -> {
            RedisCallback<?> callback = invocation.getArgument(0);
            callback.doInRedis(connection);
            return null;
        }).when(redisTemplate).execute(any(RedisCallback.class));

        int linked = index.backfillTeamMemberships();

        assertEquals(2, linked);
        verify(hashOps).put("kb:chunk:100", "team_id", "9");
        verify(hashOps).put("kb:chunk:101", "team_id", "9");
        verify(connection, times(1)).hSet(any(byte[].class), any(byte[].class), any(byte[].class));
        verify(valueOps).set("shiye:vector:teams:backfill:done", "1");
        verify(cursor).close();
    }

    @Test
    void backfillTeamMembershipsCountsFailuresAndHandlesScanError() throws Exception {
        RediSearchVectorIndex index = index();
        stubEnabledIndex(infoReply(2, true));
        Cursor<String> cursor = mockCursor("kb:team:9:chunks");
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(setOps.members("kb:team:9:chunks")).thenReturn(Set.of("100", "101", "102"));
        doAnswer(invocation -> {
            throw new RuntimeException("put failed");
        }).when(hashOps).put(eq("kb:chunk:100"), eq("team_id"), any());
        when(hashOps.hasKey("kb:chunk:101", "vector_bin")).thenReturn(false);
        when(hashOps.get("kb:chunk:101", "vector")).thenReturn("bad-base64!!");
        when(hashOps.hasKey("kb:chunk:102", "vector_bin")).thenReturn(false);
        when(hashOps.get("kb:chunk:102", "vector")).thenReturn(null);

        int linked = index.backfillTeamMemberships();

        assertEquals(2, linked);
        verify(valueOps, never()).set(eq("shiye:vector:teams:backfill:done"), anyString());

        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenThrow(new RuntimeException("scan down"));
        assertEquals(0, index.backfillTeamMemberships());
    }

    private Cursor<String> mockCursor(String... keys) {
        @SuppressWarnings("unchecked")
        Cursor<String> cursor = mock(Cursor.class);
        Boolean[] hasNext = new Boolean[keys.length + 1];
        for (int i = 0; i < keys.length; i++) {
            hasNext[i] = true;
        }
        hasNext[keys.length] = false;
        when(cursor.hasNext()).thenReturn(hasNext[0], java.util.Arrays.copyOfRange(hasNext, 1, hasNext.length));
        String[] next = keys;
        when(cursor.next()).thenReturn(next[0],
                java.util.Arrays.copyOfRange(next, 1, next.length));
        return cursor;
    }
}
