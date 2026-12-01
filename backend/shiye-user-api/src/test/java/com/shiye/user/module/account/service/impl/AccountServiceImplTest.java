package com.shiye.user.module.account.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.user.common.ai.vector.ChunkVectorStore;
import com.shiye.user.common.ratelimit.MinuteRateLimiter;
import com.shiye.user.module.account.domain.dto.AccountDeleteRequest;
import com.shiye.user.module.account.domain.entity.AccountExportRows;
import com.shiye.user.module.account.mapper.AccountDataMapper;
import com.shiye.user.module.auth.domain.vo.UserSummary;
import com.shiye.user.module.auth.service.AuthService;
import com.shiye.user.module.file.service.FileAssetService;
import com.shiye.user.module.settings.domain.vo.PluginSettingsVO;
import com.shiye.user.module.settings.service.UserPluginSettingsService;
import com.shiye.user.module.team.service.TeamService;
import com.shiye.user.module.usage.domain.vo.QuotaVO;
import com.shiye.user.module.usage.service.UsageService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountServiceImplTest {

    private final AuthService authService = mock(AuthService.class);
    private final TeamService teamService = mock(TeamService.class);
    private final FileAssetService fileAssetService = mock(FileAssetService.class);
    private final ChunkVectorStore vectorStore = mock(ChunkVectorStore.class);
    private final UsageService usageService = mock(UsageService.class);
    private final UserPluginSettingsService pluginSettingsService = mock(UserPluginSettingsService.class);
    private final AccountDataMapper accountDataMapper = mock(AccountDataMapper.class);
    private final MinuteRateLimiter rateLimiter = mock(MinuteRateLimiter.class);
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final AccountServiceImpl service = new AccountServiceImpl(
            authService, teamService, fileAssetService, vectorStore, usageService,
            pluginSettingsService, accountDataMapper, objectMapper, rateLimiter);

    @Test
    void rejectsDeletionWhenUserOwnsTeam() {
        when(teamService.ownsAnyTeam(1L)).thenReturn(true);

        BizException ex = assertThrows(BizException.class,
                () -> service.delete(1L, new AccountDeleteRequest("Password123")));

        assertEquals(ErrorCode.CONFLICT, ex.getErrorCode());
        verify(authService, never()).deleteUser(1L);
        verify(vectorStore, never()).clearUser(1L);
    }

    @Test
    void deletesPersonalDataAndAccount() {
        when(teamService.ownsAnyTeam(1L)).thenReturn(false);

        service.delete(1L, new AccountDeleteRequest("Password123"));

        verify(authService).verifyPassword(1L, "Password123");
        verify(fileAssetService).deleteAllForUser(1L);
        verify(teamService).removeAllMemberships(1L);
        verify(accountDataMapper).deleteArticles(1L);
        verify(accountDataMapper).deleteRefreshTokens(1L);
        verify(authService).deleteUser(1L);
        verify(vectorStore, times(2)).clearUser(1L);
        verify(vectorStore).persist();
    }

    @Test
    void rejectsTooFrequentExport() {
        when(rateLimiter.hit("account-export", "1", 1))
                .thenReturn(new MinuteRateLimiter.RateLimitResult(1, 0, 0, true));

        BizException ex = assertThrows(BizException.class,
                () -> service.export(1L, new ByteArrayOutputStream()));

        assertEquals(ErrorCode.RATE_LIMITED, ex.getErrorCode());
    }

    @Test
    void rejectsOversizedExport() {
        AccountExportRows.ExportSizeRow size = new AccountExportRows.ExportSizeRow();
        size.setArticleCount(1L);
        size.setContentChars(20_000_001L);
        when(accountDataMapper.findExportSize(1L)).thenReturn(size);

        BizException ex = assertThrows(BizException.class,
                () -> service.export(1L, new ByteArrayOutputStream()));

        assertEquals(ErrorCode.CONFLICT, ex.getErrorCode());
    }

    @Test
    void exportsZipWithJsonAndUsageCsv() throws Exception {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 10, 0);
        when(authService.me(1L)).thenReturn(new UserSummary(
                "1", "user@example.com", "拾页用户", null, "ACTIVE", true, now));
        when(usageService.quota(1L)).thenReturn(new QuotaVO(
                "2026-11", 200000, 1200, 198800,
                new BigDecimal("5.000000"), new BigDecimal("0.010000"),
                new BigDecimal("4.990000"), now.plusMonths(1)));
        when(pluginSettingsService.get(1L)).thenReturn(new PluginSettingsVO(
                true, "LIBRARY", "ALL", null, null, List.of()));
        when(accountDataMapper.findArticles(1L)).thenReturn(List.of());
        when(accountDataMapper.findArticleTags(1L)).thenReturn(List.of());
        when(accountDataMapper.findArticleFolders(1L)).thenReturn(List.of());
        when(accountDataMapper.findConversations(1L)).thenReturn(List.of());
        when(accountDataMapper.findMessages(1L)).thenReturn(List.of());
        when(accountDataMapper.findCitations(1L)).thenReturn(List.of());
        when(accountDataMapper.findTeams(1L)).thenReturn(List.of());
        when(accountDataMapper.findFiles(1L)).thenReturn(List.of());
        when(usageService.exportCsv(1L, null, null, null, null))
                .thenReturn("id,tokens\n1,10\n");

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        service.export(1L, output);

        boolean jsonFound = false;
        boolean csvFound = false;
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(output.toByteArray()), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if ("export.json".equals(entry.getName())) {
                    jsonFound = true;
                    String json = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                    assertTrue(json.contains("user@example.com"));
                    assertTrue(json.contains("\"pluginSettings\""));
                }
                if ("usage.csv".equals(entry.getName())) {
                    csvFound = true;
                    assertEquals("id,tokens\n1,10\n",
                            new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        assertTrue(jsonFound);
        assertTrue(csvFound);
    }
}
