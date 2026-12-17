package com.shiye.user.module.chat.service;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.settings.SystemSettings;
import com.shiye.user.common.ai.embedding.EmbeddingService;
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
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChunkRetrievalServiceScopeTest {

    private final EmbeddingService embeddingService = mock(EmbeddingService.class);
    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final ArticleMapper articleMapper = mock(ArticleMapper.class);
    private final ArticleFolderMapper folderMapper = mock(ArticleFolderMapper.class);
    private final ArticleChunkMapper chunkMapper = mock(ArticleChunkMapper.class);
    private final RerankService rerankService = mock(RerankService.class);
    private final RediSearchVectorSearcher vectorSearcher = mock(RediSearchVectorSearcher.class);
    private final RuntimeSystemSettingsService settingsService =
            mock(RuntimeSystemSettingsService.class);
    private final TagService tagService = mock(TagService.class);
    private final TeamService teamService = mock(TeamService.class);
    private final TeamTaxonomyService teamTaxonomyService = mock(TeamTaxonomyService.class);
    private final ChunkRetrievalService service = service(3, 30);

    private ChunkRetrievalService service(int maxPerArticle, int vectorCandidates) {
        return new ChunkRetrievalService(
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
                maxPerArticle,
                0.2,
                5000,
                vectorCandidates,
                20,
                60,
                20
        );
    }

    private SystemSettings settings(boolean hybrid, Boolean rerank) {
        return new SystemSettings(
                true, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0.8, 10, 0,
                700, 100, 8, hybrid, rerank, true, false, null, false, null);
    }

    private ArticleChunkSearchRow row(long chunkId, long articleId, String content,
                                      Integer charStart, Integer charEnd, Double score) {
        ArticleChunkSearchRow row = new ArticleChunkSearchRow();
        row.setId(chunkId);
        row.setArticleId(articleId);
        row.setContent(content);
        row.setCharStart(charStart);
        row.setCharEnd(charEnd);
        row.setScore(score);
        return row;
    }

    private ArticleEntity article(long id, long userId, Long teamId) {
        ArticleEntity entity = new ArticleEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setTeamId(teamId);
        entity.setTitle("Article " + id);
        entity.setUrl("https://example.com/" + id);
        return entity;
    }

    private String vectorBase64(float... values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * Float.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        for (float value : values) {
            buffer.putFloat(value);
        }
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    @Test
    void validatesScopeAndMissingScopeId() {
        when(settingsService.current()).thenReturn(settings(true, false));
        when(embeddingService.embed(List.of("q"))).thenReturn(List.of());
        when(chunkMapper.searchKeyword(7L, "q", null, null, 20)).thenReturn(List.of());

        assertTrue(service.retrieve(7L, "q", "  ", null, null).chunks().isEmpty());
        verify(settingsService).current();

        BizException missingId = assertThrows(BizException.class,
                () -> service.retrieve(7L, "q", "TAG", null, null));
        assertEquals(ErrorCode.VALIDATION_ERROR, missingId.getErrorCode());

        BizException unknown = assertThrows(BizException.class,
                () -> service.retrieve(7L, "q", "UNKNOWN", 1L, null));
        assertEquals(ErrorCode.VALIDATION_ERROR, unknown.getErrorCode());
    }

    @Test
    void resolvesTagAndFolderScopesAndQueriesByArticleIds() {
        when(settingsService.current()).thenReturn(settings(true, false));
        when(embeddingService.embed(anyList())).thenReturn(List.of());
        when(tagService.findArticleIdsByTag(7L, 5L)).thenReturn(List.of(10L));
        when(chunkMapper.searchKeywordByArticleIds("q", List.of(10L), 20))
                .thenReturn(List.of(row(1L, 10L, "tag content", null, null, 5.0)));
        when(articleMapper.findByIdsAndUser(7L, List.of(10L)))
                .thenReturn(List.of(article(10L, 7L, null)));

        var tagResult = service.retrieve(7L, "q", "tag", 5L, null);

        assertEquals(1, tagResult.chunks().size());
        assertEquals(1L, tagResult.chunks().get(0).chunkId());
        assertEquals(0, tagResult.chunks().get(0).charStart());
        assertEquals(0, tagResult.chunks().get(0).charEnd());
        assertEquals(0.5, tagResult.chunks().get(0).score(), 0.0001);
        verify(tagService).findArticleIdsByTag(7L, 5L);

        when(folderMapper.findArticleIdsByFolder(7L, 6L)).thenReturn(List.of(11L));
        when(chunkMapper.searchKeywordByArticleIds("q2", List.of(11L), 20))
                .thenReturn(List.of(row(2L, 11L, "folder content", 3, 8, 10.0)));
        when(articleMapper.findByIdsAndUser(7L, List.of(11L)))
                .thenReturn(List.of(article(11L, 7L, null)));

        var folderResult = service.retrieve(7L, "q2", "folder", 6L, null);

        assertEquals(1, folderResult.chunks().size());
        assertEquals("folder content", folderResult.chunks().get(0).content());
        assertEquals(3, folderResult.chunks().get(0).charStart());
        assertEquals(8, folderResult.chunks().get(0).charEnd());
        verify(folderMapper).findArticleIdsByFolder(7L, 6L);
    }

    @Test
    void resolvesTeamScopeRanksKeywordAndClampsTopK() {
        when(teamService.requireMember(7L, 9L)).thenReturn(null);
        when(articleMapper.findReadyIdsByTeam(9L)).thenReturn(List.of(101L, 102L));
        when(settingsService.current()).thenReturn(settings(true, false));
        when(embeddingService.embed(anyList())).thenReturn(List.of());
        when(chunkMapper.searchKeywordByTeam(9L, "q", 20)).thenReturn(List.of(
                row(1L, 101L, "team content", null, null, null),
                row(2L, 102L, "second team", null, null, null)));
        when(articleMapper.findByIdsAndTeam(9L, List.of(101L)))
                .thenReturn(List.of(article(101L, 8L, 9L)));

        var result = service.retrieve(7L, "q", "TEAM", 9L, 0);

        assertEquals(1, result.chunks().size());
        assertEquals("team content", result.chunks().get(0).content());
        assertEquals(0.0, result.chunks().get(0).score(), 0.0001);
        verify(teamService).requireMember(7L, 9L);
        verify(articleMapper).findByIdsAndTeam(9L, List.of(101L));
    }

    @Test
    void resolvesTeamTagAndTeamFolderScopes() {
        when(settingsService.current()).thenReturn(settings(true, false));
        when(embeddingService.embed(anyList())).thenReturn(List.of());
        when(teamTaxonomyService.teamIdForTag(5L)).thenReturn(9L);
        when(teamTaxonomyService.findArticleIdsByTag(7L, 9L, 5L)).thenReturn(List.of(102L));
        when(chunkMapper.searchKeywordByArticleIds("q", List.of(102L), 20))
                .thenReturn(List.of(row(3L, 102L, "team tag", 0, 5, 4.0)));
        when(articleMapper.findByIdsAndTeam(9L, List.of(102L)))
                .thenReturn(List.of(article(102L, 8L, 9L)));

        var tagResult = service.retrieve(7L, "q", "team_tag", 5L, null);

        assertEquals(1, tagResult.chunks().size());
        assertEquals("Article 102", tagResult.chunks().get(0).title());
        assertEquals(102L, tagResult.chunks().get(0).articleId());

        when(teamTaxonomyService.teamIdForFolder(6L)).thenReturn(9L);
        when(teamTaxonomyService.findArticleIdsByFolder(7L, 9L, 6L)).thenReturn(List.of(103L));
        when(chunkMapper.searchKeywordByArticleIds("q2", List.of(103L), 20))
                .thenReturn(List.of(row(4L, 103L, "team folder", 0, 5, 4.0)));
        when(articleMapper.findByIdsAndTeam(9L, List.of(103L)))
                .thenReturn(List.of(article(103L, 8L, 9L)));

        var folderResult = service.retrieve(7L, "q2", "team_folder", 6L, null);

        assertEquals(1, folderResult.chunks().size());
        assertEquals("team folder", folderResult.chunks().get(0).content());
    }

    @Test
    void resolvesArticleScopeAndRejectsMissingOrForeignArticle() {
        when(settingsService.current()).thenReturn(settings(true, false));
        when(embeddingService.embed(anyList())).thenReturn(List.of());

        when(articleMapper.findById(5L)).thenReturn(article(5L, 8L, 9L));
        when(chunkMapper.searchKeywordByArticleIds("q", List.of(5L), 20))
                .thenReturn(List.of(row(1L, 5L, "team article", 0, 4, 10.0)));
        when(articleMapper.findByIdsAndTeam(9L, List.of(5L)))
                .thenReturn(List.of(article(5L, 8L, 9L)));

        var teamArticle = service.retrieve(7L, "q", "ARTICLE", 5L, null);

        assertEquals(1, teamArticle.chunks().size());
        verify(teamService).requireMember(7L, 9L);

        when(articleMapper.findById(6L)).thenReturn(article(6L, 7L, null));
        when(chunkMapper.searchKeywordByArticleIds("q2", List.of(6L), 20))
                .thenReturn(List.of(row(2L, 6L, "personal", 0, 4, 10.0)));
        when(articleMapper.findByIdsAndUser(7L, List.of(6L)))
                .thenReturn(List.of(article(6L, 7L, null)));

        var personal = service.retrieve(7L, "q2", "ARTICLE", 6L, null);
        assertEquals(1, personal.chunks().size());
        assertEquals("personal", personal.chunks().get(0).content());

        BizException missing = assertThrows(BizException.class,
                () -> service.retrieve(7L, "q", "ARTICLE", 404L, null));
        assertEquals(ErrorCode.ARTICLE_NOT_FOUND, missing.getErrorCode());

        when(articleMapper.findById(7L)).thenReturn(article(7L, 8L, null));
        BizException foreign = assertThrows(BizException.class,
                () -> service.retrieve(7L, "q", "ARTICLE", 7L, null));
        assertEquals(ErrorCode.ARTICLE_NOT_FOUND, foreign.getErrorCode());
    }

    @Test
    void vectorAuthoritativeFiltersReadyHitsAndLimitsPerArticle() {
        ChunkRetrievalService limited = service(1, 30);
        when(settingsService.current()).thenReturn(settings(false, false));
        when(embeddingService.embed(List.of("q"))).thenReturn(List.of(new float[] { 1f, 0f }));
        when(embeddingService.model()).thenReturn("embed-model");
        when(vectorSearcher.isAuthoritative(null)).thenReturn(true);
        when(vectorSearcher.search(eq(7L), isNull(), isNull(), eq("embed-model"),
                any(float[].class), eq(30))).thenReturn(List.of(
                new VectorSearchHit(0L, 1L, "zero", 0, 1, 0.99),
                new VectorSearchHit(10L, 100L, "first", 0, 5, 0.90),
                new VectorSearchHit(10L, 101L, "second", 0, 6, 0.80),
                new VectorSearchHit(11L, 102L, "low", 0, 3, 0.10),
                new VectorSearchHit(12L, 103L, "not-ready", 0, 9, 0.70)));
        when(articleMapper.findReadyIdsByIdsAndUser(7L, List.of(10L, 11L, 12L)))
                .thenReturn(List.of(10L));
        when(articleMapper.findByIdsAndUser(7L, List.of(10L)))
                .thenReturn(List.of(article(10L, 7L, null)));

        var result = limited.retrieve(7L, "q", "ALL", null, null);

        assertEquals(1, result.chunks().size());
        assertEquals(100L, result.chunks().get(0).chunkId());
        assertEquals(0.90, result.chunks().get(0).score(), 0.0001);
        verify(chunkMapper, never()).searchKeyword(
                anyLong(), anyString(), any(), any(), anyInt());
    }

    @Test
    void devHashModelAcceptsLowScoresAndStopsAtVectorCandidateLimit() {
        ChunkRetrievalService one = service(3, 1);
        when(settingsService.current()).thenReturn(settings(false, false));
        when(embeddingService.embed(List.of("q"))).thenReturn(List.of(new float[] { 1f }));
        when(embeddingService.model()).thenReturn("DEV-HASH");
        when(vectorSearcher.isAuthoritative(null)).thenReturn(true);
        when(vectorSearcher.search(eq(7L), isNull(), isNull(), eq("DEV-HASH"),
                any(float[].class), eq(1))).thenReturn(List.of(
                new VectorSearchHit(20L, 200L, "dev hit", 0, 3, 0.01),
                new VectorSearchHit(21L, 201L, "second", 0, 3, 0.02)));
        when(articleMapper.findReadyIdsByIdsAndUser(7L, List.of(20L, 21L)))
                .thenReturn(List.of(20L, 21L));
        when(articleMapper.findByIdsAndUser(7L, List.of(20L)))
                .thenReturn(List.of(article(20L, 7L, null)));

        var result = one.retrieve(7L, "q", "ALL", null, null);

        assertEquals(1, result.chunks().size());
        assertEquals("dev hit", result.chunks().get(0).content());
        assertEquals(0.01, result.chunks().get(0).score(), 0.0001);
    }

    @Test
    void vectorFallbackReadsPipelineAndSkipsInvalidFields() {
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(settingsService.current()).thenReturn(settings(false, false));
        when(embeddingService.embed(List.of("q"))).thenReturn(List.of(new float[] { 1f, 0f }));
        when(embeddingService.model()).thenReturn("embed-model");
        when(vectorSearcher.isAuthoritative(null)).thenReturn(false);
        when(vectorSearcher.isConfigured()).thenReturn(true);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        LinkedHashSet<String> chunkIds = new LinkedHashSet<>(
                List.of("1001", "1002", "1003", "1004", "1005", "1006"));
        when(setOps.members("kb:user:7:chunks")).thenReturn(chunkIds);
        when(redisTemplate.executePipelined(any(SessionCallback.class))).thenReturn(List.of(
                List.of("embed-model", "10", "1001", "content one", "0", "9",
                        vectorBase64(1f, 0f)),
                List.of("other-model", "10", "1002", "wrong model", "0", "9",
                        vectorBase64(1f, 0f)),
                List.of("embed-model", "10", "1003", "bad vector", "0", "9",
                        vectorBase64(1f)),
                "not-a-list",
                List.of("embed-model", "10", "1004", "content two", "2", "5",
                        vectorBase64(1f, 0f), "extra")));
        when(articleMapper.findByIdsAndUser(7L, List.of(10L)))
                .thenReturn(List.of(article(10L, 7L, null)));

        var result = service.retrieve(7L, "q", "ALL", null, null);

        assertEquals(2, result.chunks().size());
        assertEquals("content one", result.chunks().get(0).content());
        assertEquals("content two", result.chunks().get(1).content());
        assertEquals(1.0, result.chunks().get(0).score(), 0.0001);
        verify(vectorSearcher).recordFallback("personal_not_ready");
        verify(chunkMapper, never()).searchKeyword(
                anyLong(), anyString(), any(), any(), anyInt());
    }

    @Test
    void vectorFallbackSerialReadsAndKeywordFailureFallsBack() {
        SetOperations<String, String> setOps = mock(SetOperations.class);
        @SuppressWarnings("unchecked")
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(settingsService.current()).thenReturn(settings(true, false));
        when(embeddingService.embed(List.of("q"))).thenReturn(List.of(new float[] { 1f, 0f }));
        when(embeddingService.model()).thenReturn("embed-model");
        when(vectorSearcher.isAuthoritative(null)).thenReturn(false);
        when(vectorSearcher.isConfigured()).thenReturn(true);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members("kb:user:7:chunks"))
                .thenReturn(new LinkedHashSet<>(List.of("2001", "2002")));
        when(redisTemplate.executePipelined(any(SessionCallback.class)))
                .thenThrow(new RuntimeException("pipeline down"));
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(hashOps.multiGet(eq("kb:chunk:2001"), anyCollection())).thenReturn(List.of(
                "embed-model", "30", "2001", "serial content", "1", "8",
                vectorBase64(1f, 0f)));
        when(hashOps.multiGet(eq("kb:chunk:2002"), anyCollection()))
                .thenThrow(new RuntimeException("read fail"));
        when(chunkMapper.searchKeyword(7L, "q", null, null, 20))
                .thenThrow(new RuntimeException("keyword down"));
        when(articleMapper.findByIdsAndUser(7L, List.of(30L)))
                .thenReturn(List.of(article(30L, 7L, null)));

        var result = service.retrieve(7L, "q", "ALL", null, null);

        assertEquals(1, result.chunks().size());
        assertEquals(2001L, result.chunks().get(0).chunkId());
        assertEquals("serial content", result.chunks().get(0).content());
        assertEquals(1, result.chunks().get(0).charStart());
        assertEquals(8, result.chunks().get(0).charEnd());
        verify(vectorSearcher).recordFallback("personal_not_ready");
    }

    @Test
    void teamFallbackRecordsTeamNotReadyAndUsesTeamKey() {
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(teamService.requireMember(7L, 9L)).thenReturn(null);
        when(articleMapper.findReadyIdsByTeam(9L)).thenReturn(List.of(40L));
        when(settingsService.current()).thenReturn(settings(false, false));
        when(embeddingService.embed(List.of("q"))).thenReturn(List.of(new float[] { 1f }));
        when(embeddingService.model()).thenReturn("embed-model");
        when(vectorSearcher.isAuthoritative(9L)).thenReturn(false);
        when(vectorSearcher.isConfigured()).thenReturn(true);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members("kb:team:9:chunks")).thenReturn(Set.of());

        var result = service.retrieve(7L, "q", "TEAM", 9L, null);

        assertTrue(result.chunks().isEmpty());
        verify(vectorSearcher).recordFallback("team_not_ready");
        verify(setOps).members("kb:team:9:chunks");
        verify(articleMapper, never()).findByIdsAndTeam(anyLong(), anyList());
    }

    @Test
    void largeArticleFilterRecordsFallbackWithoutAuthoritativeSearch() {
        SetOperations<String, String> setOps = mock(SetOperations.class);
        List<Long> ids = new ArrayList<>();
        for (long i = 1; i <= 201; i++) {
            ids.add(i);
        }
        when(tagService.findArticleIdsByTag(7L, 5L)).thenReturn(ids);
        when(settingsService.current()).thenReturn(settings(false, false));
        when(embeddingService.embed(List.of("q"))).thenReturn(List.of(new float[] { 1f }));
        when(embeddingService.model()).thenReturn("embed-model");
        when(vectorSearcher.isConfigured()).thenReturn(true);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members("kb:user:7:chunks")).thenReturn(Set.of());

        var result = service.retrieve(7L, "q", "TAG", 5L, null);

        assertTrue(result.chunks().isEmpty());
        verify(vectorSearcher).recordFallback("article_filter_too_large");
        verify(vectorSearcher, never()).isAuthoritative(isNull());
    }

    @Test
    void emptyRerankResultFallsBackAndMissingArticleIsSkipped() {
        when(settingsService.current()).thenReturn(settings(true, null));
        when(embeddingService.embed(List.of("q"))).thenReturn(List.of());
        when(chunkMapper.searchKeyword(7L, "q", null, null, 20)).thenReturn(List.of(
                row(1L, 999L, "missing article", 0, 5, 10.0),
                row(2L, 50L, "kept article", 0, 5, 8.0)));
        when(rerankService.isEnabled()).thenReturn(true);
        when(rerankService.rerank(eq("q"), anyList()))
                .thenReturn(new RerankResult(List.of(), 10, 5));
        when(articleMapper.findByIdsAndUser(eq(7L), anyList()))
                .thenReturn(List.of(article(50L, 7L, null)));

        var result = service.retrieve(7L, "q", "ALL", null, null, true);

        assertEquals(1, result.chunks().size());
        assertEquals(2L, result.chunks().get(0).chunkId());
        assertEquals("kept article", result.chunks().get(0).content());
        verify(rerankService).rerank(eq("q"), anyList());
    }
}
