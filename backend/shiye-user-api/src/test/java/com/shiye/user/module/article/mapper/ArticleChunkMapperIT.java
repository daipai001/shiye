package com.shiye.user.module.article.mapper;

import com.shiye.user.module.article.domain.entity.ArticleChunkEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@MybatisTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "SHIYE_DB_IT", matches = "true")
class ArticleChunkMapperIT {

    @Autowired
    private ArticleChunkMapper mapper;

    @Autowired
    private DataSource dataSource;

    @Test
    void insertsBatchAndReadsBackInChunkOrder() throws Exception {
        String email = "chunk-it-" + UUID.randomUUID() + "@example.com";
        long userId = insertUser(email);
        long articleId = insertArticle(userId);

        List<ArticleChunkEntity> chunks = List.of(
                chunk(userId, articleId, 0, "first"),
                chunk(userId, articleId, 1, "second"),
                chunk(userId, articleId, 2, "third")
        );

        assertEquals(3, mapper.insertBatch(chunks));

        List<ArticleChunkEntity> stored = mapper.findByArticle(articleId, userId);
        assertEquals(3, stored.size());
        assertEquals(List.of(0, 1, 2), stored.stream()
                .map(ArticleChunkEntity::getChunkIndex)
                .toList());
        stored.forEach((chunk) -> assertNotNull(chunk.getId()));
    }

    private ArticleChunkEntity chunk(long userId, long articleId, int index, String content) {
        ArticleChunkEntity entity = new ArticleChunkEntity();
        entity.setArticleId(articleId);
        entity.setUserId(userId);
        entity.setChunkIndex(index);
        entity.setContent(content);
        entity.setTokenCount(content.length());
        entity.setCharStart(index * 10);
        entity.setCharEnd(index * 10 + content.length());
        entity.setEmbeddingModel("test-model");
        entity.setEmbeddingDim(1024);
        entity.setVectorId("pending:" + UUID.randomUUID());
        entity.setContentHash("hash-" + index);
        return entity;
    }

    private long insertUser(String email) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO users (email, password_hash, display_name, status) "
                             + "VALUES (?, 'test-hash', 'Chunk IT', 'ACTIVE')",
                     Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, email);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private long insertArticle(long userId) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO articles (user_id, title, source_type, status) "
                             + "VALUES (?, 'Chunk IT', 'MANUAL', 'READY')",
                     Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, userId);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }
}
