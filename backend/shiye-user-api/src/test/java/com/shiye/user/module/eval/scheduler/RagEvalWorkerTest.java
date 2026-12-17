package com.shiye.user.module.eval.scheduler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.user.common.ai.chat.ChatCompletion;
import com.shiye.user.common.ai.chat.DeepSeekChatClient;
import com.shiye.user.common.ai.embedding.EmbeddingService;
import com.shiye.user.module.chat.service.ChunkRetrievalService;
import com.shiye.user.module.chat.support.RetrievalResult;
import com.shiye.user.module.chat.support.RetrievedChunk;
import com.shiye.user.module.eval.domain.entity.EvalCaseRow;
import com.shiye.user.module.eval.domain.entity.EvalRunRow;
import com.shiye.user.module.eval.mapper.UserEvalMapper;
import com.shiye.user.module.usage.domain.vo.RecordedUsage;
import com.shiye.user.module.usage.service.UsageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RagEvalWorkerTest {

    private final UserEvalMapper mapper = mock(UserEvalMapper.class);
    private final ChunkRetrievalService retrievalService = mock(ChunkRetrievalService.class);
    private final EmbeddingService embeddingService = mock(EmbeddingService.class);
    private final DeepSeekChatClient chatClient = mock(DeepSeekChatClient.class);
    private final UsageService usageService = mock(UsageService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RagEvalWorker worker = new RagEvalWorker(
            mapper,
            retrievalService,
            embeddingService,
            chatClient,
            usageService,
            objectMapper,
            30
    );

    @BeforeEach
    void setUp() {
        when(embeddingService.model()).thenReturn("embed-model");
    }

    private EvalRunRow run(long id) {
        EvalRunRow run = new EvalRunRow();
        run.setId(id);
        run.setUserId(7L);
        run.setName("run-" + id);
        run.setModel("eval-model-override");
        run.setTopK(8);
        run.setRerank(true);
        return run;
    }

    private EvalCaseRow evalCase(long id, String question, String expectedArticleIds,
                                 String expectedChunkIds, String goldAnswer) {
        EvalCaseRow evalCase = new EvalCaseRow();
        evalCase.setId(id);
        evalCase.setUserId(7L);
        evalCase.setQuestion(question);
        evalCase.setExpectedArticleIds(expectedArticleIds);
        evalCase.setExpectedChunkIds(expectedChunkIds);
        evalCase.setGoldAnswer(goldAnswer);
        return evalCase;
    }

    private RetrievedChunk chunk(long chunkId, long articleId, String title, String content) {
        return new RetrievedChunk(chunkId, articleId, title,
                "https://example.com/" + articleId, content, 0.9, 0, content.length());
    }

    private RecordedUsage usage(String cost) {
        return new RecordedUsage(10, 5, 15, new BigDecimal(cost), "CNY", false);
    }

    private void assertDecimal(JsonNode node, String expected) {
        assertTrue(node.isNumber(), "expected numeric node but was " + node);
        assertEquals(0, node.decimalValue().compareTo(new BigDecimal(expected)),
                () -> "expected " + expected + " but was " + node.decimalValue());
    }

    @Test
    void tickRecoversStaleRunsAndReturnsWhenNoPending() {
        when(mapper.recoverStaleRuns(any(LocalDateTime.class))).thenReturn(2);
        when(mapper.findPendingRun()).thenReturn(null);

        worker.tick();

        verify(mapper).recoverStaleRuns(any(LocalDateTime.class));
        verify(mapper).findPendingRun();
        verify(mapper, never()).markStarted(anyLong());
        verify(mapper, never()).finishRun(
                anyLong(), anyString(), anyString(), anyString(), anyInt());
    }

    @Test
    void tickSkipsAlreadyStartedRunsUpToLimit() {
        when(mapper.findPendingRun()).thenReturn(run(1L), run(2L), run(3L));
        when(mapper.markStarted(anyLong())).thenReturn(0);

        worker.tick();

        verify(mapper, times(3)).findPendingRun();
        verify(mapper, times(3)).markStarted(anyLong());
        verify(mapper, never()).findActiveCases(anyLong());
        verify(mapper, never()).insertResult(
                anyLong(), anyLong(), anyString(), any(), any(), any(), any(), any(),
                anyInt(), any());
    }

    @Test
    void tickEvaluatesCasesWritesResultsAndMetrics() throws Exception {
        EvalRunRow run = run(30L);
        EvalCaseRow first = evalCase(1L, "q1", null, "[11,12]", "gold answer");
        EvalCaseRow second = evalCase(2L, "q2", "[101]", null, null);
        when(mapper.findPendingRun()).thenReturn(run).thenReturn(null);
        when(mapper.markStarted(30L)).thenReturn(1);
        when(mapper.findActiveCases(7L)).thenReturn(List.of(first, second));
        when(chatClient.resolveModel("eval-model-override")).thenReturn("eval-model");
        when(chatClient.isConfigured()).thenReturn(true);
        when(chatClient.inputPrice()).thenReturn(new BigDecimal("2"));
        when(chatClient.outputPrice()).thenReturn(new BigDecimal("8"));

        String longContent = "x".repeat(1300);
        when(retrievalService.retrieve(7L, "q1", "ALL", null, 8, true))
                .thenReturn(RetrievalResult.withoutRerank(List.of(
                        chunk(11L, 100L, "Title 1", longContent),
                        chunk(12L, 101L, null, "short content"))));
        when(retrievalService.retrieve(7L, "q2", "ALL", null, 8, true))
                .thenReturn(RetrievalResult.withoutRerank(List.of(
                        chunk(21L, 101L, "Article 101", "content"))));
        when(chatClient.complete(anyList(), eq(800), eq(false), eq("eval-model")))
                .thenReturn(
                        new ChatCompletion("answer [1]", 100, 20, 120, false, "stop"),
                        new ChatCompletion("second answer", 80, 10, 90, false, "stop"));
        when(chatClient.complete(anyList(), eq(300), eq(true), eq("eval-model")))
                .thenReturn(new ChatCompletion(
                        "{\"score\":0.8,\"reason\":\"ok\"}", 50, 10, 60, false, "stop"));
        when(usageService.recordEval(eq(7L), anyString(), eq("eval-model"),
                anyInt(), anyInt(), eq(new BigDecimal("2")), eq(new BigDecimal("8")),
                anyInt(), anyBoolean()))
                .thenReturn(usage("0.0100"), usage("0.0200"), usage("0.0300"));

        worker.tick();

        verify(mapper).insertResult(
                eq(30L), eq(1L), eq("[11,12]"), eq(new BigDecimal("1.0000")),
                eq(new BigDecimal("1.0000")), eq(new BigDecimal("0.8000")),
                eq("answer [1]"), eq("ok"), anyInt(), eq(new BigDecimal("0.0300")));
        verify(mapper).insertResult(
                eq(30L), eq(2L), eq("[21]"), eq(new BigDecimal("1.0000")),
                eq(new BigDecimal("0.0000")), isNull(), eq("second answer"),
                eq("未提供标准答案，跳过答案正确率"), anyInt(), eq(new BigDecimal("0.0300")));
        verify(mapper, times(2)).touchRun(30L);
        verify(usageService, times(3)).recordEval(
                eq(7L), anyString(), eq("eval-model"), anyInt(), anyInt(),
                eq(new BigDecimal("2")), eq(new BigDecimal("8")), anyInt(), anyBoolean());

        ArgumentCaptor<String> metricsCaptor = ArgumentCaptor.forClass(String.class);
        verify(mapper).finishRun(eq(30L), metricsCaptor.capture(),
                eq("embed-model"), eq("eval-model"), eq(8));
        JsonNode metrics = objectMapper.readTree(metricsCaptor.getValue());
        assertEquals(2, metrics.path("cases").asInt());
        assertEquals(2, metrics.path("scoredCases").asInt());
        assertDecimal(metrics.path("avgRecallAt5"), "1.0000");
        assertEquals(2, metrics.path("citationScoredCases").asInt());
        assertDecimal(metrics.path("avgCitationAccuracy"), "0.5000");
        assertEquals(1, metrics.path("correctnessScoredCases").asInt());
        assertDecimal(metrics.path("avgAnswerCorrectness"), "0.8000");
        assertTrue(metrics.path("avgLatencyMs").isNumber());
        assertDecimal(metrics.path("totalCost"), "0.06000000");
        assertEquals("eval-model", metrics.path("model").asText());
        assertEquals(8, metrics.path("topK").asInt());
    }

    @Test
    void tickClampsTopKAndRecordsAnswerFailure() throws Exception {
        EvalRunRow run = run(31L);
        run.setTopK(50);
        run.setRerank(false);
        run.setModel(null);
        when(mapper.findPendingRun()).thenReturn(run).thenReturn(null);
        when(mapper.markStarted(31L)).thenReturn(1);
        when(mapper.findActiveCases(7L))
                .thenReturn(List.of(evalCase(3L, "q3", "[99]", null, "gold")));
        when(chatClient.resolveModel(isNull())).thenReturn("default-model");
        when(chatClient.isConfigured()).thenReturn(true);
        when(retrievalService.retrieve(7L, "q3", "ALL", null, 20, false))
                .thenReturn(RetrievalResult.withoutRerank(List.of(
                        chunk(31L, 99L, "Title", "content"))));
        when(chatClient.complete(anyList(), eq(800), eq(false), eq("default-model")))
                .thenThrow(new RuntimeException("boom"));

        worker.tick();

        verify(mapper).insertResult(
                eq(31L), eq(3L), eq("[31]"), eq(new BigDecimal("1.0000")),
                isNull(), isNull(), isNull(), eq("回答生成失败：boom"),
                anyInt(), eq(BigDecimal.ZERO));
        verify(chatClient, never()).complete(anyList(), eq(300), anyBoolean(), anyString());
        ArgumentCaptor<String> metricsCaptor = ArgumentCaptor.forClass(String.class);
        verify(mapper).finishRun(eq(31L), metricsCaptor.capture(),
                eq("embed-model"), eq("default-model"), eq(20));
        JsonNode metrics = objectMapper.readTree(metricsCaptor.getValue());
        assertDecimal(metrics.path("avgRecallAt5"), "1.0000");
        assertEquals(0, metrics.path("correctnessScoredCases").asInt());
        assertDecimal(metrics.path("avgAnswerCorrectness"), "0.0000");
        assertDecimal(metrics.path("totalCost"), "0.00000000");
    }

    @Test
    void tickToleratesUsageFailureInvalidIdsAndInvalidJudge() {
        EvalRunRow run = run(32L);
        run.setTopK(0);
        when(mapper.findPendingRun()).thenReturn(run).thenReturn(null);
        when(mapper.markStarted(32L)).thenReturn(1);
        when(mapper.findActiveCases(7L))
                .thenReturn(List.of(evalCase(4L, "q4", "[bad", "  ", "gold")));
        when(chatClient.resolveModel("eval-model-override")).thenReturn("eval-model");
        when(chatClient.isConfigured()).thenReturn(true);
        when(chatClient.inputPrice()).thenReturn(BigDecimal.ZERO);
        when(chatClient.outputPrice()).thenReturn(BigDecimal.ZERO);
        when(retrievalService.retrieve(7L, "q4", "ALL", null, 1, true))
                .thenReturn(RetrievalResult.withoutRerank(List.of()));
        when(chatClient.complete(anyList(), eq(800), eq(false), eq("eval-model")))
                .thenReturn(new ChatCompletion("answer", 10, 5, 15, false, "stop"));
        when(chatClient.complete(anyList(), eq(300), eq(true), eq("eval-model")))
                .thenReturn(new ChatCompletion("not json", 5, 5, 10, false, "stop"));
        when(usageService.recordEval(anyLong(), anyString(), anyString(),
                anyInt(), anyInt(), any(), any(), anyInt(), anyBoolean()))
                .thenThrow(new RuntimeException("usage down"));

        worker.tick();

        verify(mapper).insertResult(
                eq(32L), eq(4L), eq("[]"), isNull(), isNull(), isNull(),
                eq("answer"), eq("judge 返回无法解析"), anyInt(), eq(BigDecimal.ZERO));
        verify(mapper).finishRun(eq(32L), anyString(), eq("embed-model"), eq("eval-model"), eq(1));
    }

    @Test
    void tickWithoutConfiguredAiComputesRetrievalOnly() throws Exception {
        EvalRunRow run = run(33L);
        run.setTopK(null);
        run.setRerank(null);
        when(mapper.findPendingRun()).thenReturn(run).thenReturn(null);
        when(mapper.markStarted(33L)).thenReturn(1);
        when(mapper.findActiveCases(7L))
                .thenReturn(List.of(evalCase(5L, "q5", null, null, null)));
        when(chatClient.resolveModel("eval-model-override")).thenReturn("eval-model");
        when(chatClient.isConfigured()).thenReturn(false);
        when(retrievalService.retrieve(7L, "q5", "ALL", null, 5, false))
                .thenReturn(RetrievalResult.withoutRerank(List.of(
                        chunk(1L, 1L, "Title", "content"))));

        worker.tick();

        verify(chatClient, never()).complete(anyList(), anyInt(), anyBoolean(), anyString());
        verify(mapper).insertResult(
                eq(33L), eq(5L), eq("[1]"), isNull(), isNull(), isNull(), isNull(),
                eq("AI 未配置，仅计算检索指标"), anyInt(), eq(BigDecimal.ZERO));
        ArgumentCaptor<String> metricsCaptor = ArgumentCaptor.forClass(String.class);
        verify(mapper).finishRun(eq(33L), metricsCaptor.capture(),
                eq("embed-model"), eq("eval-model"), eq(5));
        JsonNode metrics = objectMapper.readTree(metricsCaptor.getValue());
        assertEquals(1, metrics.path("cases").asInt());
        assertEquals(0, metrics.path("scoredCases").asInt());
        assertDecimal(metrics.path("avgRecallAt5"), "0.0000");
        assertEquals(0, metrics.path("citationScoredCases").asInt());
        assertDecimal(metrics.path("avgCitationAccuracy"), "0.0000");
        assertEquals(0, metrics.path("correctnessScoredCases").asInt());
        assertDecimal(metrics.path("avgAnswerCorrectness"), "0.0000");
        assertDecimal(metrics.path("totalCost"), "0.00000000");
    }

    @Test
    void tickMarksRunFailedAndSwallowsFinishFailure() throws Exception {
        EvalRunRow firstRun = run(41L);
        EvalRunRow secondRun = run(42L);
        when(mapper.findPendingRun()).thenReturn(firstRun, secondRun, null);
        when(mapper.markStarted(41L)).thenReturn(1);
        when(mapper.markStarted(42L)).thenReturn(1);
        when(mapper.findActiveCases(7L))
                .thenReturn(List.of(evalCase(6L, "q6", null, null, null)));
        when(chatClient.resolveModel(any())).thenReturn("eval-model");
        when(retrievalService.retrieve(eq(7L), eq("q6"), eq("ALL"), isNull(), eq(8), eq(true)))
                .thenThrow(new RuntimeException("boom"), new IllegalStateException());
        when(mapper.finishRun(eq(41L), anyString(), eq("embed-model"), eq("eval-model"), eq(8)))
                .thenReturn(1);
        when(mapper.finishRun(eq(42L), anyString(), eq("embed-model"), eq("eval-model"), eq(8)))
                .thenThrow(new RuntimeException("db down"));

        worker.tick();

        ArgumentCaptor<String> firstMetrics = ArgumentCaptor.forClass(String.class);
        verify(mapper).finishRun(eq(41L), firstMetrics.capture(),
                eq("embed-model"), eq("eval-model"), eq(8));
        JsonNode first = objectMapper.readTree(firstMetrics.getValue());
        assertEquals("boom", first.path("error").asText());
        assertEquals(0, first.path("cases").asInt());
        assertDecimal(first.path("totalCost"), "0");

        ArgumentCaptor<String> secondMetrics = ArgumentCaptor.forClass(String.class);
        verify(mapper).finishRun(eq(42L), secondMetrics.capture(),
                eq("embed-model"), eq("eval-model"), eq(8));
        JsonNode second = objectMapper.readTree(secondMetrics.getValue());
        assertEquals("EVAL_FAILED", second.path("error").asText());
        verify(mapper, times(3)).findPendingRun();
        verify(mapper, never()).insertResult(
                anyLong(), anyLong(), anyString(), any(), any(), any(), any(), any(),
                anyInt(), any());
    }

    @Test
    void tickFinishesRunWithNoCases() throws Exception {
        EvalRunRow run = run(34L);
        when(mapper.findPendingRun()).thenReturn(run).thenReturn(null);
        when(mapper.markStarted(34L)).thenReturn(1);
        when(mapper.findActiveCases(7L)).thenReturn(List.of());
        when(chatClient.resolveModel("eval-model-override")).thenReturn("eval-model");

        worker.tick();

        ArgumentCaptor<String> metricsCaptor = ArgumentCaptor.forClass(String.class);
        verify(mapper).finishRun(eq(34L), metricsCaptor.capture(),
                eq("embed-model"), eq("eval-model"), eq(8));
        JsonNode metrics = objectMapper.readTree(metricsCaptor.getValue());
        assertEquals(0, metrics.path("cases").asInt());
        assertEquals(0, metrics.path("scoredCases").asInt());
        assertDecimal(metrics.path("avgRecallAt5"), "0.0000");
        assertDecimal(metrics.path("avgLatencyMs"), "0.00");
        assertDecimal(metrics.path("totalCost"), "0.00000000");
        verify(chatClient, never()).isConfigured();
        verify(mapper, never()).insertResult(
                anyLong(), anyLong(), anyString(), any(), any(), any(), any(), any(),
                anyInt(), any());
    }
}
