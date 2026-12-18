package com.shiye.user.common.ai.vector;

import com.shiye.user.common.ai.vector.VectorStoreException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.connection.RedisServerCommands;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisChunkVectorStoreTest {

    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final RediSearchVectorIndex searchIndex = mock(RediSearchVectorIndex.class);
    @SuppressWarnings("unchecked")
    private final HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
    private final SetOperations<String, String> setOps = mock(SetOperations.class);
    private final RedisConnectionFactory connectionFactory = mock(RedisConnectionFactory.class);
    private final RedisConnection connection = mock(RedisConnection.class);
    private final RedisServerCommands serverCommands = mock(RedisServerCommands.class);
    private final RedisChunkVectorStore store = new RedisChunkVectorStore(redisTemplate, searchIndex);

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
    }

    private byte[] binary(float... values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * Float.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        for (float value : values) {
            buffer.putFloat(value);
        }
        return buffer.array();
    }

    private void stubExecuteCallback() {
        doAnswer(invocation -> {
            RedisCallback<?> callback = invocation.getArgument(0);
            callback.doInRedis(connection);
            return null;
        }).when(redisTemplate).execute(any(RedisCallback.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void upsertWritesHashFieldsUserSetAndOptionalVectorBin() {
        when(searchIndex.isEnabled()).thenReturn(false);
        float[] vector = new float[] { 1.5f, -2f };

        store.upsert(7L, 10L, 100L, "embed-model", "hello", 3, 8, vector);

        ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
        verify(hashOps).putAll(eq("kb:chunk:100"), captor.capture());
        Map<String, String> fields = captor.getValue();
        assertEquals("7", fields.get("user_id"));
        assertEquals("10", fields.get("article_id"));
        assertEquals("100", fields.get("chunk_id"));
        assertEquals("embed-model", fields.get("embedding_model"));
        assertEquals("hello", fields.get("content"));
        assertEquals("3", fields.get("char_start"));
        assertEquals("8", fields.get("char_end"));
        assertEquals(Base64.getEncoder().encodeToString(binary(1.5f, -2f)),
                fields.get("vector"));
        verify(setOps).add("kb:user:7:chunks", "100");
        verify(redisTemplate, never()).execute(any(RedisCallback.class));
    }

    @Test
    void upsertWritesVectorBinWhenSearchIndexEnabled() {
        when(searchIndex.isEnabled()).thenReturn(true);
        stubExecuteCallback();
        float[] vector = new float[] { 0.5f, 0.25f };

        store.upsert(7L, 10L, 100L, "embed-model", "hello", 0, 5, vector);

        verify(connection).hSet(
                eq("kb:chunk:100".getBytes(StandardCharsets.UTF_8)),
                eq("vector_bin".getBytes(StandardCharsets.UTF_8)),
                argThat(value -> Arrays.equals(value, binary(0.5f, 0.25f))));
        verify(setOps).add("kb:user:7:chunks", "100");
    }

    @Test
    void upsertWrapsRedisFailures() {
        doThrow(new RuntimeException("down")).when(hashOps).putAll(eq("kb:chunk:100"), any());

        assertThrows(VectorStoreException.class,
                () -> store.upsert(7L, 10L, 100L, "m", "c", 0, 1, new float[] { 1f }));
        verify(setOps, never()).add(any(), any());
    }

    @Test
    void deleteRemovesChunkAndUserSetAndSwallowsFailures() {
        store.delete(7L, 100L);
        verify(redisTemplate).delete("kb:chunk:100");
        verify(setOps).remove("kb:user:7:chunks", "100");

        doThrow(new RuntimeException("down")).when(redisTemplate).delete("kb:chunk:101");
        assertDoesNotThrow(() -> store.delete(7L, 101L));
    }

    @Test
    void addToTeamWritesTeamFieldsAndEnsuresVectorBinBranches() {
        when(searchIndex.isEnabled()).thenReturn(true);
        when(searchIndex.dimension()).thenReturn(2);
        stubExecuteCallback();
        when(hashOps.hasKey("kb:chunk:101", "vector_bin")).thenReturn(true);
        when(hashOps.hasKey("kb:chunk:102", "vector_bin")).thenReturn(false);
        when(hashOps.get("kb:chunk:102", "vector")).thenReturn(
                Base64.getEncoder().encodeToString(binary(1f, 2f)));
        when(hashOps.hasKey("kb:chunk:103", "vector_bin")).thenReturn(false);
        when(hashOps.get("kb:chunk:103", "vector")).thenReturn(null);
        when(hashOps.hasKey("kb:chunk:104", "vector_bin")).thenReturn(false);
        when(hashOps.get("kb:chunk:104", "vector")).thenReturn("not-base64!!");
        when(hashOps.hasKey("kb:chunk:105", "vector_bin")).thenReturn(false);
        when(hashOps.get("kb:chunk:105", "vector")).thenReturn(
                Base64.getEncoder().encodeToString(binary(1f)));

        for (long chunkId = 101; chunkId <= 105; chunkId++) {
            store.addToTeam(9L, chunkId);
            verify(hashOps).put("kb:chunk:" + chunkId, "team_id", "9");
            verify(setOps).add("kb:team:9:chunks", String.valueOf(chunkId));
        }

        verify(connection, times(1)).hSet(
                eq("kb:chunk:102".getBytes(StandardCharsets.UTF_8)),
                eq("vector_bin".getBytes(StandardCharsets.UTF_8)),
                argThat(value -> Arrays.equals(value, binary(1f, 2f))));
    }

    @Test
    void addToTeamSkipsVectorBinWhenIndexDisabledAndWrapsRedisErrors() {
        when(searchIndex.isEnabled()).thenReturn(false);

        store.addToTeam(9L, 100L);

        verify(hashOps).put("kb:chunk:100", "team_id", "9");
        verify(hashOps, never()).hasKey(eq("kb:chunk:100"), eq("vector_bin"));
        verify(setOps).add("kb:team:9:chunks", "100");

        doThrow(new RuntimeException("down")).when(hashOps)
                .put("kb:chunk:101", "team_id", "9");
        assertThrows(VectorStoreException.class, () -> store.addToTeam(9L, 101L));
    }

    @Test
    void clearTeamRemovesTeamFieldFromAllChunksAndDeletesSet() {
        when(setOps.members("kb:team:9:chunks"))
                .thenReturn(new LinkedHashSet<>(List.of("100", "101")));

        store.clearTeam(9L);

        verify(hashOps).delete("kb:chunk:100", "team_id");
        verify(hashOps).delete("kb:chunk:101", "team_id");
        verify(redisTemplate).delete("kb:team:9:chunks");

        when(setOps.members("kb:team:10:chunks")).thenReturn(null);
        store.clearTeam(10L);
        verify(redisTemplate).delete("kb:team:10:chunks");

        when(setOps.members("kb:team:11:chunks")).thenThrow(new RuntimeException("down"));
        assertDoesNotThrow(() -> store.clearTeam(11L));
    }

    @Test
    void clearUserRemovesTeamMembershipsAndChunkKeys() {
        when(setOps.members("kb:user:7:chunks")).thenReturn(new LinkedHashSet<>(
                List.of("100", "bad-id", "101", "102")));
        when(hashOps.get("kb:chunk:100", "team_id")).thenReturn("9");
        when(hashOps.get("kb:chunk:101", "team_id")).thenReturn("bad-team");
        when(hashOps.get("kb:chunk:102", "team_id")).thenReturn(null);

        store.clearUser(7L);

        verify(setOps).remove("kb:team:9:chunks", "100");
        verify(setOps, never()).remove(eq("kb:team:10:chunks"), any());
        verify(redisTemplate).delete("kb:chunk:100");
        verify(redisTemplate).delete("kb:chunk:101");
        verify(redisTemplate).delete("kb:chunk:102");
        verify(redisTemplate).delete("kb:user:7:chunks");

        when(setOps.members("kb:user:8:chunks")).thenReturn(null);
        store.clearUser(8L);
        verify(redisTemplate).delete("kb:user:8:chunks");

        when(setOps.members("kb:user:9:chunks")).thenThrow(new RuntimeException("down"));
        assertDoesNotThrow(() -> store.clearUser(9L));
    }

    @Test
    void removeFromTeamClearsHashAndTeamSetAndSwallowsFailures() {
        store.removeFromTeam(9L, 100L);
        verify(hashOps).delete("kb:chunk:100", "team_id");
        verify(setOps).remove("kb:team:9:chunks", "100");

        doThrow(new RuntimeException("down")).when(setOps).remove("kb:team:9:chunks", "101");
        assertDoesNotThrow(() -> store.removeFromTeam(9L, 101L));
    }

    @Test
    void persistRunsBgSaveAndClosesConnection() {
        when(redisTemplate.getConnectionFactory()).thenReturn(connectionFactory);
        when(connectionFactory.getConnection()).thenReturn(connection);
        when(connection.serverCommands()).thenReturn(serverCommands);

        store.persist();

        verify(serverCommands).bgSave();
        verify(connection).close();

        when(redisTemplate.getConnectionFactory()).thenThrow(new RuntimeException("down"));
        assertDoesNotThrow(store::persist);
    }
}
