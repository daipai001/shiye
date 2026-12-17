package com.shiye.user.module.bookmark.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.security.Hashes;
import com.shiye.user.common.util.UrlNormalizer;
import com.shiye.user.module.article.mapper.ArticleMapper;
import com.shiye.user.module.article.service.ArticleIngestService;
import com.shiye.user.module.bookmark.domain.dto.BookmarkImportCreateRequest;
import com.shiye.user.module.bookmark.domain.dto.BookmarkItemCollectRequest;
import com.shiye.user.module.bookmark.domain.entity.BookmarkFolderEntity;
import com.shiye.user.module.bookmark.domain.entity.BookmarkImportEntity;
import com.shiye.user.module.bookmark.domain.entity.BookmarkItemEntity;
import com.shiye.user.module.bookmark.domain.entity.IdempotencyKeyEntity;
import com.shiye.user.module.bookmark.domain.vo.BookmarkImportCreateResponse;
import com.shiye.user.module.bookmark.domain.vo.BookmarkItemCollectResponse;
import com.shiye.user.module.bookmark.mapper.BookmarkImportMapper;
import com.shiye.user.module.bookmark.mapper.BookmarkItemMapper;
import com.shiye.user.module.bookmark.mapper.IdempotencyKeyMapper;
import com.shiye.user.module.bookmark.service.BookmarkFolderService;
import com.shiye.user.module.bookmark.service.BookmarkRateLimitService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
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

class BookmarkImportServiceImplExtraTest {

    private static final String ENDPOINT = "POST /api/v1/bookmark-imports";

    private final BookmarkImportMapper importMapper = mock(BookmarkImportMapper.class);
    private final BookmarkItemMapper itemMapper = mock(BookmarkItemMapper.class);
    private final BookmarkFolderService folderService = mock(BookmarkFolderService.class);
    private final IdempotencyKeyMapper idempotencyKeyMapper = mock(IdempotencyKeyMapper.class);
    private final BookmarkRateLimitService rateLimitService = mock(BookmarkRateLimitService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ArticleIngestService articleIngestService = mock(ArticleIngestService.class);
    private final ArticleMapper articleMapper = mock(ArticleMapper.class);
    private final BookmarkImportServiceImpl service = new BookmarkImportServiceImpl(
            importMapper,
            itemMapper,
            folderService,
            idempotencyKeyMapper,
            rateLimitService,
            objectMapper,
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
        entity.setFolderPath("书签栏");
        entity.setStatus(status);
        entity.setTotal(1);
        return entity;
    }

    private BookmarkItemEntity item(long id, long importId, String status, Long articleId,
                                    String title, String url, String folderPath) {
        BookmarkItemEntity item = new BookmarkItemEntity();
        item.setId(id);
        item.setImportId(importId);
        item.setUserId(7L);
        item.setStatus(status);
        item.setArticleId(articleId);
        item.setTitle(title);
        item.setUrl(url);
        item.setFolderPath(folderPath);
        item.setErrorCode("ERR");
        item.setErrorMessage("failed");
        return item;
    }

    private void folder(long id) {
        BookmarkFolderEntity folder = new BookmarkFolderEntity();
        folder.setId(id);
        when(folderService.ensureFolder(eq(7L), any(), anyString(), anyString()))
                .thenReturn(folder);
    }

    private void stubNewImport(long importId, String status) {
        when(articleMapper.countReadyByUrlHashes(eq(7L), anyCollection())).thenReturn(0);
        folder(10L);
        when(importMapper.findActiveByFolder(7L, 10L)).thenReturn(null);
        doAnswer(invocation -> {
            BookmarkImportEntity entity = invocation.getArgument(0);
            entity.setId(importId);
            return 1;
        }).when(importMapper).insert(any());
        when(importMapper.findByIdAndUser(importId, 7L)).thenReturn(task(importId, status));
    }

    @Test
    void listFiltersAndMapsSummaries() {
        when(importMapper.count(7L, "RUNNING")).thenReturn(0L);
        var empty = service.list(7L, 0, 0, " running ");
        assertTrue(empty.items().isEmpty());
        assertEquals(1, empty.page());
        assertEquals(20, empty.pageSize());
        verify(importMapper).count(7L, "RUNNING");
        verify(importMapper, never()).findPage(anyLong(), anyString(), anyInt(), anyInt());

        BookmarkImportEntity entity = task(50L, "DONE");
        entity.setTotal(3);
        entity.setSuccess(2);
        entity.setFailed(1);
        when(importMapper.count(7L, null)).thenReturn(1L);
        when(importMapper.findPage(7L, null, 20, 10)).thenReturn(List.of(entity));

        var page = service.list(7L, 3, 10, "  ");

        assertEquals(1L, page.total());
        assertEquals(3, page.page());
        assertEquals("50", page.items().get(0).id());
        assertEquals(3, page.items().get(0).total());
        assertEquals(2, page.items().get(0).success());
        assertEquals(1, page.items().get(0).failed());
    }

    @Test
    void detailAndItemsMapAndPaginate() {
        when(importMapper.findByIdAndUser(50L, 7L)).thenReturn(task(50L, "DONE"));
        assertEquals("50", service.detail(7L, 50L).id());

        when(importMapper.findByIdAndUser(404L, 7L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class, () -> service.detail(7L, 404L));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(itemMapper.count(50L, 7L, "FAILED")).thenReturn(0L);
        var empty = service.items(7L, 50L, 0, 0, "failed");
        assertTrue(empty.items().isEmpty());
        assertEquals(1, empty.page());
        assertEquals(20, empty.pageSize());

        when(itemMapper.count(50L, 7L, null)).thenReturn(1L);
        when(itemMapper.findPage(50L, 7L, null, 20, 10))
                .thenReturn(List.of(item(11L, 50L, "FAILED", null, "Title",
                        "https://example.com/article", "/path")));
        var page = service.items(7L, 50L, 3, 10, " ");
        assertEquals(1L, page.total());
        assertEquals(3, page.page());
        assertEquals("11", page.items().get(0).id());
        assertEquals("Title", page.items().get(0).title());
        assertEquals("/path", page.items().get(0).folderPath());
        assertEquals("FAILED", page.items().get(0).status());
    }

    @Test
    void resumeAndCancelStateTransitions() {
        when(importMapper.findByIdAndUser(51L, 7L)).thenReturn(task(51L, "RUNNING"));
        assertEquals("RUNNING", service.resume(7L, 51L).status());
        verify(importMapper, never()).markRunning(51L, 7L);

        when(importMapper.findByIdAndUser(52L, 7L)).thenReturn(task(52L, "PAUSED"));
        assertEquals("RUNNING", service.resume(7L, 52L).status());
        verify(importMapper).markRunning(52L, 7L);

        when(importMapper.findByIdAndUser(53L, 7L)).thenReturn(task(53L, "DONE"));
        BizException invalidResume = assertThrows(BizException.class,
                () -> service.resume(7L, 53L));
        assertEquals(ErrorCode.INVALID_STATUS_TRANSITION, invalidResume.getErrorCode());

        when(importMapper.findByIdAndUser(54L, 7L)).thenReturn(task(54L, "CANCELLED"));
        assertEquals("CANCELLED", service.cancel(7L, 54L).status());
        verify(itemMapper, never()).cancelPending(54L, 7L);

        BizException invalidCancel = assertThrows(BizException.class,
                () -> service.cancel(7L, 53L));
        assertEquals(ErrorCode.INVALID_STATUS_TRANSITION, invalidCancel.getErrorCode());

        when(importMapper.findByIdAndUser(55L, 7L)).thenReturn(task(55L, "PENDING"));
        assertEquals("CANCELLED", service.cancel(7L, 55L).status());
        verify(itemMapper).cancelPending(55L, 7L);
        verify(importMapper).markFinished(55L, 7L, "CANCELLED");
        verify(importMapper).refreshCounts(55L, 7L);
    }

    @Test
    void retryValidatesStatusAndMarksPendingWhenRetried() {
        when(importMapper.findByIdAndUser(51L, 7L)).thenReturn(task(51L, "RUNNING"));
        BizException active = assertThrows(BizException.class,
                () -> service.retry(7L, 51L, List.of(1L)));
        assertEquals(ErrorCode.IMPORT_ALREADY_RUNNING, active.getErrorCode());

        when(importMapper.findByIdAndUser(52L, 7L)).thenReturn(task(52L, "CANCELLED"));
        BizException invalid = assertThrows(BizException.class,
                () -> service.retry(7L, 52L, List.of(1L)));
        assertEquals(ErrorCode.INVALID_STATUS_TRANSITION, invalid.getErrorCode());

        when(importMapper.findByIdAndUser(53L, 7L)).thenReturn(task(53L, "DONE"));
        when(itemMapper.retryFailed(53L, 7L, List.of(1L))).thenReturn(0);
        assertEquals(0, service.retry(7L, 53L, List.of(1L)));
        verify(importMapper, never()).markPending(53L, 7L);

        when(importMapper.findByIdAndUser(54L, 7L)).thenReturn(task(54L, "FAILED"));
        when(itemMapper.retryFailed(54L, 7L, List.of(1L, 2L))).thenReturn(2);
        assertEquals(2, service.retry(7L, 54L, List.of(1L, 2L)));
        verify(importMapper).markPending(54L, 7L);
        verify(importMapper).refreshCounts(54L, 7L);
    }

    @Test
    void collectItemHandlesReadyFailedAndValidation() {
        BookmarkImportEntity running = task(50L, "RUNNING");
        running.setFolderPath("书签栏");
        when(importMapper.findByIdAndUser(50L, 7L)).thenReturn(running);

        BizException missing = assertThrows(BizException.class,
                () -> service.collectItem(7L, 50L, 11L,
                        new BookmarkItemCollectRequest("t", "x".repeat(60))));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(itemMapper.findOwned(90L, 50L, 7L))
                .thenReturn(item(90L, 50L, "READY", 88L, "Title", "https://e.com", null));
        BookmarkItemCollectResponse ready = service.collectItem(7L, 50L, 90L,
                new BookmarkItemCollectRequest("t", "x".repeat(60)));
        assertTrue(ready.duplicate());
        assertEquals("88", ready.articleId());

        when(itemMapper.findOwned(91L, 50L, 7L))
                .thenReturn(item(91L, 50L, "PENDING", null, "Title", "https://e.com", null));
        BizException pending = assertThrows(BizException.class,
                () -> service.collectItem(7L, 50L, 91L,
                        new BookmarkItemCollectRequest("t", "x".repeat(60))));
        assertEquals(ErrorCode.VALIDATION_ERROR, pending.getErrorCode());

        when(itemMapper.findOwned(92L, 50L, 7L))
                .thenReturn(item(92L, 50L, "FAILED", null, "Title", "https://e.com", null));
        BizException tooShort = assertThrows(BizException.class,
                () -> service.collectItem(7L, 50L, 92L,
                        new BookmarkItemCollectRequest("t", "short")));
        assertEquals(ErrorCode.VALIDATION_ERROR, tooShort.getErrorCode());

        when(itemMapper.findOwned(93L, 50L, 7L))
                .thenReturn(item(93L, 50L, "FAILED", null, "Old", "https://e.com", "/sub"));
        String content = "  " + "valid content ".repeat(5) + "  ";
        when(articleIngestService.collectPage(7L, 10L, "/sub", "https://e.com",
                "Request title", content.trim()))
                .thenReturn(new ArticleIngestService.IngestOutcome(88L, false));
        BookmarkItemCollectResponse collected = service.collectItem(7L, 50L, 93L,
                new BookmarkItemCollectRequest("  Request title  ", content));
        assertEquals("88", collected.articleId());
        assertEquals(false, collected.duplicate());
        verify(itemMapper).markReady(93L, 7L, 88L);
        verify(importMapper).refreshCounts(50L, 7L);

        running.setBookmarkFolderId(null);
        when(itemMapper.findOwned(94L, 50L, 7L))
                .thenReturn(item(94L, 50L, "FAILED", null, "Item title",
                        "https://e.com/2", "  "));
        when(articleIngestService.collectPage(7L, 0L, "书签栏", "https://e.com/2",
                "Item title", "x".repeat(60)))
                .thenReturn(new ArticleIngestService.IngestOutcome(89L, true));
        BookmarkItemCollectResponse fallback = service.collectItem(7L, 50L, 94L,
                new BookmarkItemCollectRequest("   ", "x".repeat(60)));
        assertTrue(fallback.duplicate());
        assertEquals("89", fallback.articleId());
    }

    @Test
    void createReplaysValidIdempotencyResponseAndRejectsConflicts() throws Exception {
        String key = "idem-key";
        IdempotencyKeyEntity existing = new IdempotencyKeyEntity();
        existing.setId(1L);
        existing.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusHours(1));
        existing.setRequestHash("different-hash");
        when(idempotencyKeyMapper.find(7L, ENDPOINT, key)).thenReturn(existing);

        BizException conflict = assertThrows(BizException.class,
                () -> service.create(7L, request(null), key));
        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, conflict.getErrorCode());

        String requestHash = requestHash(request(null));
        existing.setRequestHash(requestHash);
        existing.setResponseBody(null);
        BizException processing = assertThrows(BizException.class,
                () -> service.create(7L, request(null), key));
        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, processing.getErrorCode());

        existing.setResponseBody(objectMapper.writeValueAsString(
                new BookmarkImportCreateResponse("77", "DONE", 3)));
        BookmarkImportCreateResponse replay = service.create(7L, request(null), key);

        assertEquals("77", replay.importId());
        assertEquals("DONE", replay.status());
        assertEquals(3, replay.total());
        verify(importMapper, never()).insert(any());
    }

    @Test
    void createDeletesExpiredIdempotencyAndStoresNewResponse() {
        IdempotencyKeyEntity expired = new IdempotencyKeyEntity();
        expired.setId(5L);
        expired.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1));
        when(idempotencyKeyMapper.find(7L, ENDPOINT, "idem-key")).thenReturn(expired);
        stubNewImport(50L, "PENDING");

        BookmarkImportCreateResponse result = service.create(7L, request(null), " idem-key ");

        assertEquals("50", result.importId());
        verify(idempotencyKeyMapper).deleteById(5L);
        ArgumentCaptor<IdempotencyKeyEntity> captor =
                ArgumentCaptor.forClass(IdempotencyKeyEntity.class);
        verify(idempotencyKeyMapper).insert(captor.capture());
        IdempotencyKeyEntity stored = captor.getValue();
        assertEquals(7L, stored.getUserId());
        assertEquals(ENDPOINT, stored.getEndpoint());
        assertEquals("idem-key", stored.getIdempotencyKey());
        assertEquals(200, stored.getResponseCode());
        assertTrue(stored.getResponseBody().contains("\"50\""));
        assertTrue(stored.getResponseBody().contains("PENDING"));
        assertTrue(stored.getExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC)));

        BizException tooLong = assertThrows(BizException.class,
                () -> service.create(7L, request(null), "k".repeat(129)));
        assertEquals(ErrorCode.VALIDATION_ERROR, tooLong.getErrorCode());
    }

    @Test
    void createWithIdempotencyInsertRaceThrowsConflict() {
        when(idempotencyKeyMapper.find(7L, ENDPOINT, "race")).thenReturn(null);
        stubNewImport(50L, "PENDING");
        when(idempotencyKeyMapper.insert(any(IdempotencyKeyEntity.class)))
                .thenThrow(new DuplicateKeyException("dup"));

        BizException conflict = assertThrows(BizException.class,
                () -> service.create(7L, request(null), "race"));

        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, conflict.getErrorCode());
    }

    @Test
    void createAppendModeValidatesFolderStatusAndDedupesHashes() {
        folder(10L);
        BookmarkImportEntity running = task(60L, "RUNNING");
        when(importMapper.findByIdAndUser(60L, 7L)).thenReturn(running);
        BookmarkImportEntity mismatch = task(61L, "RUNNING");
        mismatch.setBookmarkFolderId(99L);
        when(importMapper.findByIdAndUser(61L, 7L)).thenReturn(mismatch);
        BookmarkImportEntity finished = task(62L, "DONE");
        when(importMapper.findByIdAndUser(62L, 7L)).thenReturn(finished);

        BizException mismatchError = assertThrows(BizException.class,
                () -> service.create(7L, request("61"), null));
        assertEquals(ErrorCode.VALIDATION_ERROR, mismatchError.getErrorCode());

        BizException finishedError = assertThrows(BizException.class,
                () -> service.create(7L, request("62"), null));
        assertEquals(ErrorCode.IMPORT_ALREADY_RUNNING, finishedError.getErrorCode());

        String firstUrl = "https://example.com/article?utm_source=x";
        String secondUrl = "https://example.com/second";
        String firstHash = UrlNormalizer.normalize(firstUrl).urlHash();
        BookmarkImportCreateRequest append = new BookmarkImportCreateRequest(
                new BookmarkImportCreateRequest.Folder("EDGE", "folder-1", "书签栏", true),
                List.of(
                        new BookmarkImportCreateRequest.Item("First", firstUrl, null),
                        new BookmarkImportCreateRequest.Item("Second", secondUrl, "/sub")),
                "60");
        when(itemMapper.findUrlHashes(60L, 7L)).thenReturn(List.of(firstHash));

        BookmarkImportCreateResponse response = service.create(7L, append, null);

        assertEquals("60", response.importId());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<BookmarkItemEntity>> captor = ArgumentCaptor.forClass(List.class);
        verify(itemMapper).insertBatch(captor.capture());
        assertEquals(1, captor.getValue().size());
        BookmarkItemEntity inserted = captor.getValue().get(0);
        assertEquals("Second", inserted.getTitle());
        assertEquals(secondUrl, inserted.getUrl());
        assertEquals("/sub", inserted.getFolderPath());
        assertEquals("PENDING", inserted.getStatus());
        verify(importMapper).refreshCounts(60L, 7L);
        verify(folderService).markSynced(7L, 10L);
        verify(articleMapper, never()).countReadyByUrlHashes(anyLong(), anyCollection());
        verify(rateLimitService, never()).checkCreate(anyLong());
    }

    @Test
    void createValidatesFolderAndItems() {
        BizException noItems = assertThrows(BizException.class,
                () -> service.create(7L, new BookmarkImportCreateRequest(
                        new BookmarkImportCreateRequest.Folder("EDGE", "folder-1", "书签栏", true),
                        List.of(), null), null));
        assertEquals(ErrorCode.VALIDATION_ERROR, noItems.getErrorCode());

        BizException blankFolder = assertThrows(BizException.class,
                () -> service.create(7L, new BookmarkImportCreateRequest(
                        new BookmarkImportCreateRequest.Folder("EDGE", " ", "书签栏", true),
                        request(null).items(), null), null));
        assertEquals(ErrorCode.VALIDATION_ERROR, blankFolder.getErrorCode());

        BizException badBrowser = assertThrows(BizException.class,
                () -> service.create(7L, new BookmarkImportCreateRequest(
                        new BookmarkImportCreateRequest.Folder("SAFARI", "folder-1", "书签栏", true),
                        request(null).items(), null), null));
        assertEquals(ErrorCode.VALIDATION_ERROR, badBrowser.getErrorCode());

        stubNewImport(50L, "PENDING");
        service.create(7L, new BookmarkImportCreateRequest(
                new BookmarkImportCreateRequest.Folder("edge", "folder-1", "书签栏", null),
                List.of(new BookmarkImportCreateRequest.Item(
                        "  ", "https://example.com/article?utm_source=x", "  ")), null), null);
        ArgumentCaptor<BookmarkImportEntity> captor =
                ArgumentCaptor.forClass(BookmarkImportEntity.class);
        verify(importMapper).insert(captor.capture());
        assertEquals(true, captor.getValue().getRecursive());
        assertEquals("书签栏", captor.getValue().getFolderPath());
    }

    private String requestHash(BookmarkImportCreateRequest request) {
        try {
            return Hashes.sha256Hex(objectMapper.writeValueAsString(request));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
