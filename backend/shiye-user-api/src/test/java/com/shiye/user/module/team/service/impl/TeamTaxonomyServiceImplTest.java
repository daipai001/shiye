package com.shiye.user.module.team.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.user.module.article.domain.entity.ArticleEntity;
import com.shiye.user.module.article.domain.vo.ArticleFolderVO;
import com.shiye.user.module.article.service.ArticleTeamAccessService;
import com.shiye.user.module.tag.domain.vo.TagVO;
import com.shiye.user.module.team.domain.dto.ArticleTeamFolderRequest;
import com.shiye.user.module.team.domain.dto.ArticleTeamTagRequest;
import com.shiye.user.module.team.domain.dto.TeamFolderRequest;
import com.shiye.user.module.team.domain.dto.TeamTagRequest;
import com.shiye.user.module.team.domain.entity.TeamFolderEntity;
import com.shiye.user.module.team.domain.entity.TeamFolderRow;
import com.shiye.user.module.team.domain.entity.TeamTagEntity;
import com.shiye.user.module.team.domain.entity.TeamTagRow;
import com.shiye.user.module.team.domain.vo.TeamFolderOptionVO;
import com.shiye.user.module.team.domain.vo.TeamTagOptionVO;
import com.shiye.user.module.team.domain.vo.TeamTaxonomyOptionsVO;
import com.shiye.user.module.team.domain.vo.TeamVO;
import com.shiye.user.module.team.mapper.TeamFolderMapper;
import com.shiye.user.module.team.mapper.TeamTagMapper;
import com.shiye.user.module.team.service.TeamService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TeamTaxonomyServiceImplTest {

    private final TeamTagMapper tagMapper = mock(TeamTagMapper.class);
    private final TeamFolderMapper folderMapper = mock(TeamFolderMapper.class);
    private final TeamService teamService = mock(TeamService.class);
    private final ArticleTeamAccessService articleAccessService =
            mock(ArticleTeamAccessService.class);
    private final TeamTaxonomyServiceImpl service = new TeamTaxonomyServiceImpl(
            tagMapper, folderMapper, teamService, articleAccessService);

    private TeamTagEntity tagEntity(long id, long teamId, String name, String color,
                                    String normalizedName) {
        TeamTagEntity entity = new TeamTagEntity();
        entity.setId(id);
        entity.setTeamId(teamId);
        entity.setName(name);
        entity.setColor(color);
        entity.setNormalizedName(normalizedName);
        return entity;
    }

    private TeamFolderEntity folderEntity(long id, long teamId, String name, Integer count) {
        TeamFolderEntity entity = new TeamFolderEntity();
        entity.setId(id);
        entity.setTeamId(teamId);
        entity.setName(name);
        entity.setArticleCount(count);
        return entity;
    }

    private TeamTagRow tagRow(Long articleId, long tagId, String name, String color,
                              Integer count) {
        TeamTagRow row = new TeamTagRow();
        row.setArticleId(articleId);
        row.setTagId(tagId);
        row.setName(name);
        row.setColor(color);
        row.setArticleCount(count);
        return row;
    }

    private TeamFolderRow folderRow(Long articleId, long folderId, String name) {
        TeamFolderRow row = new TeamFolderRow();
        row.setArticleId(articleId);
        row.setFolderId(folderId);
        row.setName(name);
        return row;
    }

    private ArticleEntity teamArticle(long id, long teamId) {
        ArticleEntity article = new ArticleEntity();
        article.setId(id);
        article.setTeamId(teamId);
        return article;
    }

    @Test
    void listsTagsAndFoldersWithCounts() {
        when(tagMapper.listWithCounts(9L)).thenReturn(List.of(
                tagRow(null, 5L, "RAG", "#111111", null),
                tagRow(null, 6L, "LLM", "#222222", 3)));
        when(folderMapper.listWithCounts(9L)).thenReturn(List.of(
                folderEntity(6L, 9L, "Research", null),
                folderEntity(7L, 9L, "Notes", 2)));

        List<TagVO> tags = service.tags(7L, 9L);
        List<ArticleFolderVO> folders = service.folders(7L, 9L);

        assertEquals(2, tags.size());
        assertEquals("5", tags.get(0).id());
        assertEquals("RAG", tags.get(0).name());
        assertEquals(0L, tags.get(0).articleCount());
        assertEquals(3L, tags.get(1).articleCount());
        assertEquals("Research", folders.get(0).path());
        assertEquals(0L, folders.get(0).articleCount());
        assertEquals(2L, folders.get(1).articleCount());
        verify(teamService, times(2)).requireMember(7L, 9L);
    }

    @Test
    void createTagNormalizesNameAndColor() {
        when(tagMapper.insert(any(TeamTagEntity.class))).thenAnswer(invocation -> {
            TeamTagEntity tag = invocation.getArgument(0);
            tag.setId(10L);
            return 1;
        });

        TagVO first = service.createTag(7L, 9L,
                new TeamTagRequest("  #RAG   Notes  ", "#12AB34"));
        TagVO second = service.createTag(7L, 9L,
                new TeamTagRequest("Fallback Color", "red"));

        assertEquals("10", first.id());
        assertEquals("RAG Notes", first.name());
        assertEquals("#12AB34", first.color());
        assertEquals(0L, first.articleCount());
        assertTrue(second.color().matches("^#[0-9a-f]{6}$"));

        ArgumentCaptor<TeamTagEntity> captor = ArgumentCaptor.forClass(TeamTagEntity.class);
        verify(tagMapper, times(2)).insert(captor.capture());
        TeamTagEntity inserted = captor.getAllValues().get(0);
        assertEquals("RAG Notes", inserted.getName());
        assertEquals("rag notes", inserted.getNormalizedName());
        assertEquals("#12AB34", inserted.getColor());
        assertEquals(9L, inserted.getTeamId());
        assertEquals(7L, inserted.getCreatedBy());
        verify(teamService, times(2)).requireMember(7L, 9L);
    }

    @Test
    void createTagReturnsExistingWithoutInsert() {
        when(tagMapper.findByNormalizedName(9L, "rag"))
                .thenReturn(tagEntity(5L, 9L, "RAG", "#111111", "rag"));

        TagVO reused = service.createTag(7L, 9L, new TeamTagRequest("RAG", null));

        assertEquals("5", reused.id());
        assertEquals("RAG", reused.name());
        verify(tagMapper, never()).insert(any(TeamTagEntity.class));
    }

    @Test
    void createTagRecoversFromDuplicateKeyInsert() {
        TeamTagEntity saved = tagEntity(6L, 9L, "Vector", "#222222", "vector");
        when(tagMapper.findByNormalizedName(9L, "vector")).thenReturn(null, saved);
        when(tagMapper.insert(any(TeamTagEntity.class)))
                .thenThrow(new DuplicateKeyException("dup"));

        TagVO result = service.createTag(7L, 9L, new TeamTagRequest("Vector", null));

        assertEquals("6", result.id());
        assertEquals("Vector", result.name());
        verify(tagMapper, times(2)).findByNormalizedName(9L, "vector");
    }

    @Test
    void createTagRejectsBlankNameAndUnrecoverableDuplicate() {
        BizException blank = assertThrows(BizException.class,
                () -> service.createTag(7L, 9L, new TeamTagRequest(" ## ", null)));
        assertEquals(ErrorCode.VALIDATION_ERROR, blank.getErrorCode());

        when(tagMapper.insert(any(TeamTagEntity.class)))
                .thenThrow(new DuplicateKeyException("dup"));
        BizException conflict = assertThrows(BizException.class,
                () -> service.createTag(7L, 9L, new TeamTagRequest("broken", null)));
        assertEquals(ErrorCode.CONFLICT, conflict.getErrorCode());
    }

    @Test
    void updateTagNormalizesAndKeepsOrChangesColor() {
        TeamTagEntity tag = tagEntity(10L, 9L, "Old", "#111111", "old");
        when(tagMapper.findByIdAndTeam(10L, 9L)).thenReturn(tag);
        when(tagMapper.findByNormalizedName(9L, "new tag")).thenReturn(tag);

        TagVO kept = service.updateTag(7L, 9L, 10L, new TeamTagRequest(" New  Tag ", " "));

        assertEquals("10", kept.id());
        assertEquals("New Tag", kept.name());
        assertEquals("#111111", kept.color());
        verify(tagMapper).update(10L, 9L, "New Tag", "new tag", "#111111");
        verify(teamService).requireManager(7L, 9L);

        TeamTagEntity other = tagEntity(11L, 9L, "Old2", "#111111", "old2");
        when(tagMapper.findByIdAndTeam(11L, 9L)).thenReturn(other);
        when(tagMapper.findByNormalizedName(9L, "new2")).thenReturn(null);

        TagVO changed = service.updateTag(7L, 9L, 11L,
                new TeamTagRequest("New2", "#222222"));

        assertEquals("#222222", changed.color());
        verify(tagMapper).update(11L, 9L, "New2", "new2", "#222222");
    }

    @Test
    void updateTagRejectsMissingBlankAndDuplicateName() {
        BizException missing = assertThrows(BizException.class,
                () -> service.updateTag(7L, 9L, 404L, new TeamTagRequest("Name", null)));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        TeamTagEntity tag = tagEntity(10L, 9L, "Old", "#111111", "old");
        when(tagMapper.findByIdAndTeam(10L, 9L)).thenReturn(tag);
        BizException blank = assertThrows(BizException.class,
                () -> service.updateTag(7L, 9L, 10L, new TeamTagRequest(" # ", null)));
        assertEquals(ErrorCode.VALIDATION_ERROR, blank.getErrorCode());

        when(tagMapper.findByNormalizedName(9L, "dup"))
                .thenReturn(tagEntity(11L, 9L, "Dup", "#222222", "dup"));
        BizException conflict = assertThrows(BizException.class,
                () -> service.updateTag(7L, 9L, 10L, new TeamTagRequest("Dup", null)));
        assertEquals(ErrorCode.CONFLICT, conflict.getErrorCode());
        verify(tagMapper, never()).update(
                anyLong(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void deleteTagRemovesRelationsAndRejectsMissing() {
        BizException missing = assertThrows(BizException.class,
                () -> service.deleteTag(7L, 9L, 404L));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(tagMapper.findByIdAndTeam(10L, 9L))
                .thenReturn(tagEntity(10L, 9L, "RAG", "#111111", "rag"));
        service.deleteTag(7L, 9L, 10L);

        verify(teamService, times(2)).requireManager(7L, 9L);
        verify(tagMapper).deleteArticleTags(10L, 9L);
        verify(tagMapper).delete(10L, 9L);
    }

    @Test
    void addArticleTagByIdValidatesArticleAndTag() {
        when(articleAccessService.requireTeamArticle(7L, 100L))
                .thenReturn(teamArticle(100L, 9L));
        BizException missing = assertThrows(BizException.class,
                () -> service.addArticleTag(7L, 100L,
                        new ArticleTeamTagRequest("5", null, null)));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(tagMapper.findByIdAndTeam(5L, 9L))
                .thenReturn(tagEntity(5L, 9L, "RAG", "#111111", "rag"));
        TagVO result = service.addArticleTag(7L, 100L,
                new ArticleTeamTagRequest("5", null, null));

        assertEquals("5", result.id());
        verify(tagMapper).insertArticleTag(100L, 9L, 5L, 7L);
    }

    @Test
    void addArticleTagByNameCreatesAndRejectsMissingFields() {
        when(articleAccessService.requireTeamArticle(7L, 100L))
                .thenReturn(teamArticle(100L, 9L));
        when(tagMapper.insert(any(TeamTagEntity.class))).thenAnswer(invocation -> {
            TeamTagEntity tag = invocation.getArgument(0);
            tag.setId(12L);
            return 1;
        });

        TagVO created = service.addArticleTag(7L, 100L,
                new ArticleTeamTagRequest(null, "#New Tag", "#123456"));

        assertEquals("12", created.id());
        assertEquals("New Tag", created.name());
        verify(tagMapper).insertArticleTag(100L, 9L, 12L, 7L);

        BizException missing = assertThrows(BizException.class,
                () -> service.addArticleTag(7L, 100L,
                        new ArticleTeamTagRequest(" ", null, null)));
        assertEquals(ErrorCode.VALIDATION_ERROR, missing.getErrorCode());
    }

    @Test
    void removeArticleTagAndFolderDelegateWithArticleTeam() {
        when(articleAccessService.requireTeamArticle(7L, 100L))
                .thenReturn(teamArticle(100L, 9L));

        service.removeArticleTag(7L, 100L, 5L);
        service.removeArticleFolder(7L, 100L, 6L);

        verify(tagMapper).deleteArticleTag(100L, 5L, 9L);
        verify(folderMapper).deleteArticleFolder(100L, 6L, 9L);
        verify(articleAccessService, times(2)).requireTeamArticle(7L, 100L);
    }

    @Test
    void createFolderReusesExistingByName() {
        when(folderMapper.findByName(9L, "Existing"))
                .thenReturn(folderEntity(3L, 9L, "Existing", 2));

        ArticleFolderVO reused = service.createFolder(7L, 9L,
                new TeamFolderRequest("  Existing  "));

        assertEquals("3", reused.id());
        assertEquals("Existing", reused.path());
        assertEquals(2L, reused.articleCount());
        verify(folderMapper, never()).insert(any(TeamFolderEntity.class));
        verify(teamService).requireMember(7L, 9L);
    }

    @Test
    void createFolderNormalizesTruncatesAndInserts() {
        when(folderMapper.insert(any(TeamFolderEntity.class))).thenAnswer(invocation -> {
            TeamFolderEntity folder = invocation.getArgument(0);
            folder.setId(8L);
            return 1;
        });

        ArticleFolderVO created = service.createFolder(7L, 9L,
                new TeamFolderRequest("  " + "f".repeat(70) + "  "));

        assertEquals("8", created.id());
        assertEquals("f".repeat(64), created.path());
        assertEquals(0L, created.articleCount());
        verify(teamService).requireMember(7L, 9L);
    }

    @Test
    void createFolderRejectsBlankAndHandlesConcurrency() {
        BizException blank = assertThrows(BizException.class,
                () -> service.createFolder(7L, 9L, new TeamFolderRequest("   ")));
        assertEquals(ErrorCode.VALIDATION_ERROR, blank.getErrorCode());

        TeamFolderEntity saved = folderEntity(9L, 9L, "Dup", null);
        when(folderMapper.findByName(9L, "Dup")).thenReturn(null, saved);
        when(folderMapper.insert(any(TeamFolderEntity.class)))
                .thenThrow(new DuplicateKeyException("dup"));

        ArticleFolderVO recovered = service.createFolder(7L, 9L, new TeamFolderRequest("Dup"));
        assertEquals("9", recovered.id());

        BizException conflict = assertThrows(BizException.class,
                () -> service.createFolder(7L, 9L, new TeamFolderRequest("Broken")));
        assertEquals(ErrorCode.CONFLICT, conflict.getErrorCode());
    }

    @Test
    void updateFolderNormalizesAndUpdates() {
        TeamFolderEntity folder = folderEntity(6L, 9L, "Old", 1);
        when(folderMapper.findByIdAndTeam(6L, 9L)).thenReturn(folder);
        when(folderMapper.findByName(9L, "New Folder")).thenReturn(folder);

        ArticleFolderVO result = service.updateFolder(7L, 9L, 6L,
                new TeamFolderRequest("  New   Folder "));

        assertEquals("6", result.id());
        assertEquals("New Folder", result.path());
        verify(folderMapper).update(6L, 9L, "New Folder");
        verify(teamService).requireManager(7L, 9L);
    }

    @Test
    void updateFolderRejectsMissingBlankAndDuplicateName() {
        BizException missing = assertThrows(BizException.class,
                () -> service.updateFolder(7L, 9L, 404L, new TeamFolderRequest("Name")));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        TeamFolderEntity folder = folderEntity(6L, 9L, "Old", 1);
        when(folderMapper.findByIdAndTeam(6L, 9L)).thenReturn(folder);
        BizException blank = assertThrows(BizException.class,
                () -> service.updateFolder(7L, 9L, 6L, new TeamFolderRequest("   ")));
        assertEquals(ErrorCode.VALIDATION_ERROR, blank.getErrorCode());

        when(folderMapper.findByName(9L, "Dup"))
                .thenReturn(folderEntity(7L, 9L, "Dup", 0));
        BizException conflict = assertThrows(BizException.class,
                () -> service.updateFolder(7L, 9L, 6L, new TeamFolderRequest("Dup")));
        assertEquals(ErrorCode.CONFLICT, conflict.getErrorCode());
        verify(folderMapper, never()).update(anyLong(), anyLong(), anyString());
    }

    @Test
    void deleteFolderRemovesRelationsAndRejectsMissing() {
        BizException missing = assertThrows(BizException.class,
                () -> service.deleteFolder(7L, 9L, 404L));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(folderMapper.findByIdAndTeam(6L, 9L))
                .thenReturn(folderEntity(6L, 9L, "Research", 0));
        service.deleteFolder(7L, 9L, 6L);

        verify(teamService, times(2)).requireManager(7L, 9L);
        verify(folderMapper).deleteArticleFolders(6L, 9L);
        verify(folderMapper).delete(6L, 9L);
    }

    @Test
    void addArticleFolderByIdValidatesArticleAndFolder() {
        when(articleAccessService.requireTeamArticle(7L, 100L))
                .thenReturn(teamArticle(100L, 9L));
        BizException missing = assertThrows(BizException.class,
                () -> service.addArticleFolder(7L, 100L,
                        new ArticleTeamFolderRequest("6", null)));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(folderMapper.findByIdAndTeam(6L, 9L))
                .thenReturn(folderEntity(6L, 9L, "Research", 2));
        ArticleFolderVO result = service.addArticleFolder(7L, 100L,
                new ArticleTeamFolderRequest("6", null));

        assertEquals("6", result.id());
        assertEquals("Research", result.path());
        assertEquals(2L, result.articleCount());
        verify(folderMapper).insertArticleFolder(100L, 9L, 6L, 7L);
    }

    @Test
    void addArticleFolderByNameCreatesAndRejectsMissingFields() {
        when(articleAccessService.requireTeamArticle(7L, 100L))
                .thenReturn(teamArticle(100L, 9L));
        when(folderMapper.insert(any(TeamFolderEntity.class))).thenAnswer(invocation -> {
            TeamFolderEntity folder = invocation.getArgument(0);
            folder.setId(13L);
            return 1;
        });

        ArticleFolderVO created = service.addArticleFolder(7L, 100L,
                new ArticleTeamFolderRequest(null, "  New   Folder "));

        assertEquals("13", created.id());
        assertEquals("New Folder", created.path());
        verify(folderMapper).insertArticleFolder(100L, 9L, 13L, 7L);

        BizException missing = assertThrows(BizException.class,
                () -> service.addArticleFolder(7L, 100L,
                        new ArticleTeamFolderRequest(" ", null)));
        assertEquals(ErrorCode.VALIDATION_ERROR, missing.getErrorCode());
    }

    @Test
    void tagsAndFoldersByArticleIdsGroupAndShortCircuitEmpty() {
        assertTrue(service.tagsByArticleIds(7L, 9L, null).isEmpty());
        assertTrue(service.tagsByArticleIds(7L, 9L, List.of()).isEmpty());
        assertTrue(service.foldersByArticleIds(7L, 9L, null).isEmpty());
        assertTrue(service.foldersByArticleIds(7L, 9L, List.of()).isEmpty());
        verify(teamService, never()).requireMember(anyLong(), anyLong());

        when(tagMapper.findByArticleIds(9L, List.of(100L, 101L))).thenReturn(List.of(
                tagRow(100L, 5L, "RAG", "#111111", null),
                tagRow(100L, 6L, "LLM", "#222222", null),
                tagRow(101L, 5L, "RAG", "#111111", null)));
        when(folderMapper.findByArticleIds(9L, List.of(100L, 101L))).thenReturn(List.of(
                folderRow(100L, 6L, "Research"),
                folderRow(101L, 7L, "Notes")));

        Map<Long, List<TagVO>> tags = service.tagsByArticleIds(7L, 9L, List.of(100L, 101L));
        Map<Long, List<ArticleFolderVO>> folders =
                service.foldersByArticleIds(7L, 9L, List.of(100L, 101L));

        assertEquals(2, tags.get(100L).size());
        assertEquals("RAG", tags.get(100L).get(0).name());
        assertEquals(0L, tags.get(100L).get(0).articleCount());
        assertEquals(1, tags.get(101L).size());
        assertEquals("Research", folders.get(100L).get(0).path());
        assertEquals("7", folders.get(101L).get(0).id());
        verify(teamService, times(2)).requireMember(7L, 9L);
    }

    @Test
    void findArticleIdsByTagAndFolderDelegatesAfterMembership() {
        when(tagMapper.findArticleIdsByTag(9L, 5L)).thenReturn(List.of(100L, 102L));
        when(folderMapper.findArticleIdsByFolder(9L, 6L)).thenReturn(List.of(101L));

        assertEquals(List.of(100L, 102L), service.findArticleIdsByTag(7L, 9L, 5L));
        assertEquals(List.of(101L), service.findArticleIdsByFolder(7L, 9L, 6L));
        verify(teamService, times(2)).requireMember(7L, 9L);
    }

    @Test
    void clearAndDeleteTeamTaxonomyRemoveRelations() {
        service.clearArticleTaxonomy(9L, 100L);
        service.deleteTeamTaxonomy(9L);

        verify(tagMapper).deleteArticleRelations(100L, 9L);
        verify(folderMapper).deleteArticleRelations(100L, 9L);
        verify(tagMapper).deleteAllArticleRelations(9L);
        verify(tagMapper).deleteAll(9L);
        verify(folderMapper).deleteAllArticleRelations(9L);
        verify(folderMapper).deleteAll(9L);
    }

    @Test
    void optionsAggregatesTeamTaxonomy() {
        TeamVO team = new TeamVO("9", "Team A", "7", "OWNER", "ACTIVE",
                3L, 10000L, BigDecimal.ZERO, null);
        when(teamService.myTeams(7L)).thenReturn(List.of(team));
        when(tagMapper.listWithCounts(9L))
                .thenReturn(List.of(tagRow(null, 5L, "RAG", "#111111", 1)));
        when(folderMapper.listWithCounts(9L))
                .thenReturn(List.of(folderEntity(6L, 9L, "Research", 1)));

        TeamTaxonomyOptionsVO options = service.options(7L);

        assertEquals(1, options.tags().size());
        TeamTagOptionVO tagOption = options.tags().get(0);
        assertEquals("5", tagOption.id());
        assertEquals("RAG", tagOption.name());
        assertEquals("9", tagOption.teamId());
        assertEquals("Team A", tagOption.teamName());
        assertEquals(1, options.folders().size());
        TeamFolderOptionVO folderOption = options.folders().get(0);
        assertEquals("Research", folderOption.name());
        assertEquals("9", folderOption.teamId());
        assertEquals("Team A", folderOption.teamName());
        verify(teamService, times(2)).requireMember(7L, 9L);
    }

    @Test
    void teamIdLookupsReturnOwnerTeamOrThrow() {
        when(tagMapper.findTeamId(5L)).thenReturn(9L);
        when(folderMapper.findTeamId(6L)).thenReturn(9L);
        when(tagMapper.findTeamId(404L)).thenReturn(null);
        when(folderMapper.findTeamId(404L)).thenReturn(null);

        assertEquals(9L, service.teamIdForTag(5L));
        assertEquals(9L, service.teamIdForFolder(6L));

        BizException tagMissing = assertThrows(BizException.class,
                () -> service.teamIdForTag(404L));
        assertEquals(ErrorCode.NOT_FOUND, tagMissing.getErrorCode());
        BizException folderMissing = assertThrows(BizException.class,
                () -> service.teamIdForFolder(404L));
        assertEquals(ErrorCode.NOT_FOUND, folderMissing.getErrorCode());
    }
}
