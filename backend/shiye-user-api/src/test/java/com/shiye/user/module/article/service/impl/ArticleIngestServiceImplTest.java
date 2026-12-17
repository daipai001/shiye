package com.shiye.user.module.article.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.security.Hashes;
import com.shiye.user.common.ai.embedding.EmbeddingException;
import com.shiye.user.common.ai.embedding.EmbeddingService;
import com.shiye.user.common.ai.vector.ChunkVectorStore;
import com.shiye.user.common.ai.vector.VectorStoreException;
import com.shiye.user.common.util.UrlNormalizer;
import com.shiye.user.module.article.domain.entity.ArticleChunkEntity;
import com.shiye.user.module.article.domain.entity.ArticleEntity;
import com.shiye.user.module.article.mapper.ArticleChunkMapper;
import com.shiye.user.module.article.mapper.ArticleFolderMapper;
import com.shiye.user.module.article.mapper.ArticleMapper;
import com.shiye.user.module.article.service.ArticleEnrichmentService;
import com.shiye.user.module.article.service.ArticleIngestLockService;
import com.shiye.user.module.article.service.ArticleIngestService.IngestOutcome;
import com.shiye.user.module.article.service.ArticleIngestService.UploadOutcome;
import com.shiye.user.module.article.service.ArticleUploadRateLimitService;
import com.shiye.user.module.article.support.ExtractedUpload;
import com.shiye.user.module.article.support.FetchedPage;
import com.shiye.user.module.article.support.HtmlArticleParser;
import com.shiye.user.module.article.support.HttpPageFetcher;
import com.shiye.user.module.article.support.IngestException;
import com.shiye.user.module.article.support.ParsedArticle;
import com.shiye.user.module.article.support.TextChunk;
import com.shiye.user.module.article.support.TextChunker;
import com.shiye.user.module.article.support.UploadTextExtractor;
import com.shiye.user.module.file.domain.entity.FileAssetEntity;
import com.shiye.user.module.file.service.FileAssetService;
import com.shiye.user.module.ingest.service.IngestTaskService;
import com.shiye.user.module.usage.service.UsageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ArticleIngestServiceImplTest {

    private static final String URL = "https://example.com/article";
    private static final UrlNormalizer.Normalized NORMALIZED = UrlNormalizer.normalize(URL);
    private static final String URL_HASH = NORMALIZED.urlHash();
    private static final String NORMALIZED_URL = NORMALIZED.normalizedUrl();
    private static final String LONG_CONTENT =
            "RAG chunk overlap and citation validation. ".repeat(3).trim();

    private final ArticleMapper articleMapper = mock(ArticleMapper.class);
    private final ArticleChunkMapper chunkMapper = mock(ArticleChunkMapper.class);
    private final ArticleFolderMapper folderMapper = mock(ArticleFolderMapper.class);
    private final HttpPageFetcher pageFetcher = mock(HttpPageFetcher.class);
    private final HtmlArticleParser articleParser = mock(HtmlArticleParser.class);
    private final TextChunker textChunker = mock(TextChunker.class);
    private final EmbeddingService embeddingService = mock(EmbeddingService.class);
    private final ChunkVectorStore vectorStore = mock(ChunkVectorStore.class);
    private final ArticleEnrichmentService enrichmentService = mock(ArticleEnrichmentService.class);
    private final FileAssetService fileAssetService = mock(FileAssetService.class);
    private final UploadTextExtractor uploadTextExtractor = mock(UploadTextExtractor.class);
    private final ArticleUploadRateLimitService uploadRateLimitService =
            mock(ArticleUploadRateLimitService.class);
    private final UsageService usageService = mock(UsageService.class);
    private final IngestTaskService ingestTaskService = mock(IngestTaskService.class);
    private final ArticleIngestLockService ingestLockService = mock(ArticleIngestLockService.class);

    private ArticleIngestServiceImpl service;

    @BeforeEach
    void setUp() {
        service = buildService(Runnable::run, 1024);
        when(ingestTaskService.begin(anyLong(), anyLong(), anyString(), anyString())).thenReturn(1L);
        when(ingestLockService.tryAcquire(anyLong())).thenReturn("lock-token");
        when(embeddingService.model()).thenReturn("embed-model");
        when(embeddingService.dimension()).thenReturn(1024);
        when(articleMapper.insert(any(ArticleEntity.class))).thenAnswer(invocation -> {
            ArticleEntity article = invocation.getArgument(0);
            if (article.getId() == null) {
                article.setId(100L);
            }
            return 1;
        });
    }

    private ArticleIngestServiceImpl buildService(Executor executor, int maxUploadBytes) {
        return new ArticleIngestServiceImpl(
                articleMapper,
                chunkMapper,
                folderMapper,
                pageFetcher,
                articleParser,
                textChunker,
                embeddingService,
                vectorStore,
                enrichmentService,
                fileAssetService,
                uploadTextExtractor,
                uploadRateLimitService,
                usageService,
                ingestTaskService,
                executor,
                ingestLockService,
                500000,
                maxUploadBytes
        );
    }

    private ArticleEntity article(long id, long userId, String status) {
        ArticleEntity entity = new ArticleEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setStatus(status);
        return entity;
    }

    private FileAssetEntity asset(long id) {
        FileAssetEntity entity = new FileAssetEntity();
        entity.setId(id);
        return entity;
    }

    private List<TextChunk> twoChunks() {
        return List.of(
                new TextChunk(0, "chunk zero content", 0, 18, 4, "hash-zero"),
                new TextChunk(1, "chunk one content", 18, 35, 4, "hash-one")
        );
    }

    private List<ArticleChunkEntity> storedChunks(List<TextChunk> chunks) {
        List<ArticleChunkEntity> entities = new ArrayList<>();
        long id = 1001L;
        for (TextChunk chunk : chunks) {
            ArticleChunkEntity entity = new ArticleChunkEntity();
            entity.setId(id++);
            entity.setArticleId(100L);
            entity.setUserId(7L);
            entity.setChunkIndex(chunk.index());
            entity.setContent(chunk.content());
            entity.setTokenCount(chunk.tokenCount());
            entity.setCharStart(chunk.charStart());
            entity.setCharEnd(chunk.charEnd());
            entities.add(entity);
        }
        return entities;
    }

    private void stubContentPipeline(String content) {
        List<TextChunk> chunks = twoChunks();
        when(textChunker.chunk(content)).thenReturn(chunks);
        when(chunkMapper.findByArticle(100L, 7L)).thenReturn(List.of(), storedChunks(chunks));
    }

    private void stubParser(String title) {
        when(pageFetcher.fetch(NORMALIZED_URL))
                .thenReturn(new FetchedPage(new byte[] { 1 }, "text/html", NORMALIZED_URL));
        when(articleParser.parse(any(byte[].class), eq(NORMALIZED_URL), eq(title)))
                .thenReturn(new ParsedArticle(
                        "Parsed title", "author", "summary", LONG_CONTENT, "en", 30));
    }

    @Test
    void ingestBookmarkFetchesParsesChunksIndexesAndEnriches() {
        when(articleMapper.findByUserAndUrlHash(7L, URL_HASH)).thenReturn(null);
        stubParser("Bookmark title");
        stubContentPipeline(LONG_CONTENT);
        when(embeddingService.embed(anyList()))
                .thenReturn(List.of(new float[] { 1f }, new float[] { 2f }));

        IngestOutcome outcome = service.ingestBookmark(7L, 9L, "/Research", URL, "Bookmark title");

        assertEquals(100L, outcome.articleId());
        assertFalse(outcome.duplicate());
        verify(folderMapper).insertIgnore(100L, 7L, 9L, "/Research");
        verify(ingestTaskService).begin(7L, 100L, "BOOKMARK", "FETCH");
        verify(ingestTaskService).advance(1L, "PARSE");
        verify(ingestTaskService).advance(1L, "CHUNK");
        verify(ingestTaskService).advance(1L, "EMBED");
        verify(ingestTaskService).advance(1L, "INDEX");
        verify(ingestTaskService).complete(1L);
        verify(articleMapper).updateParsed(
                eq(100L), eq(7L), eq("Parsed title"), eq("author"), eq("summary"),
                eq(LONG_CONTENT), anyString(), eq(30), eq("en"), any(LocalDateTime.class),
                eq("CHUNKING"));
        verify(articleMapper).updateStatus(100L, 7L, "PARSING");
        verify(articleMapper).updateStatus(100L, 7L, "EMBEDDING");
        verify(articleMapper).updateStatus(100L, 7L, "READY");
        verify(chunkMapper).assignVectorIds(100L, 7L);
        verify(vectorStore, times(2)).upsert(
                eq(7L), eq(100L), anyLong(), eq("embed-model"), anyString(),
                anyInt(), anyInt(), any(float[].class));
        verify(usageService).recordEmbedding(
                eq(7L), anyString(), eq("WEB"), eq("embed-model"), eq(8), anyInt(), eq(100L));
        verify(enrichmentService).enrichAsync(7L, 100L);
        verify(ingestLockService).release(100L, "lock-token");
    }

    @Test
    void ingestBookmarkSkipsReadyArticleAndLinksFolder() {
        when(articleMapper.findByUserAndUrlHash(7L, URL_HASH))
                .thenReturn(article(55L, 7L, "READY"));

        IngestOutcome outcome = service.ingestBookmark(7L, 3L, "/Inbox", URL, "Title");

        assertEquals(55L, outcome.articleId());
        assertTrue(outcome.duplicate());
        verify(folderMapper).insertIgnore(55L, 7L, 3L, "/Inbox");
        verify(ingestLockService, never()).tryAcquire(anyLong());
        verify(pageFetcher, never()).fetch(anyString());
        verify(ingestTaskService, never()).begin(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void ingestBookmarkFailsWhenLockIsHeld() {
        when(articleMapper.findByUserAndUrlHash(7L, URL_HASH))
                .thenReturn(article(56L, 7L, "PENDING"));
        when(ingestLockService.tryAcquire(56L)).thenReturn(null);

        IngestException ex = assertThrows(IngestException.class,
                () -> service.ingestBookmark(7L, 3L, "/Inbox", URL, "Title"));

        assertEquals("INGEST_IN_PROGRESS", ex.getCode());
        verify(ingestLockService, never()).release(anyLong(), anyString());
        verify(ingestTaskService, never()).begin(anyLong(), anyLong(), anyString(), anyString());
        verify(pageFetcher, never()).fetch(anyString());
    }

    @Test
    void collectPageRejectsBlankContent() {
        IngestException ex = assertThrows(IngestException.class,
                () -> service.collectPage(7L, URL, "Title", "   "));

        assertEquals("EMPTY_CONTENT", ex.getCode());
        verify(articleMapper, never()).findByUserAndUrlHash(anyLong(), anyString());
    }

    @Test
    void collectPageSkipsReadyArticleWithSameContentHash() {
        ArticleEntity existing = article(60L, 7L, "READY");
        existing.setContentHash(Hashes.sha256Hex(LONG_CONTENT));
        when(articleMapper.findByUserAndUrlHash(7L, URL_HASH)).thenReturn(existing);

        IngestOutcome outcome = service.collectPage(7L, 2L, "/Notes", URL, "Title", LONG_CONTENT);

        assertEquals(60L, outcome.articleId());
        assertTrue(outcome.duplicate());
        verify(folderMapper).insertIgnore(60L, 7L, 2L, "/Notes");
        verify(ingestLockService, never()).tryAcquire(anyLong());
        verify(ingestTaskService, never()).begin(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void collectPageFailsWhenEmbeddingCountMismatchesChunks() {
        when(articleMapper.findByUserAndUrlHash(7L, URL_HASH)).thenReturn(null);
        stubContentPipeline(LONG_CONTENT);
        when(embeddingService.embed(anyList())).thenReturn(List.of(new float[] { 1f }));

        IngestException ex = assertThrows(IngestException.class,
                () -> service.collectPage(7L, URL, "Title", LONG_CONTENT));

        assertEquals("EMBEDDING_BAD_RESPONSE", ex.getCode());
        verify(ingestTaskService).fail(eq(1L), eq("EMBEDDING_BAD_RESPONSE"), anyString());
        verify(articleMapper).updateStatus(100L, 7L, "FAILED");
        verify(ingestLockService).release(100L, "lock-token");
        verify(enrichmentService, never()).enrichAsync(anyLong(), anyLong());
    }

    @Test
    void collectPageWrapsEmbeddingFailure() {
        when(articleMapper.findByUserAndUrlHash(7L, URL_HASH)).thenReturn(null);
        stubContentPipeline(LONG_CONTENT);
        when(embeddingService.embed(anyList()))
                .thenThrow(new EmbeddingException("EMBEDDING_FAILED", "ollama down"));

        IngestException ex = assertThrows(IngestException.class,
                () -> service.collectPage(7L, URL, "Title", LONG_CONTENT));

        assertEquals("EMBEDDING_FAILED", ex.getCode());
        verify(ingestTaskService).fail(1L, "EMBEDDING_FAILED", "ollama down");
        verify(articleMapper).updateStatus(100L, 7L, "FAILED");
        verify(ingestLockService).release(100L, "lock-token");
    }

    @Test
    void ingestBookmarkWrapsVectorStoreFailure() {
        when(articleMapper.findByUserAndUrlHash(7L, URL_HASH)).thenReturn(null);
        stubParser("Title");
        stubContentPipeline(LONG_CONTENT);
        when(embeddingService.embed(anyList()))
                .thenReturn(List.of(new float[] { 1f }, new float[] { 2f }));
        doThrow(new VectorStoreException("qdrant down")).when(vectorStore).upsert(
                anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                anyInt(), anyInt(), any(float[].class));

        IngestException ex = assertThrows(IngestException.class,
                () -> service.ingestBookmark(7L, 0L, null, URL, "Title"));

        assertEquals("VECTOR_STORE_UNAVAILABLE", ex.getCode());
        verify(ingestTaskService).fail(eq(1L), eq("VECTOR_STORE_UNAVAILABLE"), anyString());
        verify(articleMapper).updateStatus(100L, 7L, "FAILED");
        verify(ingestLockService).release(100L, "lock-token");
    }

    @Test
    void ingestBookmarkWrapsUnexpectedParserFailure() {
        when(articleMapper.findByUserAndUrlHash(7L, URL_HASH)).thenReturn(null);
        when(pageFetcher.fetch(NORMALIZED_URL))
                .thenReturn(new FetchedPage(new byte[] { 1 }, "text/html", NORMALIZED_URL));
        when(articleParser.parse(any(byte[].class), eq(NORMALIZED_URL), eq("Title")))
                .thenThrow(new IllegalStateException("parser bug"));

        IngestException ex = assertThrows(IngestException.class,
                () -> service.ingestBookmark(7L, 0L, null, URL, "Title"));

        assertEquals("INGEST_FAILED", ex.getCode());
        verify(ingestTaskService).fail(1L, "INGEST_FAILED", "parser bug");
        verify(articleMapper).updateStatus(100L, 7L, "FAILED");
        verify(ingestLockService).release(100L, "lock-token");
    }

    @Test
    void ingestBookmarkReactivatesSoftDeletedArticleOnDuplicateInsert() {
        when(articleMapper.findByUserAndUrlHash(7L, URL_HASH)).thenReturn(null);
        when(articleMapper.insert(any(ArticleEntity.class)))
                .thenThrow(new DuplicateKeyException("duplicate"));
        ArticleEntity deleted = article(77L, 7L, "READY");
        deleted.setDeletedAt(LocalDateTime.now());
        deleted.setTitle("old");
        deleted.setSourceType("BOOKMARK");
        when(articleMapper.findByUserAndUrlHashIncludingDeleted(7L, URL_HASH)).thenReturn(deleted);
        when(pageFetcher.fetch(NORMALIZED_URL))
                .thenThrow(new IngestException("FETCH_FAILED", "site down"));

        IngestException ex = assertThrows(IngestException.class,
                () -> service.ingestBookmark(7L, 0L, null, URL, "New title"));

        assertEquals("FETCH_FAILED", ex.getCode());
        verify(articleMapper).reactivate(77L, 7L, "New title", "BOOKMARK");
        verify(ingestTaskService).begin(7L, 77L, "BOOKMARK", "FETCH");
        verify(articleMapper).updateStatus(77L, 7L, "FAILED");
        verify(ingestLockService).release(77L, "lock-token");
    }

    @Test
    void uploadRejectsEmptyOversizedAndRateLimitedFiles() {
        IngestException empty = assertThrows(IngestException.class,
                () -> service.upload(7L, "note.md", "text/markdown", new byte[0], null));
        assertEquals("EMPTY_FILE", empty.getCode());

        IngestException oversized = assertThrows(IngestException.class,
                () -> service.upload(7L, "note.md", "text/markdown", new byte[1025], null));
        assertEquals("FILE_TOO_LARGE", oversized.getCode());

        doThrow(new BizException(ErrorCode.RATE_LIMITED, "too fast"))
                .when(uploadRateLimitService).check(7L);
        BizException limited = assertThrows(BizException.class,
                () -> service.upload(7L, "note.md", "text/markdown", new byte[] { 1 }, null));
        assertEquals(ErrorCode.RATE_LIMITED, limited.getErrorCode());
        verify(uploadTextExtractor, never()).extract(anyString(), any(), any());
    }

    @Test
    void uploadReturnsDuplicateForExistingReadyAsset() {
        byte[] bytes = "hello markdown".getBytes(StandardCharsets.UTF_8);
        when(uploadTextExtractor.extract(eq("note.md"), eq("text/markdown"), any(byte[].class)))
                .thenReturn(new ExtractedUpload(LONG_CONTENT, ".md", "text/markdown"));
        when(fileAssetService.findOrCreate(
                eq(7L), any(byte[].class), eq("note.md"), eq("text/markdown"),
                eq(Hashes.sha256Hex(bytes)), eq(".md"))).thenReturn(asset(501L));
        ArticleEntity existing = article(88L, 7L, "READY");
        existing.setFileAssetId(501L);
        when(articleMapper.findByFileAsset(7L, 501L)).thenReturn(existing);

        UploadOutcome outcome = service.upload(7L, "note.md", "text/markdown", bytes, null);

        assertEquals(501L, outcome.fileAssetId());
        assertEquals(88L, outcome.articleId());
        assertTrue(outcome.duplicate());
        verify(ingestLockService, never()).tryAcquire(anyLong());
        verify(ingestTaskService, never()).begin(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void uploadPersistsNewArticleWithDefaultTitle() {
        byte[] bytes = "hello markdown".getBytes(StandardCharsets.UTF_8);
        when(uploadTextExtractor.extract(eq("note.md"), eq("text/markdown"), any(byte[].class)))
                .thenReturn(new ExtractedUpload(LONG_CONTENT, ".md", "text/markdown"));
        when(fileAssetService.findOrCreate(
                eq(7L), any(byte[].class), eq("note.md"), eq("text/markdown"),
                eq(Hashes.sha256Hex(bytes)), eq(".md"))).thenReturn(asset(501L));
        when(articleMapper.findByFileAsset(7L, 501L)).thenReturn(null);
        stubContentPipeline(LONG_CONTENT);
        when(embeddingService.embed(anyList()))
                .thenReturn(List.of(new float[] { 1f }, new float[] { 2f }));

        UploadOutcome outcome = service.upload(7L, "docs\\note.md", "text/markdown", bytes, null);

        assertEquals(501L, outcome.fileAssetId());
        assertEquals(100L, outcome.articleId());
        assertFalse(outcome.duplicate());
        ArgumentCaptor<ArticleEntity> captor = ArgumentCaptor.forClass(ArticleEntity.class);
        verify(articleMapper).insert(captor.capture());
        assertEquals("note", captor.getValue().getTitle());
        assertEquals("UPLOAD", captor.getValue().getSourceType());
        verify(ingestTaskService).begin(7L, 100L, "UPLOAD", "CHUNK");
        verify(articleMapper).updateStatus(100L, 7L, "READY");
        verify(enrichmentService).enrichAsync(7L, 100L);
        verify(ingestLockService).release(100L, "lock-token");
    }

    @Test
    void reindexValidatesArticleUrlAndLock() {
        BizException missing = assertThrows(BizException.class, () -> service.reindex(7L, 404L));
        assertEquals(ErrorCode.ARTICLE_NOT_FOUND, missing.getErrorCode());

        ArticleEntity uploadArticle = article(101L, 7L, "READY");
        uploadArticle.setUrl(null);
        when(articleMapper.findByIdAndUser(101L, 7L)).thenReturn(uploadArticle);
        BizException noUrl = assertThrows(BizException.class, () -> service.reindex(7L, 101L));
        assertEquals(ErrorCode.VALIDATION_ERROR, noUrl.getErrorCode());

        ArticleEntity locked = article(102L, 7L, "READY");
        locked.setUrl(URL);
        when(articleMapper.findByIdAndUser(102L, 7L)).thenReturn(locked);
        when(ingestLockService.tryAcquire(102L)).thenReturn(null);
        BizException busy = assertThrows(BizException.class, () -> service.reindex(7L, 102L));
        assertEquals(ErrorCode.INGEST_IN_PROGRESS, busy.getErrorCode());
        verify(ingestTaskService, never()).begin(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void reindexRestoresReadyWhenRefetchFails() {
        ArticleEntity article = article(103L, 7L, "READY");
        article.setUrl(URL);
        article.setTitle("Old title");
        article.setSourceType("BOOKMARK");
        when(articleMapper.findByIdAndUser(103L, 7L)).thenReturn(article);
        when(ingestLockService.tryAcquire(103L)).thenReturn("reindex-token");
        when(pageFetcher.fetch(NORMALIZED_URL))
                .thenThrow(new IngestException("FETCH_FAILED", "site down"));

        service.reindex(7L, 103L);

        verify(ingestTaskService).begin(7L, 103L, "BOOKMARK", "FETCH");
        verify(ingestTaskService).fail(eq(1L), eq("FETCH_FAILED"), eq("site down"));
        verify(articleMapper).updateStatus(103L, 7L, "FAILED");
        verify(articleMapper).updateStatus(103L, 7L, "READY");
        verify(ingestLockService).release(103L, "reindex-token");
        verify(enrichmentService, never()).enrichAsync(anyLong(), anyLong());
    }

    @Test
    void reindexParseEmptyFailureDoesNotRestoreReady() {
        ArticleEntity article = article(105L, 7L, "READY");
        article.setUrl(URL);
        article.setTitle("Old title");
        article.setSourceType("MANUAL");
        when(articleMapper.findByIdAndUser(105L, 7L)).thenReturn(article);
        when(ingestLockService.tryAcquire(105L)).thenReturn("reindex-token");
        when(pageFetcher.fetch(NORMALIZED_URL))
                .thenReturn(new FetchedPage(new byte[] { 1 }, "text/html", NORMALIZED_URL));
        when(articleParser.parse(any(byte[].class), eq(NORMALIZED_URL), eq("Old title")))
                .thenReturn(new ParsedArticle(
                        "Parsed title", null, null, "too short", null, 2));

        service.reindex(7L, 105L);

        verify(ingestTaskService).begin(7L, 105L, "MANUAL", "FETCH");
        verify(ingestTaskService).fail(eq(1L), eq("PARSE_EMPTY"), anyString());
        verify(articleMapper).updateStatus(105L, 7L, "FAILED");
        verify(articleMapper, never()).updateStatus(105L, 7L, "READY");
        verify(ingestLockService).release(105L, "reindex-token");
    }

    @Test
    void reindexReleasesLockWhenExecutorRejects() {
        ArticleEntity article = article(104L, 7L, "READY");
        article.setUrl(URL);
        when(articleMapper.findByIdAndUser(104L, 7L)).thenReturn(article);
        when(ingestLockService.tryAcquire(104L)).thenReturn("reindex-token");
        ArticleIngestServiceImpl busyService = buildService(command -> {
            throw new IllegalStateException("queue full");
        }, 1024);

        BizException ex = assertThrows(BizException.class, () -> busyService.reindex(7L, 104L));

        assertEquals(ErrorCode.SERVER_BUSY, ex.getErrorCode());
        verify(ingestLockService).release(104L, "reindex-token");
        verify(pageFetcher, never()).fetch(anyString());
        verify(ingestTaskService, never()).begin(anyLong(), anyLong(), anyString(), anyString());
    }
}
