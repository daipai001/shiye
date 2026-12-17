package com.shiye.user.module.tag.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.user.module.tag.domain.dto.TagUpdateRequest;
import com.shiye.user.module.tag.domain.entity.TagEntity;
import com.shiye.user.module.tag.domain.entity.TagRow;
import com.shiye.user.module.tag.domain.vo.TagVO;
import com.shiye.user.module.tag.mapper.TagMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TagServiceImplTest {

    private final TagMapper tagMapper = mock(TagMapper.class);
    private final TagServiceImpl service = new TagServiceImpl(tagMapper);

    @Test
    void listMapsRowsIncludingNullCounts() {
        when(tagMapper.listWithCounts(9L)).thenReturn(List.of(
                row(1L, null, "Java", "#3b82f6", 3),
                row(2L, null, "SQL", "#10b981", null)));

        List<TagVO> tags = service.list(9L);

        assertEquals(2, tags.size());
        assertEquals("1", tags.get(0).id());
        assertEquals("Java", tags.get(0).name());
        assertEquals("#3b82f6", tags.get(0).color());
        assertEquals(3, tags.get(0).articleCount());
        assertEquals(0, tags.get(1).articleCount());
    }

    @Test
    void replaceArticleTagsDeduplicatesNormalizesAndCreatesMissingTags() {
        TagEntity existing = tag(1L, "Java", "#3b82f6");
        when(tagMapper.findByNormalizedName(9L, "java")).thenReturn(existing);
        when(tagMapper.findByNormalizedName(9L, "new tag")).thenReturn(null);
        doAnswer(invocation -> {
            TagEntity created = invocation.getArgument(0);
            created.setId(2L);
            return 1;
        }).when(tagMapper).insert(any(TagEntity.class));

        service.replaceArticleTags(9L, 10L,
                List.of(" #Java ", "java", "  ", " #New   Tag ", "NEW TAG"));

        verify(tagMapper).deleteArticleTags(10L, 9L);
        verify(tagMapper).insertArticleTag(10L, 1L, 9L);
        verify(tagMapper).insertArticleTag(10L, 2L, 9L);
        ArgumentCaptor<TagEntity> saved = ArgumentCaptor.forClass(TagEntity.class);
        verify(tagMapper).insert(saved.capture());
        assertEquals("New Tag", saved.getValue().getName());
        assertEquals("new tag", saved.getValue().getNormalizedName());
        assertEquals(9L, saved.getValue().getUserId());
    }

    @Test
    void replaceArticleTagsWithEmptyListOnlyClearsRelations() {
        service.replaceArticleTags(9L, 10L, null);
        service.replaceArticleTags(9L, 10L, List.of());

        verify(tagMapper, org.mockito.Mockito.times(2)).deleteArticleTags(10L, 9L);
        verify(tagMapper, never()).insertArticleTag(any(Long.class), any(Long.class), any(Long.class));
    }

    @Test
    void replaceArticleTagsReusesTagAfterDuplicateKey() {
        TagEntity existing = tag(5L, "Dup", "#3b82f6");
        when(tagMapper.findByNormalizedName(9L, "dup")).thenReturn(null, existing);
        when(tagMapper.insert(any(TagEntity.class))).thenThrow(new DuplicateKeyException("dup"));

        service.replaceArticleTags(9L, 10L, List.of("Dup"));

        verify(tagMapper).insertArticleTag(10L, 5L, 9L);
    }

    @Test
    void byArticleIdsGroupsRowsAndShortCircuitsEmptyInput() {
        assertTrue(service.byArticleIds(9L, null).isEmpty());
        assertTrue(service.byArticleIds(9L, List.of()).isEmpty());

        when(tagMapper.findByArticleIds(9L, List.of(1L, 2L))).thenReturn(List.of(
                row(1L, 1L, "Java", "#111111", null),
                row(2L, 1L, "SQL", "#222222", null),
                row(3L, 2L, "RAG", "#333333", null)));

        Map<Long, List<TagVO>> grouped = service.byArticleIds(9L, List.of(1L, 2L));

        assertEquals(2, grouped.size());
        assertEquals(2, grouped.get(1L).size());
        assertEquals("SQL", grouped.get(1L).get(1).name());
        assertEquals("RAG", grouped.get(2L).get(0).name());
    }

    @Test
    void createOrGetValidatesNameAndReturnsExisting() {
        BizException blank = assertThrows(BizException.class, () -> service.createOrGet(9L, " # ", null));
        assertEquals(ErrorCode.VALIDATION_ERROR, blank.getErrorCode());
        assertThrows(BizException.class, () -> service.createOrGet(9L, null, null));

        when(tagMapper.findByNormalizedName(9L, "java")).thenReturn(tag(1L, "Java", "#3b82f6"));
        assertEquals("1", service.createOrGet(9L, " Java ", null).id());
        verify(tagMapper, never()).insert(any(TagEntity.class));
    }

    @Test
    void createOrGetInsertsNewTagWithValidatedColorAndTruncatedName() {
        when(tagMapper.findByNormalizedName(eq(9L), any())).thenReturn(null);
        doAnswer(invocation -> {
            TagEntity created = invocation.getArgument(0);
            created.setId(4L);
            return 1;
        }).when(tagMapper).insert(any(TagEntity.class));

        TagVO validColor = service.createOrGet(9L, "  #My   Tag ", "#abcdef");

        assertEquals("4", validColor.id());
        ArgumentCaptor<TagEntity> saved = ArgumentCaptor.forClass(TagEntity.class);
        verify(tagMapper).insert(saved.capture());
        assertEquals("My Tag", saved.getValue().getName());
        assertEquals("my tag", saved.getValue().getNormalizedName());
        assertEquals("#abcdef", saved.getValue().getColor());

        String longName = "a".repeat(80);
        service.createOrGet(9L, longName, "not-a-color");
        verify(tagMapper, org.mockito.Mockito.times(2)).insert(saved.capture());
        TagEntity second = saved.getValue();
        assertEquals(64, second.getName().length());
        assertTrue(second.getColor().matches("^#[0-9a-f]{6}$"));
    }

    @Test
    void createOrGetHandlesDuplicateKeyAndCreationFailure() {
        when(tagMapper.findByNormalizedName(9L, "dup")).thenReturn(null, null);
        when(tagMapper.insert(any(TagEntity.class))).thenThrow(new DuplicateKeyException("dup"));
        BizException conflict = assertThrows(BizException.class, () -> service.createOrGet(9L, "Dup", null));
        assertEquals(ErrorCode.CONFLICT, conflict.getErrorCode());

        TagEntity existing = tag(7L, "Dup", "#3b82f6");
        when(tagMapper.findByNormalizedName(9L, "dup")).thenReturn(null, existing);
        assertEquals("7", service.createOrGet(9L, "Dup", null).id());
    }

    @Test
    void updateKeepsDefaultsRejectsConflictsAndPersists() {
        when(tagMapper.findByIdAndUser(1L, 9L)).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class,
                () -> service.update(9L, 1L, new TagUpdateRequest("Java", null))).getErrorCode());

        TagEntity tag = tag(1L, "Java", "#3b82f6");
        when(tagMapper.findByIdAndUser(1L, 9L)).thenReturn(tag);
        when(tagMapper.findByNormalizedName(9L, "java")).thenReturn(tag);

        TagVO unchanged = service.update(9L, 1L, new TagUpdateRequest(null, null));

        assertEquals("Java", unchanged.name());
        assertEquals("#3b82f6", unchanged.color());
        verify(tagMapper).update(1L, 9L, "Java", "java", "#3b82f6");

        assertEquals(ErrorCode.VALIDATION_ERROR, assertThrows(BizException.class,
                () -> service.update(9L, 1L, new TagUpdateRequest(" # ", null))).getErrorCode());

        when(tagMapper.findByNormalizedName(9L, "sql")).thenReturn(tag(2L, "SQL", "#222222"));
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class,
                () -> service.update(9L, 1L, new TagUpdateRequest("#SQL", "#00ff00"))).getErrorCode());

        when(tagMapper.findByNormalizedName(9L, "backend")).thenReturn(null);
        TagVO updated = service.update(9L, 1L, new TagUpdateRequest(" #Backend ", "#00ff00"));

        assertEquals("Backend", updated.name());
        assertEquals("#00ff00", updated.color());
        verify(tagMapper).update(1L, 9L, "Backend", "backend", "#00ff00");
    }

    @Test
    void deleteRequiresOwnershipAndRemovesRelations() {
        when(tagMapper.findByIdAndUser(1L, 9L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.delete(9L, 1L));

        when(tagMapper.findByIdAndUser(1L, 9L)).thenReturn(tag(1L, "Java", "#3b82f6"));
        service.delete(9L, 1L);

        verify(tagMapper).deleteTagRelations(1L, 9L);
        verify(tagMapper).deleteTag(1L, 9L);
    }

    @Test
    void addArticleTagSupportsExistingIdAndNameCreation() {
        when(tagMapper.findByIdAndUser(1L, 9L)).thenReturn(tag(1L, "Java", "#3b82f6"));
        TagVO byId = service.addArticleTag(9L, 10L, 1L, null, null);
        assertEquals("1", byId.id());
        verify(tagMapper).insertArticleTag(10L, 1L, 9L);

        when(tagMapper.findByIdAndUser(99L, 9L)).thenReturn(null);
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class,
                () -> service.addArticleTag(9L, 10L, 99L, null, null)).getErrorCode());

        assertEquals(ErrorCode.VALIDATION_ERROR, assertThrows(BizException.class,
                () -> service.addArticleTag(9L, 10L, null, " # ", null)).getErrorCode());

        when(tagMapper.findByNormalizedName(9L, "sql")).thenReturn(tag(3L, "SQL", "#10b981"));
        TagVO byName = service.addArticleTag(9L, 11L, null, "SQL", null);
        assertEquals("3", byName.id());
        verify(tagMapper).insertArticleTag(11L, 3L, 9L);

        when(tagMapper.findByNormalizedName(9L, "new")).thenReturn(null);
        doAnswer(invocation -> {
            TagEntity created = invocation.getArgument(0);
            created.setId(4L);
            return 1;
        }).when(tagMapper).insert(any(TagEntity.class));
        TagVO created = service.addArticleTag(9L, 12L, null, "New", null);
        assertEquals("4", created.id());
        verify(tagMapper).insertArticleTag(12L, 4L, 9L);
    }

    @Test
    void removeExistsAndFindArticleIdsDelegate() {
        service.removeArticleTag(9L, 10L, 1L);
        verify(tagMapper).deleteArticleTag(10L, 1L, 9L);

        when(tagMapper.findByIdAndUser(1L, 9L)).thenReturn(tag(1L, "Java", "#3b82f6"));
        when(tagMapper.findByIdAndUser(2L, 9L)).thenReturn(null);
        assertTrue(service.existsForUser(9L, 1L));
        assertFalse(service.existsForUser(9L, 2L));

        when(tagMapper.findArticleIdsByTag(9L, 1L)).thenReturn(List.of(10L, 11L));
        assertEquals(List.of(10L, 11L), service.findArticleIdsByTag(9L, 1L));
    }

    private static TagEntity tag(long id, String name, String color) {
        TagEntity entity = new TagEntity();
        entity.setId(id);
        entity.setUserId(9L);
        entity.setName(name);
        entity.setNormalizedName(name.toLowerCase(java.util.Locale.ROOT));
        entity.setColor(color);
        return entity;
    }

    private static TagRow row(long tagId, Long articleId, String name, String color, Integer count) {
        TagRow row = new TagRow();
        row.setTagId(tagId);
        row.setArticleId(articleId);
        row.setName(name);
        row.setColor(color);
        row.setArticleCount(count);
        return row;
    }
}
