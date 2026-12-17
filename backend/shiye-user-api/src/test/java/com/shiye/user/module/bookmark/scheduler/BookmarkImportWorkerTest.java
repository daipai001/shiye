package com.shiye.user.module.bookmark.scheduler;

import com.shiye.user.module.article.service.ArticleIngestService;
import com.shiye.user.module.article.support.IngestException;
import com.shiye.user.module.bookmark.domain.entity.BookmarkImportEntity;
import com.shiye.user.module.bookmark.domain.entity.BookmarkItemEntity;
import com.shiye.user.module.bookmark.mapper.BookmarkImportMapper;
import com.shiye.user.module.bookmark.mapper.BookmarkItemMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookmarkImportWorkerTest {

    private final BookmarkImportMapper importMapper = mock(BookmarkImportMapper.class);
    private final BookmarkItemMapper itemMapper = mock(BookmarkItemMapper.class);
    private final ArticleIngestService articleIngestService =
            mock(ArticleIngestService.class);

    private BookmarkImportWorker worker(boolean enabled, int maxItems) {
        return new BookmarkImportWorker(importMapper, itemMapper, articleIngestService,
                enabled, maxItems);
    }

    private BookmarkImportEntity task(long id, long userId, String status) {
        BookmarkImportEntity entity = new BookmarkImportEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setBookmarkFolderId(10L);
        entity.setFolderPath("书签栏");
        entity.setStatus(status);
        return entity;
    }

    private BookmarkItemEntity item(long id, long userId) {
        BookmarkItemEntity item = new BookmarkItemEntity();
        item.setId(id);
        item.setImportId(5L);
        item.setUserId(userId);
        item.setTitle("Title");
        item.setFolderPath("/sub");
        item.setUrl("https://example.com/a");
        return item;
    }

    @Test
    void tickDoesNothingWhenDisabled() {
        worker(false, 2).tick();

        verify(itemMapper, never()).resetStaleProcessing();
        verify(importMapper, never()).findRunnableImport();
    }

    @Test
    void tickSkipsWhenAlreadyRunning() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger resets = new AtomicInteger();
        doAnswer(invocation -> {
            resets.incrementAndGet();
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return 0;
        }).when(itemMapper).resetStaleProcessing();
        BookmarkImportWorker worker = worker(true, 1);
        Thread thread = new Thread(worker::tick);
        thread.start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));

        worker.tick();

        release.countDown();
        thread.join(5000);
        assertEquals(1, resets.get());
        verify(importMapper).findRunnableImport();
    }

    @Test
    void tickProcessesPendingItemMarksReadyAndFinishesImport() {
        BookmarkImportEntity pending = task(5L, 7L, "PENDING");
        BookmarkImportEntity running = task(5L, 7L, "RUNNING");
        when(importMapper.findRunnableImport()).thenReturn(pending);
        when(importMapper.findByIdAndUser(5L, 7L)).thenReturn(running);
        when(itemMapper.findNextPending(5L, 7L)).thenReturn(item(100L, 7L));
        when(itemMapper.countPending(5L, 7L)).thenReturn(0L);
        when(articleIngestService.ingestBookmark(
                7L, 10L, "/sub", "https://example.com/a", "Title"))
                .thenReturn(new ArticleIngestService.IngestOutcome(88L, false));

        worker(true, 1).tick();

        verify(itemMapper).resetStaleProcessing();
        verify(importMapper).markRunning(5L, 7L);
        verify(itemMapper).updateStatus(100L, 7L, "FETCHING");
        verify(itemMapper).markReady(100L, 7L, 88L);
        verify(itemMapper, never()).markSkipped(
                anyLong(), anyLong(), anyLong(), anyString(), anyString());
        verify(importMapper, times(2)).refreshCounts(5L, 7L);
        verify(importMapper).markFinished(5L, 7L, "DONE");
    }

    @Test
    void tickSkipsDuplicateItemAndDoesNotFinishWhilePending() {
        BookmarkImportEntity running = task(5L, 7L, "RUNNING");
        when(importMapper.findRunnableImport()).thenReturn(running);
        when(importMapper.findByIdAndUser(5L, 7L)).thenReturn(running);
        when(itemMapper.findNextPending(5L, 7L)).thenReturn(item(100L, 7L));
        when(itemMapper.countPending(5L, 7L)).thenReturn(1L);
        when(articleIngestService.ingestBookmark(
                7L, 10L, "/sub", "https://example.com/a", "Title"))
                .thenReturn(new ArticleIngestService.IngestOutcome(88L, true));

        worker(true, 1).tick();

        verify(itemMapper).markSkipped(eq(100L), eq(7L), eq(88L),
                eq("DUPLICATE_URL"), anyString());
        verify(itemMapper, never()).markReady(anyLong(), anyLong(), anyLong());
        verify(importMapper).refreshCounts(5L, 7L);
        verify(importMapper, never()).markFinished(anyLong(), anyLong(), anyString());
    }

    @Test
    void tickMarksFailedIngestItemAndTruncatesMessage() {
        BookmarkImportEntity running = task(5L, 7L, "RUNNING");
        when(importMapper.findRunnableImport()).thenReturn(running);
        when(importMapper.findByIdAndUser(5L, 7L)).thenReturn(running);
        when(itemMapper.findNextPending(5L, 7L)).thenReturn(item(100L, 7L));
        when(itemMapper.countPending(5L, 7L)).thenReturn(1L);
        String longMessage = "x".repeat(1200);
        when(articleIngestService.ingestBookmark(
                7L, 10L, "/sub", "https://example.com/a", "Title"))
                .thenThrow(new IngestException("FETCH_FAILED", longMessage));

        worker(true, 1).tick();

        ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);
        verify(itemMapper).markFailed(eq(100L), eq(7L), eq("FETCH_FAILED"),
                messageCaptor.capture());
        assertEquals(1000, messageCaptor.getValue().length());
        verify(importMapper).refreshCounts(5L, 7L);
        verify(importMapper, never()).markFinished(anyLong(), anyLong(), anyString());
    }

    @Test
    void tickMarksFailedItemWithNullMessageAndUnexpectedRuntimeFailure() {
        BookmarkImportEntity running = task(5L, 7L, "RUNNING");
        when(importMapper.findRunnableImport()).thenReturn(running);
        when(importMapper.findByIdAndUser(5L, 7L)).thenReturn(running);
        when(itemMapper.findNextPending(5L, 7L)).thenReturn(item(100L, 7L));
        when(itemMapper.countPending(5L, 7L)).thenReturn(0L);
        when(articleIngestService.ingestBookmark(
                7L, 10L, "/sub", "https://example.com/a", "Title"))
                .thenThrow(new IngestException("PARSE_EMPTY", null))
                .thenThrow(new RuntimeException("boom"));
        BookmarkImportWorker worker = worker(true, 1);

        worker.tick();

        ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);
        verify(itemMapper).markFailed(eq(100L), eq(7L), eq("PARSE_EMPTY"),
                messageCaptor.capture());
        assertNull(messageCaptor.getValue());
        verify(importMapper).markFinished(5L, 7L, "DONE");

        worker.tick();

        verify(itemMapper).markFailed(100L, 7L, "INGEST_FAILED", "处理失败，请稍后重试");
        verify(importMapper, times(2)).markFinished(5L, 7L, "DONE");
    }

    @Test
    void tickSkipsPausedAndCancelledLatestAndMissingLatest() {
        BookmarkImportEntity first = task(1L, 7L, "RUNNING");
        BookmarkImportEntity second = task(2L, 7L, "PENDING");
        when(importMapper.findRunnableImport()).thenReturn(first, second);
        when(importMapper.findByIdAndUser(1L, 7L)).thenReturn(task(1L, 7L, "PAUSED"));
        when(importMapper.findByIdAndUser(2L, 7L)).thenReturn(task(2L, 7L, "CANCELLED"));
        when(itemMapper.findNextPending(1L, 7L)).thenReturn(item(100L, 7L));
        when(itemMapper.findNextPending(2L, 7L)).thenReturn(item(101L, 7L));

        worker(true, 2).tick();

        verify(importMapper).markRunning(2L, 7L);
        verify(importMapper, never()).markRunning(1L, 7L);
        verify(itemMapper, never()).updateStatus(anyLong(), anyLong(), anyString());
        verify(itemMapper, never()).markReady(anyLong(), anyLong(), anyLong());
        verify(importMapper, never()).refreshCounts(anyLong(), anyLong());
    }

    @Test
    void tickSkipsProcessItemWhenLatestImportMissing() {
        BookmarkImportEntity running = task(5L, 7L, "RUNNING");
        when(importMapper.findRunnableImport()).thenReturn(running);
        when(itemMapper.findNextPending(5L, 7L)).thenReturn(item(100L, 7L));
        when(importMapper.findByIdAndUser(5L, 7L)).thenReturn(null);

        worker(true, 1).tick();

        verify(itemMapper, never()).updateStatus(anyLong(), anyLong(), anyString());
        verify(importMapper, never()).refreshCounts(anyLong(), anyLong());
        verify(itemMapper, never()).markReady(anyLong(), anyLong(), anyLong());
    }

    @Test
    void tickFinishesImportWhenNoPendingItemsAndSkipsTerminalOrMissingRuns() {
        BookmarkImportEntity running = task(5L, 7L, "RUNNING");
        when(importMapper.findRunnableImport()).thenReturn(running);
        when(itemMapper.findNextPending(5L, 7L)).thenReturn(null);
        when(itemMapper.countPending(5L, 7L)).thenReturn(1L, 0L, 0L, 0L);
        when(importMapper.findByIdAndUser(5L, 7L))
                .thenReturn(null)
                .thenReturn(task(5L, 7L, "DONE"))
                .thenReturn(running);

        BookmarkImportWorker worker = worker(true, 1);
        worker.tick();
        worker.tick();
        worker.tick();
        worker.tick();

        verify(importMapper, times(1)).markFinished(5L, 7L, "DONE");
        verify(importMapper, times(1)).refreshCounts(5L, 7L);
    }

    @Test
    void tickCatchesUnexpectedFailureAndReleasesRunningFlag() {
        when(itemMapper.resetStaleProcessing())
                .thenThrow(new RuntimeException("reset failed"))
                .thenReturn(0);
        when(importMapper.findRunnableImport()).thenReturn(null);
        BookmarkImportWorker worker = worker(true, 1);

        worker.tick();
        worker.tick();

        verify(itemMapper, times(2)).resetStaleProcessing();
        verify(importMapper, times(1)).findRunnableImport();
    }
}
