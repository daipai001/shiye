package com.shiye.admin.module.tasks.service.impl;

import com.shiye.admin.module.tasks.domain.entity.AdminTaskRowEntity;
import com.shiye.admin.module.tasks.domain.vo.AdminTaskVO;
import com.shiye.admin.module.tasks.mapper.AdminTaskMapper;
import com.shiye.common.api.ErrorCode;
import com.shiye.common.api.PageResult;
import com.shiye.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminTaskServiceImplTest {

    private final AdminTaskMapper taskMapper = mock(AdminTaskMapper.class);
    private final AdminTaskServiceImpl service = new AdminTaskServiceImpl(taskMapper);

    @Test
    void listNormalizesFiltersAndMapsRows() {
        AdminTaskRowEntity row = row(10L, "FAILED", null);
        when(taskMapper.count(55L, "FAILED")).thenReturn(1L);
        when(taskMapper.findPage(55L, "FAILED", 10, 10)).thenReturn(List.of(row));

        PageResult<AdminTaskVO> result = service.list(2, 10, 55L, " failed ");

        assertEquals(1, result.total());
        assertEquals(2, result.page());
        assertEquals(10, result.pageSize());
        assertEquals(1, result.items().size());
        AdminTaskVO item = result.items().get(0);
        assertEquals("10", item.id());
        assertEquals("7", item.articleId());
        assertEquals("55", item.userId());
        assertEquals("u@example.com", item.userEmail());
        assertEquals("标题", item.title());
        assertEquals("https://example.com/job", item.url());
        assertEquals("FAILED", item.stage());
        assertEquals("BOOKMARK", item.sourceType());
        assertEquals("FAILED", item.status());
        assertEquals(2, item.retryCount());
        assertEquals("E1", item.errorCode());
        assertEquals("失败原因", item.errorMessage());
        assertEquals(LocalDateTime.of(2026, 12, 1, 1, 0), item.createdAt());
        assertEquals(LocalDateTime.of(2026, 12, 1, 2, 0), item.finishedAt());
    }

    @Test
    void listClampsPaginationAndReturnsEmptyWhenNoRows() {
        when(taskMapper.count(null, null)).thenReturn(0L);

        PageResult<AdminTaskVO> empty = service.list(-3, 0, null, "  ");

        assertEquals(0, empty.total());
        assertEquals(1, empty.page());
        assertEquals(20, empty.pageSize());
        assertEquals(0, empty.items().size());
        verify(taskMapper, never()).findPage(any(), any(), anyInt(), anyInt());

        when(taskMapper.count(7L, "DONE")).thenReturn(1L);
        when(taskMapper.findPage(7L, "DONE", 0, 100))
                .thenReturn(List.of(row(11L, "DONE", "ARCHIVED")));
        PageResult<AdminTaskVO> capped = service.list(0, 500, 7L, "done");

        assertEquals(1, capped.page());
        assertEquals(100, capped.pageSize());
        assertEquals("ARCHIVED", capped.items().get(0).stage());
    }

    @Test
    void listIngestNormalizesFiltersAndHandlesEmptyPage() {
        AdminTaskRowEntity row = row(30L, "PENDING", "STAGE_X");
        row.setArticleId(null);
        row.setRetryCount(null);
        when(taskMapper.countIngest(88L, "PENDING")).thenReturn(2L);
        when(taskMapper.findIngestPage(88L, "PENDING", 5, 5)).thenReturn(List.of(row));

        PageResult<AdminTaskVO> result = service.listIngest(2, 5, 88L, " pending ");

        assertEquals(2, result.total());
        assertEquals(2, result.page());
        assertEquals(5, result.pageSize());
        AdminTaskVO item = result.items().get(0);
        assertEquals("30", item.id());
        assertNull(item.articleId());
        assertNull(item.retryCount());
        assertEquals("STAGE_X", item.stage());

        when(taskMapper.countIngest(null, null)).thenReturn(0L);
        PageResult<AdminTaskVO> empty = service.listIngest(-1, -5, null, null);
        assertEquals(0, empty.total());
        assertEquals(1, empty.page());
        assertEquals(20, empty.pageSize());
        verify(taskMapper, times(1)).findIngestPage(any(), any(), anyInt(), anyInt());
    }

    @Test
    void detailReturnsMappedTaskAndRejectsMissing() {
        when(taskMapper.findById(1L)).thenReturn(row(1L, "DONE", "STAGE"));
        AdminTaskVO result = service.detail(1L);
        assertEquals("1", result.id());
        assertEquals("STAGE", result.stage());

        when(taskMapper.findById(2L)).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> service.detail(2L));
        assertEquals(ErrorCode.TASK_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    void retryFailedTaskReopensImportAndReloadsTask() {
        AdminTaskRowEntity failed = row(10L, "FAILED", null);
        AdminTaskRowEntity retried = row(10L, "PENDING", "STAGE");
        when(taskMapper.findById(10L)).thenReturn(failed, retried);

        AdminTaskVO result = service.retry(10L);

        assertEquals("10", result.id());
        assertEquals("PENDING", result.status());
        assertEquals("STAGE", result.stage());
        verify(taskMapper).retryFailed(10L);
        verify(taskMapper).reopenImport(20L);
    }

    @Test
    void retryRejectsMissingAndNonFailedTasks() {
        when(taskMapper.findById(11L)).thenReturn(row(11L, "PENDING", null));
        BizException status = assertThrows(BizException.class, () -> service.retry(11L));
        assertEquals(ErrorCode.INVALID_STATUS_TRANSITION, status.getErrorCode());

        when(taskMapper.findById(12L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class, () -> service.retry(12L));
        assertEquals(ErrorCode.TASK_NOT_FOUND, missing.getErrorCode());

        verify(taskMapper, never()).retryFailed(anyLong());
        verify(taskMapper, never()).reopenImport(anyLong());
    }

    private static AdminTaskRowEntity row(long id, String status, String stage) {
        AdminTaskRowEntity row = new AdminTaskRowEntity();
        row.setId(id);
        row.setImportId(20L);
        row.setUserId(55L);
        row.setUserEmail("u@example.com");
        row.setTitle("标题");
        row.setUrl("https://example.com/job");
        row.setStage(stage);
        row.setSourceType("BOOKMARK");
        row.setStatus(status);
        row.setRetryCount(2);
        row.setArticleId(7L);
        row.setErrorCode("E1");
        row.setErrorMessage("失败原因");
        row.setCreatedAt(LocalDateTime.of(2026, 12, 1, 1, 0));
        row.setUpdatedAt(LocalDateTime.of(2026, 12, 1, 2, 0));
        return row;
    }
}
