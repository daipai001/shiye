package com.shiye.user.module.file.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.user.module.file.domain.entity.FileAssetEntity;
import com.shiye.user.module.file.mapper.FileAssetMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileAssetServiceImplTest {

    @TempDir
    Path tempDir;

    private final FileAssetMapper mapper = mock(FileAssetMapper.class);

    private FileAssetServiceImpl service(Path uploadRoot) {
        return new FileAssetServiceImpl(mapper, uploadRoot.toString());
    }

    private FileAssetEntity asset(long id, String storageType, String objectKey) {
        FileAssetEntity entity = new FileAssetEntity();
        entity.setId(id);
        entity.setUserId(7L);
        entity.setStorageType(storageType);
        entity.setObjectKey(objectKey);
        return entity;
    }

    @Test
    void findOrCreateReturnsExistingAssetWithoutWriting() {
        FileAssetEntity existing = asset(9L, "LOCAL", "old/key.md");
        when(mapper.findByUserAndSha(7L, "sha")).thenReturn(existing);

        FileAssetEntity result = service(tempDir.resolve("uploads"))
                .findOrCreate(7L, new byte[] { 1 }, "a.md", "text/markdown", "sha", ".md");

        assertSame(existing, result);
        verify(mapper, never()).insert(any());
    }

    @Test
    void findOrCreateWritesFileTruncatesMetadataAndInserts() throws Exception {
        Path uploadRoot = tempDir.resolve("uploads");
        FileAssetServiceImpl service = service(uploadRoot);
        when(mapper.findByUserAndSha(7L, "sha")).thenReturn(null);
        when(mapper.insert(any(FileAssetEntity.class))).thenAnswer(invocation -> {
            FileAssetEntity entity = invocation.getArgument(0);
            entity.setId(55L);
            return 1;
        });
        byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);

        FileAssetEntity entity = service.findOrCreate(7L, bytes, "n".repeat(300),
                "m".repeat(200), "sha", " MD ");

        assertEquals(55L, entity.getId());
        assertEquals(7L, entity.getUserId());
        assertEquals("LOCAL", entity.getStorageType());
        assertEquals(255, entity.getOriginalName().length());
        assertEquals(128, entity.getMimeType().length());
        assertEquals(5L, entity.getSizeBytes());
        assertEquals("sha", entity.getSha256());
        assertEquals("READY", entity.getStatus());
        assertTrue(entity.getObjectKey().startsWith("7/"));
        assertTrue(entity.getObjectKey().endsWith(".md"));
        Path saved = uploadRoot.resolve(entity.getObjectKey());
        assertTrue(Files.exists(saved));
        assertArrayEquals(bytes, Files.readAllBytes(saved));
        verify(mapper).insert(entity);
    }

    @Test
    void findOrCreateFallsBackToBinExtensionAndDefaultMetadata() {
        Path uploadRoot = tempDir.resolve("uploads");
        FileAssetServiceImpl service = service(uploadRoot);
        when(mapper.insert(any(FileAssetEntity.class))).thenAnswer(invocation -> {
            FileAssetEntity entity = invocation.getArgument(0);
            entity.setId(1L);
            return 1;
        });
        byte[] bytes = new byte[] { 1 };

        String[] extensions = { null, "   ", "tar.gz", "TOOLONGEXTENSION", "json", ".EXE" };
        String[] expectedSuffixes = { ".bin", ".bin", ".bin", ".bin", ".json", ".exe" };
        ArgumentCaptor<FileAssetEntity> captor =
                ArgumentCaptor.forClass(FileAssetEntity.class);
        for (int i = 0; i < extensions.length; i++) {
            FileAssetEntity entity = service.findOrCreate(7L, bytes, "   ", null,
                    "sha-" + i, extensions[i]);
            assertTrue(entity.getObjectKey().endsWith(expectedSuffixes[i]),
                    () -> "unexpected object key: " + entity.getObjectKey());
        }

        verify(mapper, times(extensions.length)).insert(captor.capture());
        FileAssetEntity first = captor.getAllValues().get(0);
        assertEquals("upload", first.getOriginalName());
        assertEquals("upload", first.getMimeType());
    }

    @Test
    void findOrCreateRecoversFromDuplicateKeyByReturningExisting() {
        Path uploadRoot = tempDir.resolve("uploads");
        FileAssetServiceImpl service = service(uploadRoot);
        FileAssetEntity duplicated = asset(66L, "LOCAL", "dup/key.md");
        when(mapper.findByUserAndSha(7L, "sha")).thenReturn(null, duplicated);
        AtomicReference<FileAssetEntity> attempted = new AtomicReference<>();
        when(mapper.insert(any(FileAssetEntity.class))).thenAnswer(invocation -> {
            attempted.set(invocation.getArgument(0));
            throw new DuplicateKeyException("dup");
        });

        FileAssetEntity result = service.findOrCreate(7L,
                new byte[] { 1, 2 }, "a.md", "text/markdown", "sha", ".md");

        assertSame(duplicated, result);
        assertFalse(Files.exists(uploadRoot.resolve(attempted.get().getObjectKey())));
        verify(mapper, times(2)).findByUserAndSha(7L, "sha");
    }

    @Test
    void findOrCreateRethrowsDuplicateKeyWhenNoExistingRowFound() {
        Path uploadRoot = tempDir.resolve("uploads");
        FileAssetServiceImpl service = service(uploadRoot);
        when(mapper.findByUserAndSha(7L, "sha")).thenReturn(null);
        AtomicReference<FileAssetEntity> attempted = new AtomicReference<>();
        when(mapper.insert(any(FileAssetEntity.class))).thenAnswer(invocation -> {
            attempted.set(invocation.getArgument(0));
            throw new DuplicateKeyException("dup");
        });

        assertThrows(DuplicateKeyException.class, () -> service.findOrCreate(7L,
                new byte[] { 1 }, "a.md", "text/markdown", "sha", ".md"));

        assertFalse(Files.exists(uploadRoot.resolve(attempted.get().getObjectKey())));
        verify(mapper, times(2)).findByUserAndSha(7L, "sha");
    }

    @Test
    void findOrCreateWrapsIoFailureAndDeletesFileOnRuntimeFailure() throws Exception {
        Path notDirectory = tempDir.resolve("not-a-directory");
        Files.writeString(notDirectory, "x");
        when(mapper.findByUserAndSha(7L, "sha-io")).thenReturn(null);

        BizException io = assertThrows(BizException.class, () -> service(notDirectory)
                .findOrCreate(7L, new byte[] { 1 }, "a.md", "text/markdown", "sha-io", ".md"));
        assertEquals(ErrorCode.INTERNAL_ERROR, io.getErrorCode());
        verify(mapper, never()).insert(any());

        Path uploadRoot = tempDir.resolve("uploads-runtime");
        FileAssetServiceImpl service = service(uploadRoot);
        when(mapper.findByUserAndSha(7L, "sha-runtime")).thenReturn(null);
        AtomicReference<FileAssetEntity> attempted = new AtomicReference<>();
        when(mapper.insert(any(FileAssetEntity.class))).thenAnswer(invocation -> {
            attempted.set(invocation.getArgument(0));
            throw new RuntimeException("db down");
        });

        RuntimeException runtime = assertThrows(RuntimeException.class,
                () -> service.findOrCreate(7L, new byte[] { 1 }, "a.md", "text/markdown",
                        "sha-runtime", ".md"));

        assertEquals("db down", runtime.getMessage());
        assertFalse(Files.exists(uploadRoot.resolve(attempted.get().getObjectKey())));
    }

    @Test
    void deleteAllForUserDeletesLocalFilesInsideRootOnlyAndDeletesRows() throws Exception {
        Path uploadRoot = tempDir.resolve("uploads");
        FileAssetServiceImpl service = service(uploadRoot);
        Path stored = uploadRoot.resolve("7/202612/a.txt");
        Files.createDirectories(stored.getParent());
        Files.writeString(stored, "asset");
        Path outside = tempDir.resolve("outside.txt");
        Files.writeString(outside, "outside");
        when(mapper.findByUser(7L)).thenReturn(List.of(
                asset(1L, "LOCAL", "7/202612/a.txt"),
                asset(2L, "LOCAL", "../outside.txt"),
                asset(3L, "S3", "bucket/key.txt"),
                asset(4L, "LOCAL", null)));

        service.deleteAllForUser(7L);

        assertFalse(Files.exists(stored));
        assertTrue(Files.exists(outside));
        verify(mapper).deleteById(1L);
        verify(mapper).deleteById(2L);
        verify(mapper).deleteById(3L);
        verify(mapper).deleteById(4L);
    }
}
