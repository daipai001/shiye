package com.shiye.admin.module.eval.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.admin.module.eval.domain.dto.EvalCaseCreateRequest;
import com.shiye.admin.module.eval.domain.dto.EvalRunCreateRequest;
import com.shiye.admin.module.eval.domain.entity.EvalCaseEntity;
import com.shiye.admin.module.eval.domain.entity.EvalResultEntity;
import com.shiye.admin.module.eval.domain.entity.EvalRunEntity;
import com.shiye.admin.module.eval.domain.vo.EvalCaseVO;
import com.shiye.admin.module.eval.domain.vo.EvalRunVO;
import com.shiye.admin.module.eval.mapper.AdminEvalMapper;
import com.shiye.common.api.ErrorCode;
import com.shiye.common.api.PageResult;
import com.shiye.common.exception.BizException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminEvalServiceImplTest {

    private final AdminEvalMapper mapper = mock(AdminEvalMapper.class);
    private final AdminEvalServiceImpl service = new AdminEvalServiceImpl(mapper, new ObjectMapper());

    @Test
    void casesClampsPagingAndMapsJsonFields() {
        when(mapper.countCases(9L, null)).thenReturn(0L);
        PageResult<EvalCaseVO> empty = service.cases(0, 0, 9L, " ");
        assertEquals(1, empty.page());
        assertEquals(20, empty.pageSize());
        assertTrue(empty.items().isEmpty());

        EvalCaseEntity entity = evalCase(5L);
        when(mapper.countCases(null, "ACTIVE")).thenReturn(1L);
        when(mapper.findCases(null, "ACTIVE", 100, 100)).thenReturn(List.of(entity));

        PageResult<EvalCaseVO> page = service.cases(2, 500, null, " ACTIVE ");

        assertEquals(2, page.page());
        assertEquals(100, page.pageSize());
        assertEquals(1, page.items().size());
        EvalCaseVO vo = page.items().get(0);
        assertEquals("5", vo.id());
        assertEquals("9", vo.userId());
        assertEquals("user@example.com", vo.userEmail());
        assertEquals("问题", vo.question());
        assertEquals(List.of(1L, 2L), vo.expectedArticleIds());
        assertTrue(vo.expectedChunkIds().isEmpty());
        assertEquals(List.of("rag", "java"), vo.tags());
        assertEquals("ACTIVE", vo.status());
        assertFalse(vo.createdAt() == null);
    }

    @Test
    void createCaseTrimsAndSerializesDefaults() {
        doAnswer(invocation -> {
            EvalCaseEntity entity = invocation.getArgument(0);
            entity.setId(5L);
            entity.setCreatedAt(LocalDateTime.of(2026, 12, 17, 10, 0));
            return 1;
        }).when(mapper).insertCase(any(EvalCaseEntity.class));

        EvalCaseVO vo = service.createCase(new EvalCaseCreateRequest(
                9L, "  如何配置？  ", List.of(1L, 2L), null,
                "  ", List.of("rag"), " draft "));

        assertEquals("5", vo.id());
        assertEquals("如何配置？", vo.question());
        assertEquals(List.of(1L, 2L), vo.expectedArticleIds());
        assertTrue(vo.expectedChunkIds().isEmpty());
        assertNull(vo.goldAnswer());
        assertEquals(List.of("rag"), vo.tags());
        assertEquals("DRAFT", vo.status());
        ArgumentCaptor<EvalCaseEntity> saved = ArgumentCaptor.forClass(EvalCaseEntity.class);
        verify(mapper).insertCase(saved.capture());
        assertEquals("DRAFT", saved.getValue().getStatus());
        assertEquals("[1,2]", saved.getValue().getExpectedArticleIds());
        assertNull(saved.getValue().getGoldAnswer());
        assertNull(saved.getValue().getExpectedChunkIds());
    }

    @Test
    void createCaseDefaultsStatusToActive() {
        EvalCaseVO vo = service.createCase(new EvalCaseCreateRequest(
                9L, "问题", null, null, "answer", null, null));
        assertEquals("ACTIVE", vo.status());
        assertEquals("answer", vo.goldAnswer());
    }

    @Test
    void runsMapsStatusesAndHandlesEmptyPage() {
        when(mapper.countRuns(9L)).thenReturn(0L);
        PageResult<EvalRunVO> empty = service.runs(-1, 0, 9L);
        assertEquals(1, empty.page());
        assertEquals(20, empty.pageSize());

        EvalRunEntity pending = run(1L, null, null, null, "bad");
        EvalRunEntity running = run(2L, LocalDateTime.of(2026, 12, 17, 10, 0), null, null, null);
        EvalRunEntity done = run(3L, LocalDateTime.of(2026, 12, 17, 10, 0),
                LocalDateTime.of(2026, 12, 17, 10, 1), "{\"recall_at_5\":0.8}", null);
        EvalRunEntity failed = run(4L, LocalDateTime.of(2026, 12, 17, 10, 0),
                LocalDateTime.of(2026, 12, 17, 10, 1), "{\"error\":\"boom\"}", null);
        when(mapper.countRuns(9L)).thenReturn(4L);
        when(mapper.findRuns(9L, 0, 20)).thenReturn(List.of(pending, running, done, failed));

        PageResult<EvalRunVO> page = service.runs(1, 20, 9L);

        assertEquals(4, page.items().size());
        assertEquals("PENDING", page.items().get(0).status());
        assertNull(page.items().get(0).metrics());
        assertEquals("RUNNING", page.items().get(1).status());
        assertEquals("DONE", page.items().get(2).status());
        assertEquals(0.8, page.items().get(2).metrics().path("recall_at_5").asDouble());
        assertEquals("FAILED", page.items().get(3).status());
        assertTrue(page.items().get(0).results().isEmpty());
    }

    @Test
    void createRunUsesDefaultsAndFallsBackToInsertedEntity() {
        doAnswer(invocation -> {
            EvalRunEntity entity = invocation.getArgument(0);
            entity.setId(7L);
            return 1;
        }).when(mapper).insertRun(any(EvalRunEntity.class));
        when(mapper.findRun(7L)).thenReturn(null);

        EvalRunVO vo = service.createRun(new EvalRunCreateRequest(9L, "  评测  ", null, null, "  "));

        assertEquals("7", vo.id());
        assertEquals("9", vo.userId());
        assertEquals("评测", vo.name());
        assertNull(vo.model());
        assertEquals(5, vo.topK());
        assertFalse(vo.rerank());
        assertEquals("PENDING", vo.status());

        EvalRunEntity saved = run(8L, null, null, null, null);
        saved.setName("已保存");
        saved.setTopK(10);
        saved.setRerank(true);
        doAnswer(invocation -> {
            EvalRunEntity entity = invocation.getArgument(0);
            entity.setId(8L);
            return 1;
        }).when(mapper).insertRun(any(EvalRunEntity.class));
        when(mapper.findRun(8L)).thenReturn(saved);
        EvalRunVO fromSaved = service.createRun(
                new EvalRunCreateRequest(9L, "评测", 10, true, "deepseek"));
        assertEquals("已保存", fromSaved.name());
        assertEquals(10, fromSaved.topK());
        assertTrue(fromSaved.rerank());
    }

    @Test
    void runMapsResultsAndRejectsMissingRun() {
        when(mapper.findRun(99L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class, () -> service.run(99L));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        EvalRunEntity entity = run(7L, LocalDateTime.of(2026, 12, 17, 10, 0),
                LocalDateTime.of(2026, 12, 17, 10, 1), "{\"recall_at_5\":0.9}", null);
        EvalResultEntity result = new EvalResultEntity();
        result.setId(3L);
        result.setCaseId(4L);
        result.setQuestion("问题一");
        result.setRetrievedChunkIds("[11,12]");
        result.setRecallAt5(new BigDecimal("0.8"));
        result.setCitationAccuracy(new BigDecimal("0.9"));
        result.setAnswerCorrectness(new BigDecimal("0.7"));
        result.setAnswerText("回答");
        result.setJudgeReason("理由");
        result.setLatencyMs(1200);
        result.setCost(new BigDecimal("0.01"));
        result.setCreatedAt(LocalDateTime.of(2026, 12, 17, 10, 1));
        when(mapper.findRun(7L)).thenReturn(entity);
        when(mapper.findResults(7L)).thenReturn(List.of(result));

        EvalRunVO vo = service.run(7L);

        assertEquals("DONE", vo.status());
        assertEquals(1, vo.results().size());
        assertEquals("3", vo.results().get(0).id());
        assertEquals(List.of(11L, 12L), vo.results().get(0).retrievedChunkIds());
        assertEquals("回答", vo.results().get(0).answerText());
    }

    @Test
    void mapperRunResultsEmptyAndInvalidJsonFieldsStillMap() {
        EvalRunEntity entity = run(7L, LocalDateTime.of(2026, 12, 17, 10, 0),
                LocalDateTime.of(2026, 12, 17, 10, 1), "bad-json", null);
        when(mapper.findRun(7L)).thenReturn(entity);
        when(mapper.findResults(7L)).thenReturn(List.of());

        EvalRunVO vo = service.run(7L);

        assertEquals("DONE", vo.status());
        assertNull(vo.metrics());
        assertTrue(vo.results().isEmpty());

        EvalCaseEntity malformed = evalCase(6L);
        malformed.setExpectedArticleIds("not-json");
        malformed.setTags("not-json");
        when(mapper.countCases(9L, null)).thenReturn(1L);
        when(mapper.findCases(eq(9L), isNull(), eq(0), eq(20))).thenReturn(List.of(malformed));
        EvalCaseVO caseVO = service.cases(1, 20, 9L, null).items().get(0);
        assertTrue(caseVO.expectedArticleIds().isEmpty());
        assertTrue(caseVO.tags().isEmpty());
    }

    private static EvalCaseEntity evalCase(long id) {
        EvalCaseEntity entity = new EvalCaseEntity();
        entity.setId(id);
        entity.setUserId(9L);
        entity.setUserEmail("user@example.com");
        entity.setQuestion("问题");
        entity.setExpectedArticleIds("[1,2]");
        entity.setExpectedChunkIds("bad");
        entity.setGoldAnswer("参考答案");
        entity.setTags("[\"rag\",\"java\"]");
        entity.setStatus("ACTIVE");
        entity.setCreatedAt(LocalDateTime.of(2026, 12, 17, 10, 0));
        entity.setUpdatedAt(LocalDateTime.of(2026, 12, 17, 10, 1));
        return entity;
    }

    private static EvalRunEntity run(long id, LocalDateTime startedAt, LocalDateTime finishedAt,
            String metrics, String ignored) {
        EvalRunEntity entity = new EvalRunEntity();
        entity.setId(id);
        entity.setUserId(9L);
        entity.setUserName("用户");
        entity.setName("评测" + id);
        entity.setModel("deepseek");
        entity.setEmbeddingModel("bge-m3");
        entity.setTopK(5);
        entity.setRerank(false);
        entity.setMetrics(metrics);
        entity.setStartedAt(startedAt);
        entity.setFinishedAt(finishedAt);
        entity.setCreatedAt(LocalDateTime.of(2026, 12, 17, 9, 0));
        return entity;
    }
}
