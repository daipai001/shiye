package com.shiye.user.module.chat.service;

import com.shiye.common.settings.SystemSettings;
import com.shiye.user.common.ai.embedding.EmbeddingService;
import com.shiye.user.common.ai.rerank.RerankException;
import com.shiye.user.common.ai.rerank.RerankResult;
import com.shiye.user.common.ai.rerank.RerankService;
import com.shiye.user.common.ai.vector.RediSearchVectorSearcher;
import com.shiye.user.common.ai.vector.VectorSearchHit;
import com.shiye.user.common.settings.RuntimeSystemSettingsService;
import com.shiye.user.module.article.domain.entity.ArticleChunkSearchRow;
import com.shiye.user.module.article.domain.entity.ArticleEntity;
import com.shiye.user.module.article.mapper.ArticleChunkMapper;
import com.shiye.user.module.article.mapper.ArticleFolderMapper;
import com.shiye.user.module.article.mapper.ArticleMapper;
import com.shiye.user.module.tag.service.TagService;
import com.shiye.user.module.team.service.TeamService;
import com.shiye.user.module.team.service.TeamTaxonomyService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChunkRetrievalServiceTest {

    private final EmbeddingService embeddingService = mock(EmbeddingService.class);
    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final ArticleMapper articleMapper = mock(ArticleMapper.class);
    private final ArticleFolderMapper folderMapper = mock(ArticleFolderMapper.class);
    private final ArticleChunkMapper chunkMapper = mock(ArticleChunkMapper.class);
    private final RerankService rerankService = mock(RerankService.class);
    private final RediSearchVectorSearcher vectorSearcher = mock(RediSearchVectorSearcher.class);
    private final RuntimeSystemSettingsService settingsService = mock(RuntimeSystemSettingsService.class);
    private final TagService tagService = mock(TagService.class);
    private final TeamService teamService = mock(TeamService.class);
    private final TeamTaxonomyService teamTaxonomyService = mock(TeamTaxonomyService.class);
    private final ChunkRetrievalService service = new ChunkRetrievalService(
            embeddingService,
            redisTemplate,
            articleMapper,
            folderMapper,
            chunkMapper,
            rerankService,
            vectorSearcher,
            settingsService,
            tagService,
            teamService,
            teamTaxonomyService,
            3,
            0.2,
            5000,
            30,
            20,
            60,
            20
    );

    private SystemSettings settings(Boolean rerank) {
        return new SystemSettings(
                true, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0.8, 10, 0,
                700, 100, 8, true, rerank, true, false, null, false, null
        );
    }

    private ArticleChunkSearchRow keywordRow(long chunkId, long articleId, String content, double score) {
        ArticleChunkSearchRow row = new ArticleChunkSearchRow();
        row.setId(chunkId);
        row.setArticleId(articleId);
        row.setContent(content);
        row.setCharStart(0);
        row.setCharEnd(content.length());
        row.setScore(score);
        return row;
    }

    private ArticleEntity article(long id) {
        ArticleEntity entity = new ArticleEntity();
        entity.setId(id);
        entity.setTitle("Article " + id);
        entity.setUrl("https://example.com/" + id);
        return entity;
    }

    @Test
    void fusesVectorAndKeywordResults() {
        when(settingsService.current()).thenReturn(settings(false));
        when(embeddingService.embed(anyList())).thenReturn(List.of(new float[] { 1f, 0f }));
        when(embeddingService.model()).thenReturn("test-model");
        when(vectorSearcher.isAuthoritative(null)).thenReturn(true);
        when(vectorSearcher.search(eq(7L), isNull(), isNull(), eq("test-model"),
                any(float[].class), eq(30))).thenReturn(List.of(
                new VectorSearchHit(1L, 10L, "vector content 10", 0, 10, 0.9),
                new VectorSearchHit(2L, 11L, "vector content 11", 0, 10, 0.6)
        ));
        when(articleMapper.findReadyIdsByIdsAndUser(eq(7L), anyList())).thenReturn(List.of(1L, 2L));
        when(chunkMapper.searchKeyword(eq(7L), eq("query"), isNull(), isNull(), eq(20)))
                .thenReturn(List.of(
                        keywordRow(11L, 2L, "keyword content 11", 10.0),
                        keywordRow(12L, 3L, "keyword content 12", 5.0)
                ));
        when(articleMapper.findByIdsAndUser(eq(7L), anyList()))
                .thenReturn(List.of(article(1L), article(2L), article(3L)));

        var result = service.retrieve(7L, "query", "ALL", null, null, false);

        assertFalse(result.reranked());
        assertEquals(3, result.chunks().size());
        assertEquals(List.of(10L, 11L, 12L), result.chunks().stream()
                .map((chunk) -> chunk.chunkId())
                .sorted()
                .toList());
        assertEquals("Article 2", result.chunks().stream()
                .filter((chunk) -> chunk.chunkId() == 11L)
                .findFirst().orElseThrow().title());
    }

    @Test
    void rerankFailureFallsBackToHybridOrder() {
        when(settingsService.current()).thenReturn(settings(null));
        when(embeddingService.embed(anyList())).thenReturn(List.of());
        when(chunkMapper.searchKeyword(eq(7L), eq("query"), isNull(), isNull(), eq(20)))
                .thenReturn(List.of(
                        keywordRow(10L, 1L, "first", 10.0),
                        keywordRow(11L, 2L, "second", 5.0)
                ));
        when(rerankService.isEnabled()).thenReturn(true);
        when(rerankService.rerank(eq("query"), anyList()))
                .thenThrow(new RerankException("RERANK_FAILED", "down"));
        when(articleMapper.findByIdsAndUser(eq(7L), anyList()))
                .thenReturn(List.of(article(1L), article(2L)));

        var result = service.retrieve(7L, "query", "ALL", null, null, true);

        assertFalse(result.reranked());
        assertEquals(2, result.chunks().size());
        assertEquals(10L, result.chunks().get(0).chunkId());
        assertEquals(11L, result.chunks().get(1).chunkId());
        verify(rerankService).rerank(eq("query"), anyList());
    }

    @Test
    void rerankSuccessUsesRerankOrderAndUsage() {
        when(settingsService.current()).thenReturn(settings(null));
        when(embeddingService.embed(anyList())).thenReturn(List.of());
        when(chunkMapper.searchKeyword(eq(7L), eq("query"), isNull(), isNull(), eq(20)))
                .thenReturn(List.of(
                        keywordRow(10L, 1L, "first", 10.0),
                        keywordRow(11L, 2L, "second", 5.0)
                ));
        when(rerankService.isEnabled()).thenReturn(true);
        when(rerankService.rerank(eq("query"), anyList())).thenReturn(
                new RerankResult(List.of(
                        new RerankResult.Item(1, 0.9),
                        new RerankResult.Item(0, 0.1)
                ), 120, 35)
        );
        when(rerankService.model()).thenReturn("bge-reranker");
        when(articleMapper.findByIdsAndUser(eq(7L), anyList()))
                .thenReturn(List.of(article(1L), article(2L)));

        var result = service.retrieve(7L, "query", "ALL", null, null, true);

        assertTrue(result.reranked());
        assertEquals("bge-reranker", result.rerankModel());
        assertEquals(120, result.rerankTokens());
        assertEquals(35, result.rerankLatencyMs());
        assertEquals(11L, result.chunks().get(0).chunkId());
        assertEquals(10L, result.chunks().get(1).chunkId());
    }

    @Test
    void emptyScopeShortCircuitsRetrieval() {
        when(folderMapper.findArticleIdsByFolder(7L, 99L)).thenReturn(List.of());

        var result = service.retrieve(7L, "query", "FOLDER", 99L, null);

        assertTrue(result.chunks().isEmpty());
        verify(embeddingService, never()).embed(anyList());
        verify(settingsService, never()).current();
    }
}
