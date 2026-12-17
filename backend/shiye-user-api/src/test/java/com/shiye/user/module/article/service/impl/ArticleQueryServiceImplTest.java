package com.shiye.user.module.article.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.api.PageResult;
import com.shiye.common.exception.BizException;
import com.shiye.user.common.ai.vector.ChunkVectorStore;
import com.shiye.user.common.util.UrlNormalizer;
import com.shiye.user.module.article.domain.entity.ArticleChunkEntity;
import com.shiye.user.module.article.domain.entity.ArticleEntity;
import com.shiye.user.module.article.domain.entity.ArticleFolderRow;
import com.shiye.user.module.article.domain.vo.ArticleChunkVO;
import com.shiye.user.module.article.domain.vo.ArticleDetailVO;
import com.shiye.user.module.article.domain.vo.ArticleFolderVO;
import com.shiye.user.module.article.domain.vo.ArticleStatsVO;
import com.shiye.user.module.article.domain.vo.ArticleSummaryVO;
import com.shiye.user.module.article.mapper.ArticleChunkMapper;
import com.shiye.user.module.article.mapper.ArticleFolderMapper;
import com.shiye.user.module.article.mapper.ArticleMapper;
import com.shiye.user.module.tag.domain.vo.TagVO;
import com.shiye.user.module.tag.service.TagService;
import com.shiye.user.module.team.service.TeamAuditService;
import com.shiye.user.module.team.service.TeamService;
import com.shiye.user.module.team.service.TeamTaxonomyService;
import com.shiye.user.module.team.support.TeamAccess;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ArticleQueryServiceImplTest {

    private final ArticleMapper articleMapper = mock(ArticleMapper.class);
    private final ArticleChunkMapper chunkMapper = mock(ArticleChunkMapper.class);
    private final ArticleFolderMapper folderMapper = mock(ArticleFolderMapper.class);
    private final ChunkVectorStore vectorStore = mock(ChunkVectorStore.class);
    private final TagService tagService = mock(TagService.class);
    private final TeamService teamService = mock(TeamService.class);
    private final TeamTaxonomyService teamTaxonomyService = mock(TeamTaxonomyService.class);
    private final TeamAuditService teamAuditService = mock(TeamAuditService.class);
    private final ArticleQueryServiceImpl service = new ArticleQueryServiceImpl(
            articleMapper,
            chunkMapper,
            folderMapper,
            vectorStore,
            tagService,
            teamService,
            teamTaxonomyService,
            teamAuditService
    );

    private ArticleEntity article(long id, long userId, Long teamId) {
        ArticleEntity entity = new ArticleEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setTeamId(teamId);
        entity.setTitle("Article " + id);
        entity.setDomain("example.com");
        entity.setUrl("https://example.com/" + id);
        entity.setSourceType("MANUAL");
        entity.setSummary("summary " + id);
        entity.setStatus("READY");
        entity.setWordCount(120);
        entity.setLanguage("en");
        return entity;
    }

    private ArticleChunkEntity chunk(long id, long articleId, long userId) {
        ArticleChunkEntity entity = new ArticleChunkEntity();
        entity.setId(id);
        entity.setArticleId(articleId);
        entity.setUserId(userId);
        entity.setChunkIndex(0);
        entity.setContent("chunk " + id);
        entity.setTokenCount(10);
        entity.setCharStart(0);
        entity.setCharEnd(10);
        entity.setEmbeddingModel("embed-model");
        entity.setEmbeddingDim(1024);
        entity.setVectorId("vec-" + id);
        return entity;
    }

    private ArticleFolderRow folderRow(long articleId, long folderId, String path) {
        ArticleFolderRow row = new ArticleFolderRow();
        row.setArticleId(articleId);
        row.setFolderId(folderId);
        row.setFolderPath(path);
        return row;
    }

    private TeamAccess access(String role) {
        return new TeamAccess(null, role);
    }

    @Test
    void listClampsPagingAndCombinesTagsAndFolders() {
        when(articleMapper.count(eq(7L), isNull(), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(1L);
        when(articleMapper.findPage(
                eq(7L), isNull(), isNull(), isNull(), isNull(), isNull(), eq(0), eq(20)))
                .thenReturn(List.of(article(1L, 7L, null)));
        when(tagService.byArticleIds(7L, List.of(1L)))
                .thenReturn(Map.of(1L, List.of(new TagVO("3", "RAG", "#ff0000", 2))));
        when(folderMapper.findByArticleIds(7L, List.of(1L)))
                .thenReturn(List.of(folderRow(1L, 5L, "/Reading")));

        PageResult<ArticleSummaryVO> result = service.list(
                7L, 0, 0, "  ", "  ", "", 0L, -1L, null);

        assertEquals(1L, result.total());
        assertEquals(1, result.page());
        assertEquals(20, result.pageSize());
        assertEquals(1, result.items().size());
        ArticleSummaryVO item = result.items().get(0);
        assertEquals("1", item.id());
        assertEquals("Article 1", item.title());
        assertEquals("RAG", item.tags().get(0).name());
        assertEquals("/Reading", item.folders().get(0).path());
        verify(teamService, never()).requireMember(anyLong(), anyLong());
    }

    @Test
    void listNormalizesFiltersAndCapsPageSize() {
        String rawQuery = "  " + "q".repeat(250) + "  ";
        String expectedQuery = rawQuery.trim().substring(0, 200);
        when(articleMapper.count(eq(7L), eq(expectedQuery), eq("READY"), eq("UPLOAD"),
                eq(3L), eq(4L))).thenReturn(1L);
        when(articleMapper.findPage(eq(7L), eq(expectedQuery), eq("READY"), eq("UPLOAD"),
                eq(3L), eq(4L), eq(100), eq(100)))
                .thenReturn(List.of(article(2L, 7L, null)));
        when(tagService.byArticleIds(7L, List.of(2L))).thenReturn(Map.of());
        when(folderMapper.findByArticleIds(7L, List.of(2L))).thenReturn(List.of());

        PageResult<ArticleSummaryVO> result = service.list(
                7L, 2, 500, rawQuery, " ready ", "upload", 3L, 4L, 0L);

        assertEquals(2, result.page());
        assertEquals(100, result.pageSize());
        assertEquals(1, result.items().size());
        assertTrue(result.items().get(0).tags().isEmpty());
        assertTrue(result.items().get(0).folders().isEmpty());
        verify(articleMapper).findPage(eq(7L), eq(expectedQuery), eq("READY"), eq("UPLOAD"),
                eq(3L), eq(4L), eq(100), eq(100));
    }

    @Test
    void listTeamRequiresMembershipAndShortCircuitsEmpty() {
        when(articleMapper.countByTeam(eq(9L), isNull(), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(0L);

        PageResult<ArticleSummaryVO> result = service.list(
                7L, 1, 10, null, null, null, null, null, 9L);

        assertEquals(0L, result.total());
        assertEquals(1, result.page());
        assertEquals(10, result.pageSize());
        assertTrue(result.items().isEmpty());
        verify(teamService).requireMember(7L, 9L);
        verify(articleMapper, never()).findPageByTeam(
                anyLong(), any(), any(), any(), any(), any(), anyInt(), anyInt());
        verify(teamTaxonomyService, never()).tagsByArticleIds(anyLong(), anyLong(), anyList());
        verify(teamTaxonomyService, never()).foldersByArticleIds(anyLong(), anyLong(), anyList());
    }

    @Test
    void listTeamMapsTeamTaxonomyAndFilters() {
        when(articleMapper.countByTeam(9L, "rag", "FAILED", "UPLOAD", 3L, null))
                .thenReturn(2L);
        when(articleMapper.findPageByTeam(9L, "rag", "FAILED", "UPLOAD", 3L, null, 0, 10))
                .thenReturn(List.of(article(1L, 8L, 9L), article(2L, 9L, 9L)));
        when(teamTaxonomyService.tagsByArticleIds(7L, 9L, List.of(1L, 2L)))
                .thenReturn(Map.of(1L, List.of(new TagVO("4", "TeamTag", "#00ff00", 1))));
        when(teamTaxonomyService.foldersByArticleIds(7L, 9L, List.of(1L, 2L)))
                .thenReturn(Map.of(2L, List.of(new ArticleFolderVO("6", "/Team"))));

        PageResult<ArticleSummaryVO> result = service.list(
                7L, 1, 10, "  rag  ", "failed", "upload", 3L, null, 9L);

        assertEquals(2L, result.total());
        assertEquals(2, result.items().size());
        assertEquals("9", result.items().get(0).teamId());
        assertEquals("TeamTag", result.items().get(0).tags().get(0).name());
        assertEquals("/Team", result.items().get(1).folders().get(0).path());
        verify(teamService).requireMember(7L, 9L);
        verify(tagService, never()).byArticleIds(anyLong(), anyList());
    }

    @Test
    void detailOwnArticleLoadsOwnerTaxonomyAndChunkCount() {
        ArticleEntity entity = article(1L, 7L, null);
        entity.setAuthor("Author");
        entity.setContentText("Full content");
        when(articleMapper.findById(1L)).thenReturn(entity);
        when(chunkMapper.countByArticle(1L, 7L)).thenReturn(5L);
        when(tagService.byArticleIds(7L, List.of(1L)))
                .thenReturn(Map.of(1L, List.of(new TagVO("3", "RAG", "#ff0000", 2))));
        when(folderMapper.findByArticleIds(7L, List.of(1L)))
                .thenReturn(List.of(folderRow(1L, 5L, "/Reading")));

        ArticleDetailVO detail = service.detail(7L, 1L);

        assertEquals("1", detail.id());
        assertEquals(5, detail.chunkCount());
        assertEquals("Author", detail.author());
        assertEquals("RAG", detail.tags().get(0).name());
        assertEquals("/Reading", detail.folders().get(0).path());
        verify(teamService, never()).isMember(anyLong(), anyLong());
    }

    @Test
    void detailTeamArticleUsesTeamTaxonomyForMember() {
        when(articleMapper.findById(2L)).thenReturn(article(2L, 8L, 9L));
        when(teamService.isMember(7L, 9L)).thenReturn(true);
        when(chunkMapper.countByArticle(2L, 8L)).thenReturn(3L);
        when(teamTaxonomyService.tagsByArticleIds(7L, 9L, List.of(2L)))
                .thenReturn(Map.of(2L, List.of(new TagVO("4", "TeamTag", "#00ff00", 1))));
        when(teamTaxonomyService.foldersByArticleIds(7L, 9L, List.of(2L)))
                .thenReturn(Map.of(2L, List.of(new ArticleFolderVO("6", "/Team"))));

        ArticleDetailVO detail = service.detail(7L, 2L);

        assertEquals("2", detail.id());
        assertEquals("9", detail.teamId());
        assertEquals(3, detail.chunkCount());
        assertEquals("TeamTag", detail.tags().get(0).name());
        assertEquals("/Team", detail.folders().get(0).path());
        verify(tagService, never()).byArticleIds(anyLong(), anyList());
        verify(folderMapper, never()).findByArticleIds(anyLong(), anyList());
    }

    @Test
    void detailRejectsMissingOrInaccessibleArticle() {
        BizException missing = assertThrows(BizException.class, () -> service.detail(7L, 404L));
        assertEquals(ErrorCode.ARTICLE_NOT_FOUND, missing.getErrorCode());

        when(articleMapper.findById(3L)).thenReturn(article(3L, 8L, null));
        BizException personal = assertThrows(BizException.class, () -> service.detail(7L, 3L));
        assertEquals(ErrorCode.ARTICLE_NOT_FOUND, personal.getErrorCode());
        verify(teamService, never()).isMember(anyLong(), anyLong());

        when(articleMapper.findById(4L)).thenReturn(article(4L, 8L, 9L));
        when(teamService.isMember(7L, 9L)).thenReturn(false);
        BizException team = assertThrows(BizException.class, () -> service.detail(7L, 4L));
        assertEquals(ErrorCode.ARTICLE_NOT_FOUND, team.getErrorCode());
        verify(chunkMapper, never()).countByArticle(anyLong(), anyLong());
    }

    @Test
    void chunksClampsPagingAndMapsChunkRows() {
        when(articleMapper.findById(1L)).thenReturn(article(1L, 7L, null));
        when(chunkMapper.countByArticle(1L, 7L)).thenReturn(2L);
        when(chunkMapper.findPage(1L, 7L, 0, 20))
                .thenReturn(List.of(chunk(10L, 1L, 7L), chunk(11L, 1L, 7L)));

        PageResult<ArticleChunkVO> result = service.chunks(7L, 1L, 0, 0);

        assertEquals(1, result.page());
        assertEquals(20, result.pageSize());
        assertEquals(2L, result.total());
        assertEquals("10", result.items().get(0).id());
        assertEquals("chunk 10", result.items().get(0).content());
        assertEquals("embed-model", result.items().get(0).embeddingModel());

        when(articleMapper.findById(2L)).thenReturn(article(2L, 7L, null));
        when(chunkMapper.countByArticle(2L, 7L)).thenReturn(0L);
        PageResult<ArticleChunkVO> empty = service.chunks(7L, 2L, 0, 500);
        assertEquals(0L, empty.total());
        assertEquals(100, empty.pageSize());
        assertTrue(empty.items().isEmpty());
        verify(chunkMapper, never()).findPage(eq(2L), eq(7L), anyInt(), anyInt());
    }

    @Test
    void statsAggregatesPersonalAndTeamCounts() {
        when(articleMapper.count(eq(7L), isNull(), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(10L);
        when(articleMapper.count(eq(7L), isNull(), eq("READY"), isNull(), isNull(), isNull()))
                .thenReturn(6L);
        when(articleMapper.count(eq(7L), isNull(), eq("FAILED"), isNull(), isNull(), isNull()))
                .thenReturn(2L);
        when(articleMapper.countProcessing(7L)).thenReturn(2L);

        ArticleStatsVO personal = service.stats(7L, null);

        assertEquals(new ArticleStatsVO(10L, 6L, 2L, 2L), personal);
        verify(teamService, never()).requireMember(anyLong(), anyLong());

        when(articleMapper.countByTeam(eq(9L), isNull(), isNull(), isNull(), isNull(), isNull()))
                .thenReturn(5L);
        when(articleMapper.countByTeam(eq(9L), isNull(), eq("READY"), isNull(), isNull(),
                isNull())).thenReturn(3L);
        when(articleMapper.countByTeam(eq(9L), isNull(), eq("FAILED"), isNull(), isNull(),
                isNull())).thenReturn(1L);
        when(articleMapper.countProcessingByTeam(9L)).thenReturn(1L);

        ArticleStatsVO team = service.stats(7L, 9L);

        assertEquals(new ArticleStatsVO(5L, 3L, 1L, 1L), team);
        verify(teamService).requireMember(7L, 9L);
    }

    @Test
    void deletePersonalArticleCleansVectorsAndSoftDeletes() {
        when(articleMapper.findById(1L)).thenReturn(article(1L, 7L, null));
        when(chunkMapper.findByArticle(1L, 7L))
                .thenReturn(List.of(chunk(10L, 1L, 7L), chunk(11L, 1L, 7L)));

        service.delete(7L, 1L);

        verify(vectorStore).delete(7L, 10L);
        verify(vectorStore).delete(7L, 11L);
        verify(vectorStore, never()).removeFromTeam(anyLong(), anyLong());
        verify(teamService, never()).requireMember(anyLong(), anyLong());
        verify(teamTaxonomyService, never()).clearArticleTaxonomy(anyLong(), anyLong());
        verify(chunkMapper).deleteByArticle(1L, 7L);
        verify(folderMapper).deleteByArticle(1L, 7L);
        verify(tagService).replaceArticleTags(7L, 1L, List.of());
        verify(articleMapper).softDelete(1L, 7L);
    }

    @Test
    void deleteTeamArticleRequiresManagerOrOwner() {
        when(articleMapper.findById(2L)).thenReturn(article(2L, 8L, 9L));
        when(teamService.isMember(7L, 9L)).thenReturn(true);
        when(teamService.requireMember(7L, 9L)).thenReturn(access("MEMBER"));

        BizException forbidden = assertThrows(BizException.class, () -> service.delete(7L, 2L));
        assertEquals(ErrorCode.FORBIDDEN, forbidden.getErrorCode());
        verify(chunkMapper, never()).findByArticle(2L, 8L);
        verify(articleMapper, never()).softDelete(2L, 7L);

        when(teamService.requireMember(7L, 9L)).thenReturn(access("ADMIN"));
        when(chunkMapper.findByArticle(2L, 8L)).thenReturn(List.of(chunk(20L, 2L, 8L)));

        service.delete(7L, 2L);

        verify(vectorStore).delete(8L, 20L);
        verify(vectorStore).removeFromTeam(9L, 20L);
        verify(teamTaxonomyService).clearArticleTaxonomy(9L, 2L);
        verify(chunkMapper).deleteByArticle(2L, 8L);
        verify(folderMapper).deleteByArticle(2L, 8L);
        verify(tagService).replaceArticleTags(8L, 2L, List.of());
        verify(articleMapper).softDelete(2L, 8L);

        when(articleMapper.findById(3L)).thenReturn(article(3L, 7L, 9L));
        when(teamService.requireMember(7L, 9L)).thenReturn(access("MEMBER"));
        when(chunkMapper.findByArticle(3L, 7L)).thenReturn(List.of());

        service.delete(7L, 3L);

        verify(teamTaxonomyService).clearArticleTaxonomy(9L, 3L);
        verify(articleMapper).softDelete(3L, 7L);
    }

    @Test
    void deleteByUrlNormalizesAndDelegatesOnlyWhenFound() {
        service.deleteByUrl(7L, null);
        service.deleteByUrl(7L, "  ");
        service.deleteByUrl(7L, "not a url");
        verify(articleMapper, never()).findByUserAndUrlHash(anyLong(), anyString());

        UrlNormalizer.Normalized normalized =
                UrlNormalizer.normalize("https://example.com/article?utm_source=x");
        String hash = normalized.urlHash();
        when(articleMapper.findByUserAndUrlHash(7L, hash)).thenReturn(null);

        service.deleteByUrl(7L, "https://example.com/article?utm_source=x");

        verify(articleMapper, never()).findById(anyLong());

        when(articleMapper.findByUserAndUrlHash(7L, hash)).thenReturn(article(55L, 7L, null));
        when(articleMapper.findById(55L)).thenReturn(article(55L, 7L, null));
        when(chunkMapper.findByArticle(55L, 7L)).thenReturn(List.of());

        service.deleteByUrl(7L, "https://example.com/article?utm_source=x");

        verify(chunkMapper).deleteByArticle(55L, 7L);
        verify(folderMapper).deleteByArticle(55L, 7L);
        verify(articleMapper).softDelete(55L, 7L);
    }

    @Test
    void shareToTeamLinksChunksAndRecordsAudit() {
        when(articleMapper.findByIdAndUser(1L, 7L)).thenReturn(article(1L, 7L, null));
        when(chunkMapper.findByArticle(1L, 7L))
                .thenReturn(List.of(chunk(10L, 1L, 7L), chunk(11L, 1L, 7L)));

        service.shareToTeam(7L, 1L, 9L);

        verify(teamService).requireMember(7L, 9L);
        verify(articleMapper).linkTeam(1L, 7L, 9L);
        verify(vectorStore).addToTeam(9L, 10L);
        verify(vectorStore).addToTeam(9L, 11L);
        verify(teamAuditService).record(
                eq(9L), eq(7L), eq("ARTICLE_SHARE"), eq("ARTICLE"), eq(1L),
                eq(Map.of("ownerUserId", 7L)));
    }

    @Test
    void shareToTeamRejectsMissingAlreadySharedAndOtherTeam() {
        BizException missing = assertThrows(BizException.class,
                () -> service.shareToTeam(7L, 404L, 9L));
        assertEquals(ErrorCode.ARTICLE_NOT_FOUND, missing.getErrorCode());
        verify(teamService, never()).requireMember(anyLong(), anyLong());

        when(articleMapper.findByIdAndUser(2L, 7L)).thenReturn(article(2L, 7L, 9L));
        service.shareToTeam(7L, 2L, 9L);
        verify(articleMapper, never()).linkTeam(2L, 7L, 9L);

        when(articleMapper.findByIdAndUser(3L, 7L)).thenReturn(article(3L, 7L, 8L));
        BizException conflict = assertThrows(BizException.class,
                () -> service.shareToTeam(7L, 3L, 9L));
        assertEquals(ErrorCode.CONFLICT, conflict.getErrorCode());
        verify(articleMapper, never()).linkTeam(3L, 7L, 9L);
        verifyNoInteractions(vectorStore, teamAuditService);
    }

    @Test
    void unshareFromTeamByOwnerRemovesVectorsClearsTaxonomyAndAudits() {
        when(articleMapper.findById(1L)).thenReturn(article(1L, 7L, 9L));
        when(teamService.requireMember(7L, 9L)).thenReturn(access("MEMBER"));
        when(chunkMapper.findByArticle(1L, 7L))
                .thenReturn(List.of(chunk(10L, 1L, 7L), chunk(11L, 1L, 7L)));

        service.unshareFromTeam(7L, 1L);

        verify(articleMapper).unlinkTeam(1L, 9L);
        verify(teamTaxonomyService).clearArticleTaxonomy(9L, 1L);
        verify(vectorStore).removeFromTeam(9L, 10L);
        verify(vectorStore).removeFromTeam(9L, 11L);
        verify(teamAuditService).record(
                eq(9L), eq(7L), eq("ARTICLE_UNSHARE"), eq("ARTICLE"), eq(1L),
                eq(Map.of("ownerUserId", 7L)));
    }

    @Test
    void unshareFromTeamByManagerAndRejections() {
        when(articleMapper.findById(2L)).thenReturn(article(2L, 8L, 9L));
        when(teamService.requireMember(7L, 9L)).thenReturn(access("MEMBER"));

        BizException forbidden = assertThrows(BizException.class,
                () -> service.unshareFromTeam(7L, 2L));
        assertEquals(ErrorCode.FORBIDDEN, forbidden.getErrorCode());
        verify(articleMapper, never()).unlinkTeam(2L, 9L);
        verify(chunkMapper, never()).findByArticle(2L, 8L);

        when(teamService.requireMember(7L, 9L)).thenReturn(access("ADMIN"));
        when(chunkMapper.findByArticle(2L, 8L)).thenReturn(List.of(chunk(20L, 2L, 8L)));

        service.unshareFromTeam(7L, 2L);

        verify(articleMapper).unlinkTeam(2L, 9L);
        verify(teamTaxonomyService).clearArticleTaxonomy(9L, 2L);
        verify(vectorStore).removeFromTeam(9L, 20L);
        verify(teamAuditService).record(
                eq(9L), eq(7L), eq("ARTICLE_UNSHARE"), eq("ARTICLE"), eq(2L),
                eq(Map.of("ownerUserId", 8L)));

        when(articleMapper.findById(3L)).thenReturn(article(3L, 8L, null));
        service.unshareFromTeam(7L, 3L);
        verify(articleMapper, never()).unlinkTeam(eq(3L), anyLong());
        verify(teamService, never()).requireMember(7L, 3L);

        BizException missing = assertThrows(BizException.class,
                () -> service.unshareFromTeam(7L, 404L));
        assertEquals(ErrorCode.ARTICLE_NOT_FOUND, missing.getErrorCode());
    }

    @Test
    void unshareAllFromTeamUnlinksAndClearsVectorStore() {
        service.unshareAllFromTeam(9L);

        verify(articleMapper).unlinkAllFromTeam(9L);
        verify(vectorStore).clearTeam(9L);
    }
}
