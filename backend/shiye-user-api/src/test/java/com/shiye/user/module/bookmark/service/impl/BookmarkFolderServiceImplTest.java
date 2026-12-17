package com.shiye.user.module.bookmark.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.user.module.bookmark.domain.dto.BookmarkFolderCreateRequest;
import com.shiye.user.module.bookmark.domain.dto.BookmarkFolderUpdateRequest;
import com.shiye.user.module.bookmark.domain.entity.BookmarkFolderEntity;
import com.shiye.user.module.bookmark.domain.vo.BookmarkFolderVO;
import com.shiye.user.module.bookmark.mapper.BookmarkFolderMapper;
import com.shiye.user.module.bookmark.support.BookmarkBrowser;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookmarkFolderServiceImplTest {

    private final BookmarkFolderMapper folderMapper = mock(BookmarkFolderMapper.class);
    private final BookmarkFolderServiceImpl service = new BookmarkFolderServiceImpl(folderMapper);

    private BookmarkFolderEntity folder(long id, long userId, String browser,
                                        String folderId, String path,
                                        Boolean primary, Boolean autoSync) {
        BookmarkFolderEntity entity = new BookmarkFolderEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setBrowser(browser);
        entity.setFolderId(folderId);
        entity.setFolderPath(path);
        entity.setIsPrimary(primary);
        entity.setAutoSync(autoSync);
        return entity;
    }

    @Test
    void listMapsFolders() {
        LocalDateTime synced = LocalDateTime.of(2026, 12, 17, 10, 0);
        BookmarkFolderEntity primary = folder(1L, 7L, "EDGE", "f1", "书签栏", true, true);
        primary.setLastSyncedAt(synced);
        BookmarkFolderEntity other = folder(2L, 7L, "CHROME", "f2", "其他", null, null);
        when(folderMapper.findByUserId(7L)).thenReturn(List.of(primary, other));

        List<BookmarkFolderVO> folders = service.list(7L);

        assertEquals(2, folders.size());
        assertEquals("1", folders.get(0).id());
        assertEquals("EDGE", folders.get(0).browser());
        assertTrue(folders.get(0).isPrimary());
        assertTrue(folders.get(0).autoSync());
        assertEquals(synced, folders.get(0).lastSyncedAt());
        assertFalse(folders.get(1).isPrimary());
        assertFalse(folders.get(1).autoSync());
    }

    @Test
    void createDefaultsSyncAndRejectsInvalidInput() {
        when(folderMapper.findByBrowserFolder(7L, "EDGE", "folder-1")).thenReturn(null);
        AtomicReference<BookmarkFolderEntity> saved = new AtomicReference<>();
        doAnswer(invocation -> {
            BookmarkFolderEntity entity = invocation.getArgument(0);
            entity.setId(10L);
            saved.set(entity);
            return 1;
        }).when(folderMapper).insert(any(BookmarkFolderEntity.class));
        when(folderMapper.findByIdAndUser(10L, 7L)).thenAnswer(invocation -> saved.get());

        BookmarkFolderVO created = service.create(7L,
                new BookmarkFolderCreateRequest("edge", " folder-1 ", " 书签栏 ", null, null));

        assertEquals("10", created.id());
        assertEquals("EDGE", created.browser());
        assertEquals("folder-1", created.folderId());
        assertEquals("书签栏", created.folderPath());
        assertFalse(created.isPrimary());
        assertTrue(created.autoSync());
        ArgumentCaptor<BookmarkFolderEntity> captor =
                ArgumentCaptor.forClass(BookmarkFolderEntity.class);
        verify(folderMapper).insert(captor.capture());
        assertEquals(7L, captor.getValue().getUserId());
        assertEquals("EDGE", captor.getValue().getBrowser());
        assertEquals("folder-1", captor.getValue().getFolderId());
        assertEquals("书签栏", captor.getValue().getFolderPath());
        assertFalse(captor.getValue().getIsPrimary());
        assertTrue(captor.getValue().getAutoSync());
        verify(folderMapper, never()).clearPrimary(7L);

        BizException badBrowser = assertThrows(BizException.class,
                () -> service.create(7L, new BookmarkFolderCreateRequest(
                        "SAFARI", "f", "path", null, null)));
        assertEquals(ErrorCode.VALIDATION_ERROR, badBrowser.getErrorCode());
        BizException blankPath = assertThrows(BizException.class,
                () -> service.create(7L, new BookmarkFolderCreateRequest(
                        "EDGE", "f", "   ", null, null)));
        assertEquals(ErrorCode.VALIDATION_ERROR, blankPath.getErrorCode());
        when(folderMapper.findByBrowserFolder(7L, "EDGE", "dup")).thenReturn(folder(
                9L, 7L, "EDGE", "dup", "书签栏", false, true));
        BizException duplicate = assertThrows(BizException.class,
                () -> service.create(7L, new BookmarkFolderCreateRequest(
                        "EDGE", "dup", "书签栏", null, null)));
        assertEquals(ErrorCode.CONFLICT, duplicate.getErrorCode());

        when(folderMapper.findByBrowserFolder(7L, "EDGE", "race")).thenReturn(null);
        doThrow(new DuplicateKeyException("dup")).when(folderMapper)
                .insert(any(BookmarkFolderEntity.class));
        BizException race = assertThrows(BizException.class,
                () -> service.create(7L, new BookmarkFolderCreateRequest(
                        "EDGE", "race", "书签栏", null, null)));
        assertEquals(ErrorCode.CONFLICT, race.getErrorCode());
    }

    @Test
    void createPrimaryClearsExistingPrimaryAndHonorsAutoSyncFalse() {
        when(folderMapper.findByBrowserFolder(7L, "CHROME", "folder-2")).thenReturn(null);
        AtomicReference<BookmarkFolderEntity> saved = new AtomicReference<>();
        doAnswer(invocation -> {
            BookmarkFolderEntity entity = invocation.getArgument(0);
            entity.setId(12L);
            saved.set(entity);
            return 1;
        }).when(folderMapper).insert(any(BookmarkFolderEntity.class));
        when(folderMapper.findByIdAndUser(12L, 7L)).thenAnswer(invocation -> saved.get());

        BookmarkFolderVO created = service.create(7L,
                new BookmarkFolderCreateRequest("chrome", "folder-2", "/书签/其他", true, false));

        assertTrue(created.isPrimary());
        assertFalse(created.autoSync());
        verify(folderMapper).clearPrimary(7L);
        assertEquals(true, saved.get().getIsPrimary());
        assertEquals(false, saved.get().getAutoSync());
    }

    @Test
    void updateTogglesPrimaryAndPreservesDefaults() {
        BookmarkFolderEntity current = folder(1L, 7L, "EDGE", "f1", "书签栏", false, true);
        when(folderMapper.findByIdAndUser(1L, 7L)).thenReturn(current);
        doAnswer(invocation -> {
            current.setIsPrimary(invocation.getArgument(2));
            current.setAutoSync(invocation.getArgument(3));
            return 1;
        }).when(folderMapper).updateSettings(1L, 7L, true, true);

        BookmarkFolderVO updated = service.update(7L, 1L,
                new BookmarkFolderUpdateRequest(true, null));

        assertTrue(updated.isPrimary());
        assertTrue(updated.autoSync());
        verify(folderMapper).clearPrimary(7L);
        verify(folderMapper).updateSettings(1L, 7L, true, true);
    }

    @Test
    void updateKeepsExistingPrimaryAndHandlesNullFlags() {
        BookmarkFolderEntity current = folder(1L, 7L, "EDGE", "f1", "书签栏", true, null);
        when(folderMapper.findByIdAndUser(1L, 7L)).thenReturn(current);
        doAnswer(invocation -> {
            current.setIsPrimary(invocation.getArgument(2));
            current.setAutoSync(invocation.getArgument(3));
            return 1;
        }).when(folderMapper).updateSettings(1L, 7L, true, false);

        BookmarkFolderVO updated = service.update(7L, 1L,
                new BookmarkFolderUpdateRequest(null, false));

        assertTrue(updated.isPrimary());
        assertFalse(updated.autoSync());
        verify(folderMapper, never()).clearPrimary(7L);

        BookmarkFolderEntity missing = folder(2L, 7L, "EDGE", "f2", "其他", null, null);
        when(folderMapper.findByIdAndUser(2L, 7L)).thenReturn(missing);
        doAnswer(invocation -> {
            missing.setIsPrimary(invocation.getArgument(2));
            missing.setAutoSync(invocation.getArgument(3));
            return 1;
        }).when(folderMapper).updateSettings(2L, 7L, false, false);
        BookmarkFolderVO nullFlags = service.update(7L, 2L,
                new BookmarkFolderUpdateRequest(null, null));
        assertFalse(nullFlags.isPrimary());
        assertFalse(nullFlags.autoSync());
        verify(folderMapper).updateSettings(2L, 7L, false, false);

        when(folderMapper.findByIdAndUser(404L, 7L)).thenReturn(null);
        BizException notFound = assertThrows(BizException.class,
                () -> service.update(7L, 404L, new BookmarkFolderUpdateRequest(true, true)));
        assertEquals(ErrorCode.NOT_FOUND, notFound.getErrorCode());
    }

    @Test
    void ensureFolderReusesExistingAndUpdatesChangedPath() {
        BookmarkFolderEntity existing = folder(1L, 7L, "EDGE", "f1", "旧路径", false, true);
        when(folderMapper.findByBrowserFolder(7L, "EDGE", "f1")).thenReturn(existing);

        BookmarkFolderEntity same = service.ensureFolder(
                7L, BookmarkBrowser.EDGE, "f1", "旧路径");
        assertSame(existing, same);
        verify(folderMapper, never()).updatePath(anyLong(), anyLong(), anyString());
        verify(folderMapper, never()).insert(any());

        when(folderMapper.findByBrowserFolder(7L, "EDGE", "f1"))
                .thenReturn(existing);
        BookmarkFolderEntity changed = service.ensureFolder(
                7L, BookmarkBrowser.EDGE, "f1", "新路径");
        assertSame(existing, changed);
        assertEquals("新路径", changed.getFolderPath());
        verify(folderMapper).updatePath(1L, 7L, "新路径");
    }

    @Test
    void ensureFolderInsertsNewAndRecoversOrRethrowsDuplicateRace() {
        when(folderMapper.findByBrowserFolder(7L, "FIREFOX", "root")).thenReturn(null);
        doAnswer(invocation -> {
            BookmarkFolderEntity entity = invocation.getArgument(0);
            entity.setId(20L);
            return 1;
        }).when(folderMapper).insert(any(BookmarkFolderEntity.class));

        BookmarkFolderEntity created = service.ensureFolder(
                7L, BookmarkBrowser.FIREFOX, "root", "书签栏");

        assertEquals(20L, created.getId());
        assertEquals(7L, created.getUserId());
        assertEquals("FIREFOX", created.getBrowser());
        assertEquals("root", created.getFolderId());
        assertEquals("书签栏", created.getFolderPath());
        assertEquals(false, created.getIsPrimary());
        assertEquals(true, created.getAutoSync());

        BookmarkFolderEntity raced = folder(21L, 7L, "CHROME", "race", "书签栏", false, true);
        when(folderMapper.findByBrowserFolder(7L, "CHROME", "race"))
                .thenReturn(null, raced);
        doThrow(new DuplicateKeyException("dup")).when(folderMapper)
                .insert(any(BookmarkFolderEntity.class));

        assertSame(raced, service.ensureFolder(7L, BookmarkBrowser.CHROME, "race", "书签栏"));
        verify(folderMapper, times(2)).findByBrowserFolder(7L, "CHROME", "race");

        when(folderMapper.findByBrowserFolder(7L, "CHROME", "broken")).thenReturn(null);
        assertThrows(DuplicateKeyException.class,
                () -> service.ensureFolder(7L, BookmarkBrowser.CHROME, "broken", "书签栏"));
    }

    @Test
    void delegatesMarkSyncedAndExistsForUser() {
        service.markSynced(7L, 9L);
        verify(folderMapper).markSynced(9L, 7L);

        when(folderMapper.findByIdAndUser(9L, 7L))
                .thenReturn(folder(9L, 7L, "EDGE", "f", "书签栏", false, true));
        assertTrue(service.existsForUser(7L, 9L));

        when(folderMapper.findByIdAndUser(10L, 7L)).thenReturn(null);
        assertFalse(service.existsForUser(7L, 10L));
    }
}
