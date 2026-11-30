package com.shiye.user.common.ai.vector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本地 V1 向量存储：Redis Hash + 用户 chunk 集合。
 *
 * <p>本机 Redis 8 没有 RediSearch，因此先写 Hash 并维护 user 维度集合；
 * 查询阶段可在应用层做余弦检索。部署 Redis Stack 后可替换为 RediSearch HNSW 实现。</p>
 */
@Component
public class RedisChunkVectorStore implements ChunkVectorStore {

    private static final Logger log = LoggerFactory.getLogger(RedisChunkVectorStore.class);

    private final StringRedisTemplate redisTemplate;
    private final RediSearchVectorIndex searchIndex;

    public RedisChunkVectorStore(StringRedisTemplate redisTemplate,
                                 RediSearchVectorIndex searchIndex) {
        this.redisTemplate = redisTemplate;
        this.searchIndex = searchIndex;
    }

    @Override
    public void upsert(long userId, long articleId, long chunkId, String model,
                       String content, int charStart, int charEnd, float[] vector) {
        String key = chunkKey(chunkId);
        try {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("user_id", String.valueOf(userId));
            fields.put("article_id", String.valueOf(articleId));
            fields.put("chunk_id", String.valueOf(chunkId));
            fields.put("embedding_model", model);
            fields.put("content", content);
            fields.put("char_start", String.valueOf(charStart));
            fields.put("char_end", String.valueOf(charEnd));
            fields.put("vector", encode(vector));
            redisTemplate.opsForHash().putAll(key, fields);
            if (searchIndex.isEnabled()) {
                byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
                byte[] field = "vector_bin".getBytes(StandardCharsets.UTF_8);
                byte[] binary = binary(vector);
                redisTemplate.execute((RedisCallback<Object>) connection -> {
                    RedisConnection redis = connection;
                    redis.hSet(keyBytes, field, binary);
                    return null;
                });
            }
            redisTemplate.opsForSet().add(userChunksKey(userId), String.valueOf(chunkId));
        } catch (RuntimeException ex) {
            log.warn("write vector failed for chunk {}: {}", chunkId, ex.getMessage());
            throw new VectorStoreException("向量库写入失败", ex);
        }
    }

    @Override
    public void delete(long userId, long chunkId) {
        try {
            redisTemplate.delete(chunkKey(chunkId));
            redisTemplate.opsForSet().remove(userChunksKey(userId), String.valueOf(chunkId));
        } catch (RuntimeException ex) {
            log.warn("delete vector failed for chunk {}: {}", chunkId, ex.getMessage());
        }
    }

    @Override
    public void addToTeam(long teamId, long chunkId) {
        try {
            String key = chunkKey(chunkId);
            // HNSW 团队范围按 team_id TAG 过滤，必须在共享时写回 chunk hash。
            redisTemplate.opsForHash().put(key, "team_id", String.valueOf(teamId));
            if (searchIndex.isEnabled()) {
                ensureVectorBin(key);
            }
            redisTemplate.opsForSet().add(teamChunksKey(teamId), String.valueOf(chunkId));
        } catch (RuntimeException ex) {
            log.warn("add vector to team {} failed for chunk {}: {}",
                    teamId, chunkId, ex.getMessage());
            throw new VectorStoreException("团队向量索引写入失败", ex);
        }
    }

    @Override
    public void clearTeam(long teamId) {
        try {
            String teamKey = teamChunksKey(teamId);
            var chunkIds = redisTemplate.opsForSet().members(teamKey);
            if (chunkIds != null) {
                for (String chunkId : chunkIds) {
                    redisTemplate.opsForHash().delete(chunkKey(Long.parseLong(chunkId)), "team_id");
                }
            }
            redisTemplate.delete(teamKey);
        } catch (RuntimeException ex) {
            log.warn("clear team {} vector set failed: {}", teamId, ex.getMessage());
        }
    }

    @Override
    public void clearUser(long userId) {
        try {
            String userKey = userChunksKey(userId);
            var chunkIds = redisTemplate.opsForSet().members(userKey);
            if (chunkIds != null) {
                for (String chunkId : chunkIds) {
                    long id;
                    try {
                        id = Long.parseLong(chunkId);
                    } catch (NumberFormatException ex) {
                        continue;
                    }
                    String key = chunkKey(id);
                    Object teamId = redisTemplate.opsForHash().get(key, "team_id");
                    if (teamId != null) {
                        try {
                            redisTemplate.opsForSet().remove(
                                    teamChunksKey(Long.parseLong(teamId.toString())), chunkId);
                        } catch (NumberFormatException ignored) {
                            // 跳过损坏的团队 ID
                        }
                    }
                    redisTemplate.delete(key);
                }
            }
            redisTemplate.delete(userKey);
        } catch (RuntimeException ex) {
            log.warn("clear user {} vectors failed: {}", userId, ex.getMessage());
        }
    }

    @Override
    public void persist() {
        try (var connection = redisTemplate.getConnectionFactory().getConnection()) {
            connection.serverCommands().bgSave();
        } catch (RuntimeException ex) {
            log.warn("persist vector store failed: {}", ex.getMessage());
        }
    }

    @Override
    public void removeFromTeam(long teamId, long chunkId) {
        try {
            redisTemplate.opsForHash().delete(chunkKey(chunkId), "team_id");
            redisTemplate.opsForSet().remove(teamChunksKey(teamId), String.valueOf(chunkId));
        } catch (RuntimeException ex) {
            log.warn("remove vector from team {} failed for chunk {}: {}",
                    teamId, chunkId, ex.getMessage());
        }
    }

    private void ensureVectorBin(String key) {
        try {
            if (Boolean.TRUE.equals(redisTemplate.opsForHash().hasKey(key, "vector_bin"))) {
                return;
            }
            Object encoded = redisTemplate.opsForHash().get(key, "vector");
            if (encoded == null) {
                return;
            }
            byte[] binary = Base64.getDecoder().decode(encoded.toString());
            if (binary.length != searchIndex.dimension() * Float.BYTES) {
                return;
            }
            byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
            byte[] field = "vector_bin".getBytes(StandardCharsets.UTF_8);
            redisTemplate.execute((RedisCallback<Object>) connection -> {
                connection.hSet(keyBytes, field, binary);
                return null;
            });
        } catch (RuntimeException ex) {
            log.warn("ensure vector_bin for {} failed: {}", key, ex.getMessage());
        }
    }

    private String chunkKey(long chunkId) {
        return "kb:chunk:" + chunkId;
    }

    private String userChunksKey(long userId) {
        return "kb:user:" + userId + ":chunks";
    }

    private String teamChunksKey(long teamId) {
        return "kb:team:" + teamId + ":chunks";
    }

    private String encode(float[] vector) {
        return Base64.getEncoder().encodeToString(binary(vector));
    }

    private byte[] binary(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * Float.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        for (float value : vector) {
            buffer.putFloat(value);
        }
        return buffer.array();
    }
}
