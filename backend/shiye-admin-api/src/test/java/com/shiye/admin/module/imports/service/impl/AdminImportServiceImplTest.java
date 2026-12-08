package com.shiye.admin.module.imports.service.impl;

import com.shiye.admin.module.imports.domain.entity.AdminImportRowEntity;
import com.shiye.admin.module.imports.mapper.AdminImportMapper;
import com.shiye.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminImportServiceImplTest {

    private final AdminImportMapper mapper = mock(AdminImportMapper.class);
    private final AdminImportServiceImpl service = new AdminImportServiceImpl(mapper);

    private AdminImportRowEntity task(String status) {
        AdminImportRowEntity entity = new AdminImportRowEntity();
        entity.setId(1L);
        entity.setStatus(status);
        return entity;
    }

    @Test
    void retryRejectsActiveTask() {
        when(mapper.findById(1L)).thenReturn(task("RUNNING"));

        assertThrows(BizException.class, () -> service.retry(1L, List.of(2L)));

        verify(mapper, never()).retryFailed(anyLong(), any());
    }

    @Test
    void pauseIsIdempotentForPausedTask() {
        when(mapper.findById(1L)).thenReturn(task("PAUSED"));

        var result = service.pause(1L);

        assertEquals("PAUSED", result.status());
        verify(mapper, never()).updateStatus(anyLong(), any());
    }

    @Test
    void resumeRejectsFinishedTask() {
        when(mapper.findById(1L)).thenReturn(task("DONE"));

        assertThrows(BizException.class, () -> service.resume(1L));

        verify(mapper, never()).markRunning(anyLong());
    }

    @Test
    void cancelRejectsFinishedTask() {
        when(mapper.findById(1L)).thenReturn(task("DONE"));

        assertThrows(BizException.class, () -> service.cancel(1L));

        verify(mapper, never()).cancelPending(anyLong());
    }
}
