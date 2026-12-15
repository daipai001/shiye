package com.shiye.user.module.bookmark.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.user.module.article.mapper.ArticleMapper;
import com.shiye.user.module.article.service.ArticleIngestService;
import com.shiye.user.module.bookmark.domain.dto.BookmarkImportCreateRequest;
import com.shiye.user.module.bookmark.domain.entity.BookmarkFolderEntity;
import com.shiye.user.module.bookmark.domain.entity.BookmarkImportEntity;
import com.shiye.user.module.bookmark.domain.entity.BookmarkItemEntity;
import com.shiye.user.module.bookmark.mapper.BookmarkImportMapper;
import com.shiye.user.module.bookmark.mapper.BookmarkItemMapper;
import com.shiye.user.module.bookmark.mapper.IdempotencyKeyMapper;
import com.shiye.user.module.bookmark.service.BookmarkFolderService;
import com.shiye.user.module.bookmark.service.BookmarkRateLimitService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookmarkImportServiceImplTest {

    private final BookmarkImportMapper importMapper = mock(BookmarkImportMapper.class);
    private final BookmarkItemMapper itemMapper = mock(BookmarkItemMapper.class);
    private final BookmarkFolderService folderService = mock(BookmarkFolderService.class);
    private final IdempotencyKeyMapper idempotencyKeyMapper = mock(IdempotencyKeyMapper.class);
    private final BookmarkRateLimitService rateLimitService = mock(BookmarkRateLimitService.class);
    private final ArticleIngestService articleIngestService = mock(ArticleIngestService.class);
    private final ArticleMapper articleMapper = mock(ArticleMapper.class);
    private final BookmarkImportServiceImpl service = new BookmarkImportServiceImpl(
            importMapper,
            itemMapper,
            folderService,
            idempotencyKeyMapper,
            rateLimitService,
            new ObjectMapper(),
            articleIngestService,
            articleMapper
    );

    private BookmarkImportCreateRequest request(String importId) {
        return new BookmarkImportCreateRequest(
                new BookmarkImportCreateRequest.Folder("EDGE", "folder-1", "书签栏", true),
                List.of(new BookmarkImportCreateRequest.Item(
                        "Example", "https://example.com/article", null)),
                importId
        );
    }

    private BookmarkImportEntity task(long id, String status) {
        BookmarkImportEntity entity = new BookmarkImportEntity();
        entity.setId(id);
        entity.setUserId(7L);
        entity.setBookmarkFolderId(10L);
        entity.setStatus(status);
        entity.setTotal(1);
        return entity;
    }

    private void folder(long id) {
        BookmarkFolderEntity folder = new BookmarkFolderEntity();
        folder.setId(id);
        when(folderService.ensureFolder(eq(7L), any(), eq("folder-1"), eq("书签栏")))
                .thenReturn(folder);
    }

    @Test
    void createRejectsWhenAllUrlsAreAlreadyReady() {
        when(articleMapper.countReadyByUrlHashes(eq(7L), anyCollection())).thenReturn(1);

        BizException error = assertThrows(BizException.class,
                () -> service.create(7L, request(null), null));

        assertEquals(ErrorCode.IMPORT_DUPLICATE, error.getErrorCode());
        verify(folderService, never()).ensureFolder(anyLong(), any(), anyString(), anyString());
    }

    @Test
    void createCreatesPendingImportAndItems() {
        when(articleMapper.countReadyByUrlHashes(eq(7L), anyCollection())).thenReturn(0);
        folder(10L);
        when(importMapper.findActiveByFolder(7L, 10L)).thenReturn(null);
        doAnswer((invocation) -> {
            BookmarkImportEntity entity = invocation.getArgument(0);
            entity.setId(50L);
            return 1;
        }).when(importMapper).insert(any());
        when(importMapper.findByIdAndUser(50L, 7L)).thenReturn(task(50L, "PENDING"));

        var result = service.create(7L, request(null), null);

        assertEquals("50", result.importId());
        assertEquals("PENDING", result.status());
        assertEquals(1, result.total());
        verify(rateLimitService).checkCreate(7L);
        verify(itemMapper).insertBatch(anyList());
        verify(importMapper).refreshCounts(50L, 7L);
        verify(folderService).markSynced(7L, 10L);
    }

    @Test
    void createRejectsActiveTaskInSameFolder() {
        when(articleMapper.countReadyByUrlHashes(eq(7L), anyCollection())).thenReturn(0);
        folder(10L);
        when(importMapper.findActiveByFolder(7L, 10L)).thenReturn(task(50L, "RUNNING"));

        BizException error = assertThrows(BizException.class,
                () -> service.create(7L, request(null), null));

        assertEquals(ErrorCode.IMPORT_ALREADY_RUNNING, error.getErrorCode());
        verify(importMapper, never()).insert(any());
    }

    @Test
    void deleteRejectsActiveTask() {
        when(importMapper.findByIdAndUser(50L, 7L)).thenReturn(task(50L, "RUNNING"));

        BizException error = assertThrows(BizException.class,
                () -> service.delete(7L, 50L));

        assertEquals(ErrorCode.INVALID_STATUS_TRANSITION, error.getErrorCode());
        verify(itemMapper, never()).deleteByImport(anyLong(), anyLong());
        verify(importMapper, never()).delete(anyLong(), anyLong());
    }

    @Test
    void deleteRemovesFinishedTaskAndItems() {
        when(importMapper.findByIdAndUser(50L, 7L)).thenReturn(task(50L, "DONE"));
        when(importMapper.delete(50L, 7L)).thenReturn(1);

        service.delete(7L, 50L);

        verify(itemMapper).deleteByImport(50L, 7L);
        verify(importMapper).delete(50L, 7L);
    }

    @Test
    void cleanupRemovesAllFinishedTasks() {
        when(importMapper.findFinishedIds(7L)).thenReturn(List.of(1L, 2L));
        when(importMapper.delete(1L, 7L)).thenReturn(1);
        when(importMapper.delete(2L, 7L)).thenReturn(1);

        var result = service.cleanupFinished(7L);

        assertEquals(2, result.deleted());
        verify(itemMapper).deleteByImport(1L, 7L);
        verify(itemMapper).deleteByImport(2L, 7L);
    }

    @Test
    void pauseRejectsFinishedTaskAndIsIdempotentWhenPaused() {
        when(importMapper.findByIdAndUser(50L, 7L)).thenReturn(task(50L, "DONE"));
        assertThrows(BizException.class, () -> service.pause(7L, 50L));

        when(importMapper.findByIdAndUser(51L, 7L)).thenReturn(task(51L, "PAUSED"));
        assertEquals("PAUSED", service.pause(7L, 51L).status());
        verify(importMapper, never()).updateStatus(anyLong(), anyLong(), anyString());
    }

    @Test
    void pageSizeIsClamped() {
        when(importMapper.count(eq(7L), any())).thenReturn(0L);

        var result = service.list(7L, 0, 500, "RUNNING");

        assertEquals(1, result.page());
        assertEquals(100, result.pageSize());
        assertEquals(0, result.total());
        verify(importMapper).count(7L, "RUNNING");
    }
}
