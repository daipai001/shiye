package com.shiye.user.module.usage.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.api.PageResult;
import com.shiye.common.exception.BizException;
import com.shiye.common.settings.SystemSettings;
import com.shiye.user.common.settings.RuntimeSystemSettingsService;
import com.shiye.user.module.auth.domain.vo.UserQuotaVO;
import com.shiye.user.module.auth.service.AuthService;
import com.shiye.user.module.team.domain.vo.TeamQuota;
import com.shiye.user.module.team.service.TeamService;
import com.shiye.user.module.usage.domain.entity.AiUsageEntity;
import com.shiye.user.module.usage.domain.entity.TeamUsageMonthlyEntity;
import com.shiye.user.module.usage.domain.entity.UsageBreakdownRow;
import com.shiye.user.module.usage.domain.entity.UsageDailyRow;
import com.shiye.user.module.usage.domain.entity.UsageRangeTotalsRow;
import com.shiye.user.module.usage.domain.entity.UsageReservationEntity;
import com.shiye.user.module.usage.domain.entity.UserUsageMonthlyEntity;
import com.shiye.user.module.usage.domain.vo.ChatReservation;
import com.shiye.user.module.usage.domain.vo.GlobalReservation;
import com.shiye.user.module.usage.domain.vo.QuotaVO;
import com.shiye.user.module.usage.domain.vo.RecordedUsage;
import com.shiye.user.module.usage.domain.vo.TeamReservation;
import com.shiye.user.module.usage.domain.vo.UsageBreakdownVO;
import com.shiye.user.module.usage.domain.vo.UsageDailyVO;
import com.shiye.user.module.usage.domain.vo.UsageRecordVO;
import com.shiye.user.module.usage.domain.vo.UsageSummaryVO;
import com.shiye.user.module.usage.domain.vo.UsageTotals;
import com.shiye.user.module.usage.domain.vo.UserReservation;
import com.shiye.user.module.usage.mapper.AiUsageMapper;
import com.shiye.user.module.usage.mapper.GlobalUsageMonthlyMapper;
import com.shiye.user.module.usage.mapper.TeamUsageMonthlyMapper;
import com.shiye.user.module.usage.mapper.UsageReservationMapper;
import com.shiye.user.module.usage.mapper.UserUsageMonthlyMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UsageServiceImplBillingTest {

    private final AuthService authService = mock(AuthService.class);
    private final AiUsageMapper aiUsageMapper = mock(AiUsageMapper.class);
    private final UserUsageMonthlyMapper monthlyMapper = mock(UserUsageMonthlyMapper.class);
    private final TeamUsageMonthlyMapper teamUsageMapper = mock(TeamUsageMonthlyMapper.class);
    private final GlobalUsageMonthlyMapper globalUsageMapper = mock(GlobalUsageMonthlyMapper.class);
    private final UsageReservationMapper reservationMapper = mock(UsageReservationMapper.class);
    private final TransactionTemplate transactionTemplate = new TransactionTemplate(
            mock(PlatformTransactionManager.class));
    private final TeamService teamService = mock(TeamService.class);
    private final RuntimeSystemSettingsService settingsService =
            mock(RuntimeSystemSettingsService.class);
    private final UsageServiceImpl service = new UsageServiceImpl(
            authService, aiUsageMapper, monthlyMapper, teamUsageMapper, globalUsageMapper,
            reservationMapper, transactionTemplate, teamService, settingsService,
            new SimpleMeterRegistry(), 8000, new BigDecimal("0.06"),
            12000, new BigDecimal("0.12"), 15);

    private String month() {
        return YearMonth.now(ZoneOffset.UTC).toString();
    }

    private SystemSettings settings(int dailyTokenLimit, long globalTokens, BigDecimal globalCost) {
        return new SystemSettings(
                true, 200000, new BigDecimal("5"), globalTokens, globalCost,
                0.8, 10, dailyTokenLimit, 700, 100, 8, true, true, true,
                false, null, false, null);
    }

    private SystemSettings settings() {
        return settings(0, 1_000_000, new BigDecimal("20"));
    }

    private UserQuotaVO quota(long tokens, String cost) {
        return new UserQuotaVO(tokens, new BigDecimal(cost));
    }

    private UserUsageMonthlyEntity usage(Long tokens, BigDecimal cost) {
        UserUsageMonthlyEntity entity = new UserUsageMonthlyEntity();
        entity.setUserId(1L);
        entity.setMonth(month());
        entity.setTokens(tokens);
        entity.setCost(cost);
        return entity;
    }

    private TeamUsageMonthlyEntity teamUsage(Long tokens, BigDecimal cost) {
        TeamUsageMonthlyEntity entity = new TeamUsageMonthlyEntity();
        entity.setTeamId(2L);
        entity.setMonth(month());
        entity.setTokens(tokens);
        entity.setCost(cost);
        return entity;
    }

    private UsageBreakdownRow breakdown(String label, Long calls, Long tokens, BigDecimal cost) {
        UsageBreakdownRow row = new UsageBreakdownRow();
        row.setLabel(label);
        row.setCalls(calls);
        row.setTokens(tokens);
        row.setCost(cost);
        return row;
    }

    private AiUsageEntity usageRow(long id) {
        AiUsageEntity row = new AiUsageEntity();
        row.setId(id);
        row.setRequestId("req-" + id);
        row.setSource("WEB");
        row.setScene("CHAT");
        row.setModel("model");
        row.setPromptTokens(10);
        row.setCompletionTokens(5);
        row.setTotalTokens(15);
        row.setCost(new BigDecimal("0.01"));
        row.setCurrency("CNY");
        row.setLatencyMs(100);
        row.setFirstTokenMs(20);
        row.setStatus("SUCCESS");
        row.setCreatedAt(LocalDateTime.of(2026, 12, 17, 10, 0));
        return row;
    }

    private void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, actual.compareTo(new BigDecimal(expected)),
                () -> "expected " + expected + " but was " + actual);
    }

    private void stubUserReserveSuccess() {
        when(authService.quota(1L)).thenReturn(quota(100000, "5"));
        when(monthlyMapper.lockUserRow(1L)).thenReturn(1L);
        when(monthlyMapper.findForUpdate(1L, month()))
                .thenReturn(usage(1000L, new BigDecimal("0.10")));
        when(monthlyMapper.add(1L, month(), 8000L, new BigDecimal("0.06"))).thenReturn(1);
        when(settingsService.current()).thenReturn(settings());
    }

    @Test
    void quotaCalculatesRemainingAndClampsNegativeCost() {
        when(authService.quota(1L)).thenReturn(quota(10000, "5"));
        when(monthlyMapper.find(1L, month()))
                .thenReturn(usage(2500L, new BigDecimal("1.25")));

        QuotaVO quota = service.quota(1L);

        assertEquals(month(), quota.month());
        assertEquals(10000L, quota.tokenQuota());
        assertEquals(2500L, quota.tokensUsed());
        assertEquals(7500L, quota.tokenRemaining());
        assertMoney("5", quota.costQuota());
        assertMoney("1.25", quota.costUsed());
        assertMoney("3.75", quota.costRemaining());
        assertNotNull(quota.resetAt());
        assertEquals(1, quota.resetAt().getDayOfMonth());

        when(monthlyMapper.find(1L, month())).thenReturn(null);
        QuotaVO empty = service.quota(1L);
        assertEquals(0L, empty.tokensUsed());
        assertMoney("0", empty.costUsed());
        assertEquals(10000L, empty.tokenRemaining());
        assertMoney("5", empty.costRemaining());

        when(monthlyMapper.find(1L, month()))
                .thenReturn(usage(12000L, new BigDecimal("6")));
        QuotaVO over = service.quota(1L);
        assertEquals(0L, over.tokenRemaining());
        assertMoney("0", over.costRemaining());
    }

    @Test
    void monthTotalsFallsBackToZero() {
        when(monthlyMapper.sumByMonth(month()))
                .thenReturn(null)
                .thenReturn(new UsageTotals(100L, BigDecimal.ONE, 2L));

        assertEquals(new UsageTotals(0L, BigDecimal.ZERO, 0L), service.monthTotals());
        assertEquals(new UsageTotals(100L, BigDecimal.ONE, 2L), service.monthTotals());
    }

    @Test
    void assertCanChatChecksPersonalDailyAndGlobalLimits() {
        when(authService.quota(1L)).thenReturn(quota(10000, "5"));
        when(globalUsageMapper.find(month())).thenReturn(new UsageTotals(0L, BigDecimal.ZERO, 0L));

        when(monthlyMapper.find(1L, month()))
                .thenReturn(usage(10000L, BigDecimal.ZERO));
        when(settingsService.current()).thenReturn(settings());
        BizException tokens = assertThrows(BizException.class, () -> service.assertCanChat(1L));
        assertEquals(ErrorCode.USER_QUOTA_EXCEEDED, tokens.getErrorCode());

        when(monthlyMapper.find(1L, month()))
                .thenReturn(usage(1000L, new BigDecimal("5.5")));
        BizException cost = assertThrows(BizException.class, () -> service.assertCanChat(1L));
        assertEquals(ErrorCode.USER_QUOTA_EXCEEDED, cost.getErrorCode());

        when(monthlyMapper.find(1L, month()))
                .thenReturn(usage(1000L, BigDecimal.ONE));
        when(settingsService.current()).thenReturn(settings(100, 1_000_000, new BigDecimal("20")));
        when(aiUsageMapper.sumTokensSince(eq(1L), any(LocalDateTime.class))).thenReturn(100L);
        BizException daily = assertThrows(BizException.class, () -> service.assertCanChat(1L));
        assertEquals(ErrorCode.DAILY_TOKEN_LIMIT, daily.getErrorCode());

        when(aiUsageMapper.sumTokensSince(eq(1L), any(LocalDateTime.class))).thenReturn(10L);
        assertDoesNotThrow(() -> service.assertCanChat(1L));
    }

    @Test
    void assertCanChatChecksTeamAndGlobalBudgets() {
        when(authService.quota(1L)).thenReturn(quota(100000, "5"));
        when(monthlyMapper.find(1L, month())).thenReturn(usage(1000L, BigDecimal.ONE));
        when(settingsService.current()).thenReturn(settings());
        when(teamService.quota(2L)).thenReturn(new TeamQuota(10000L, new BigDecimal("5")));

        when(teamUsageMapper.find(2L, month()))
                .thenReturn(teamUsage(10000L, BigDecimal.ZERO));
        BizException teamTokens = assertThrows(BizException.class,
                () -> service.assertCanChat(1L, 2L));
        assertEquals(ErrorCode.TEAM_QUOTA_EXCEEDED, teamTokens.getErrorCode());

        when(teamUsageMapper.find(2L, month()))
                .thenReturn(teamUsage(100L, new BigDecimal("5")));
        BizException teamCost = assertThrows(BizException.class,
                () -> service.assertCanChat(1L, 2L));
        assertEquals(ErrorCode.TEAM_QUOTA_EXCEEDED, teamCost.getErrorCode());

        when(teamUsageMapper.find(2L, month())).thenReturn(null);
        when(globalUsageMapper.find(month())).thenReturn(new UsageTotals(1_000_000L, BigDecimal.ZERO, 0L));
        BizException globalTokens = assertThrows(BizException.class,
                () -> service.assertCanChat(1L, 2L));
        assertEquals(ErrorCode.GLOBAL_BUDGET_EXCEEDED, globalTokens.getErrorCode());

        when(globalUsageMapper.find(month()))
                .thenReturn(new UsageTotals(0L, new BigDecimal("20"), 0L));
        BizException globalCost = assertThrows(BizException.class,
                () -> service.assertCanChat(1L, 2L));
        assertEquals(ErrorCode.GLOBAL_BUDGET_EXCEEDED, globalCost.getErrorCode());

        when(globalUsageMapper.find(month())).thenReturn(new UsageTotals(0L, BigDecimal.ZERO, 0L));
        assertDoesNotThrow(() -> service.assertCanChat(1L, 2L));
        verify(teamService, times(5)).requireMember(1L, 2L);
    }

    @Test
    void assertCanChatFallsBackWhenGlobalUsageUnavailable() {
        when(authService.quota(1L)).thenReturn(quota(100000, "5"));
        when(monthlyMapper.find(1L, month())).thenReturn(usage(1000L, BigDecimal.ONE));
        when(settingsService.current()).thenReturn(settings());
        when(globalUsageMapper.find(month())).thenReturn(null);
        when(monthlyMapper.sumByMonth(month())).thenReturn(null);
        assertDoesNotThrow(() -> service.assertCanChat(1L));

        when(globalUsageMapper.find(month())).thenThrow(new RuntimeException("db down"));
        when(monthlyMapper.sumByMonth(month()))
                .thenReturn(new UsageTotals(2_000_000L, BigDecimal.ZERO, 0L));
        BizException budget = assertThrows(BizException.class, () -> service.assertCanChat(1L));
        assertEquals(ErrorCode.GLOBAL_BUDGET_EXCEEDED, budget.getErrorCode());
    }

    @Test
    void reserveChatRejectsLockMissingCostExhaustedAndFailedAdd() {
        when(authService.quota(1L)).thenReturn(quota(10000, "5"));
        when(monthlyMapper.lockUserRow(1L)).thenReturn(null);
        BizException unauthorized = assertThrows(BizException.class,
                () -> service.reserveChat(1L, null));
        assertEquals(ErrorCode.UNAUTHORIZED, unauthorized.getErrorCode());

        when(monthlyMapper.lockUserRow(1L)).thenReturn(1L);
        when(monthlyMapper.findForUpdate(1L, month()))
                .thenReturn(usage(1000L, new BigDecimal("5.01")));
        BizException costLimit = assertThrows(BizException.class,
                () -> service.reserveChat(1L, null));
        assertEquals(ErrorCode.USER_QUOTA_EXCEEDED, costLimit.getErrorCode());

        when(monthlyMapper.findForUpdate(1L, month()))
                .thenReturn(null, usage(null, null));
        when(monthlyMapper.insertEmpty(1L, month())).thenReturn(1);
        when(monthlyMapper.add(1L, month(), 8000L, new BigDecimal("0.06"))).thenReturn(0);
        BizException addFailed = assertThrows(BizException.class,
                () -> service.reserveChat(1L, null));
        assertEquals(ErrorCode.USER_QUOTA_EXCEEDED, addFailed.getErrorCode());
        verify(monthlyMapper).insertEmpty(1L, month());
        verify(settingsService, never()).current();
    }

    @Test
    void reserveChatWithTeamWritesFullLedger() {
        stubUserReserveSuccess();
        when(teamService.quota(2L)).thenReturn(new TeamQuota(100000L, new BigDecimal("5")));
        when(teamUsageMapper.lockTeamRow(2L)).thenReturn(2L);
        when(teamUsageMapper.findForUpdate(2L, month()))
                .thenReturn(teamUsage(1000L, BigDecimal.ZERO));
        when(teamUsageMapper.reserve(2L, month(), 12000L, new BigDecimal("0.12"),
                100000L, new BigDecimal("5"))).thenReturn(1);
        when(globalUsageMapper.find(month())).thenReturn(new UsageTotals(0L, BigDecimal.ZERO, 0L));
        when(globalUsageMapper.findForUpdate(month()))
                .thenReturn(new UsageTotals(0L, BigDecimal.ZERO, 0L));
        when(globalUsageMapper.reserve(month(), 8000L, new BigDecimal("0.06"),
                1_000_000L, new BigDecimal("20"))).thenReturn(1);
        doAnswer(invocation -> {
            UsageReservationEntity entity = invocation.getArgument(0);
            entity.setId(20L);
            return 1;
        }).when(reservationMapper).insert(any(UsageReservationEntity.class));

        ChatReservation reservation = service.reserveChat(1L, 2L);

        assertEquals(20L, reservation.id());
        assertEquals(8000L, reservation.user().tokens());
        assertNotNull(reservation.team());
        assertEquals(12000L, reservation.team().tokens());
        assertMoney("0.12", reservation.team().cost());
        assertNotNull(reservation.global());
        assertEquals(8000L, reservation.global().tokens());
        verify(teamService).requireMember(1L, 2L);
        verify(teamUsageMapper).ensureRow(2L, month());
        verify(teamUsageMapper).reserve(2L, month(), 12000L, new BigDecimal("0.12"),
                100000L, new BigDecimal("5"));
        ArgumentCaptor<UsageReservationEntity> captor =
                ArgumentCaptor.forClass(UsageReservationEntity.class);
        verify(reservationMapper).insert(captor.capture());
        UsageReservationEntity ledger = captor.getValue();
        assertEquals(1L, ledger.getUserId());
        assertEquals(2L, ledger.getTeamId());
        assertEquals(8000L, ledger.getUserTokens());
        assertEquals(12000L, ledger.getTeamTokens());
        assertMoney("0.12", ledger.getTeamCost());
        assertEquals(8000L, ledger.getGlobalTokens());
        assertMoney("0.06", ledger.getGlobalCost());
        assertEquals("ACTIVE", ledger.getStatus());
        assertNotNull(ledger.getExpiresAt());
    }

    @Test
    void reserveChatRejectsWhenGlobalBudgetExhausted() {
        stubUserReserveSuccess();
        when(globalUsageMapper.find(month())).thenReturn(new UsageTotals(0L, BigDecimal.ZERO, 0L));

        when(globalUsageMapper.findForUpdate(month()))
                .thenReturn(new UsageTotals(1_000_000L, BigDecimal.ZERO, 0L));
        BizException tokenBudget = assertThrows(BizException.class,
                () -> service.reserveChat(1L, null));
        assertEquals(ErrorCode.GLOBAL_BUDGET_EXCEEDED, tokenBudget.getErrorCode());

        when(globalUsageMapper.findForUpdate(month()))
                .thenReturn(new UsageTotals(0L, new BigDecimal("20"), 0L));
        BizException costBudget = assertThrows(BizException.class,
                () -> service.reserveChat(1L, null));
        assertEquals(ErrorCode.GLOBAL_BUDGET_EXCEEDED, costBudget.getErrorCode());

        when(globalUsageMapper.findForUpdate(month()))
                .thenReturn(new UsageTotals(0L, BigDecimal.ZERO, 0L));
        when(globalUsageMapper.reserve(month(), 8000L, new BigDecimal("0.06"),
                1_000_000L, new BigDecimal("20"))).thenReturn(0);
        BizException reserveFailed = assertThrows(BizException.class,
                () -> service.reserveChat(1L, null));
        assertEquals(ErrorCode.GLOBAL_BUDGET_EXCEEDED, reserveFailed.getErrorCode());
        verify(reservationMapper, never()).insert(any(UsageReservationEntity.class));
    }

    @Test
    void reserveChatInitializesGlobalRowAndFallsBackWhenTableMissing() {
        stubUserReserveSuccess();
        String lock = "shiye:global_usage:" + month();
        when(globalUsageMapper.find(month())).thenReturn(null);
        when(globalUsageMapper.acquireLock(lock)).thenReturn(1);
        when(globalUsageMapper.findForUpdate(month())).thenReturn(null);
        when(globalUsageMapper.reserve(month(), 8000L, new BigDecimal("0.06"),
                1_000_000L, new BigDecimal("20"))).thenReturn(1);
        doAnswer(invocation -> {
            UsageReservationEntity entity = invocation.getArgument(0);
            entity.setId(30L);
            return 1;
        }).when(reservationMapper).insert(any(UsageReservationEntity.class));

        ChatReservation initialized = service.reserveChat(1L, null);

        assertEquals(30L, initialized.id());
        assertNotNull(initialized.global());
        verify(globalUsageMapper).initRow(month());
        verify(globalUsageMapper).releaseLock(lock);

        when(globalUsageMapper.acquireLock(lock)).thenReturn(0);
        doThrow(new BadSqlGrammarException("init", "sql", new SQLException("missing")))
                .when(globalUsageMapper).initRow(month());
        ChatReservation fallback = service.reserveChat(1L, null);

        assertNull(fallback.global());
        ArgumentCaptor<UsageReservationEntity> captor =
                ArgumentCaptor.forClass(UsageReservationEntity.class);
        verify(reservationMapper, times(2)).insert(captor.capture());
        UsageReservationEntity ledger = captor.getAllValues().get(1);
        assertEquals(0L, ledger.getGlobalTokens());
        assertMoney("0", ledger.getGlobalCost());
        verify(globalUsageMapper, times(1)).releaseLock(lock);
    }

    @Test
    void reserveTeamChatRejectsMissingTeamAndClampsReserve() {
        when(teamService.quota(2L)).thenReturn(new TeamQuota(10000L, new BigDecimal("5")));
        when(teamUsageMapper.lockTeamRow(2L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class,
                () -> service.reserveTeamChat(1L, 2L, 12000L, new BigDecimal("0.12")));
        assertEquals(ErrorCode.TEAM_QUOTA_EXCEEDED, missing.getErrorCode());

        when(teamUsageMapper.lockTeamRow(2L)).thenReturn(2L);
        when(teamUsageMapper.findForUpdate(2L, month()))
                .thenReturn(teamUsage(10000L, BigDecimal.ZERO));
        BizException exhausted = assertThrows(BizException.class,
                () -> service.reserveTeamChat(1L, 2L, 12000L, new BigDecimal("0.12")));
        assertEquals(ErrorCode.TEAM_QUOTA_EXCEEDED, exhausted.getErrorCode());
        verify(teamUsageMapper).ensureRow(2L, month());

        TeamUsageMonthlyEntity partial = teamUsage(9500L, new BigDecimal("0.5"));
        when(teamUsageMapper.findForUpdate(2L, month())).thenReturn(partial);
        when(teamUsageMapper.reserve(2L, month(), 500L, new BigDecimal("0.12"),
                10000L, new BigDecimal("5"))).thenReturn(0);
        BizException reserveFailed = assertThrows(BizException.class,
                () -> service.reserveTeamChat(1L, 2L, 12000L, new BigDecimal("0.12")));
        assertEquals(ErrorCode.TEAM_QUOTA_EXCEEDED, reserveFailed.getErrorCode());

        when(teamUsageMapper.reserve(2L, month(), 500L, new BigDecimal("0.12"),
                10000L, new BigDecimal("5"))).thenReturn(1);
        TeamReservation reservation = service.reserveTeamChat(
                1L, 2L, 12000L, new BigDecimal("0.12"));
        assertEquals(2L, reservation.teamId());
        assertEquals(500L, reservation.tokens());
        assertMoney("0.12", reservation.cost());

        BizException nullCost = assertThrows(BizException.class,
                () -> service.reserveTeamChat(1L, 2L, 12000L, null));
        assertEquals(ErrorCode.TEAM_QUOTA_EXCEEDED, nullCost.getErrorCode());
        verify(teamService, times(5)).requireMember(1L, 2L);
    }

    @Test
    void releaseTeamChatIgnoresNullAndSwallowsFailure() {
        service.releaseTeamChat(null);
        verify(teamUsageMapper, never()).release(anyLong(), anyString(), anyLong(), any());

        TeamReservation reservation = new TeamReservation(
                2L, month(), 500L, new BigDecimal("0.12"));
        service.releaseTeamChat(reservation);
        verify(teamUsageMapper).release(2L, month(), 500L, new BigDecimal("0.12"));

        doThrow(new RuntimeException("db down")).when(teamUsageMapper)
                .release(2L, month(), 500L, new BigDecimal("0.12"));
        assertDoesNotThrow(() -> service.releaseTeamChat(reservation));
    }

    @Test
    void recordChatStoresEntityAggregatesAndReturnsUsage() {
        RecordedUsage recorded = service.recordChat(
                1L, "req1", "WEB", "deepseek",
                1_000_000, 500_000, new BigDecimal("2"), new BigDecimal("8"),
                120, 30, false, 88L, 2L);

        ArgumentCaptor<AiUsageEntity> captor = ArgumentCaptor.forClass(AiUsageEntity.class);
        verify(aiUsageMapper).insert(captor.capture());
        AiUsageEntity entity = captor.getValue();
        assertEquals("req1", entity.getRequestId());
        assertEquals(1L, entity.getUserId());
        assertEquals(2L, entity.getTeamId());
        assertEquals("WEB", entity.getSource());
        assertEquals("CHAT", entity.getScene());
        assertEquals("deepseek", entity.getModel());
        assertEquals(1_000_000, entity.getPromptTokens());
        assertEquals(500_000, entity.getCompletionTokens());
        assertEquals(1_500_000, entity.getTotalTokens());
        assertMoney("6", entity.getCost());
        assertEquals("CNY", entity.getCurrency());
        assertEquals(120, entity.getLatencyMs());
        assertEquals(30, entity.getFirstTokenMs());
        assertEquals("SUCCESS", entity.getStatus());
        assertEquals(false, entity.getEstimated());
        assertEquals(88L, entity.getConversationId());

        verify(monthlyMapper).increment(eq(1L), eq(month()), eq(1_500_000L),
                argThat(cost -> cost.compareTo(new BigDecimal("6")) == 0));
        verify(teamUsageMapper).increment(eq(2L), eq(month()), eq(1_500_000L),
                argThat(cost -> cost.compareTo(new BigDecimal("6")) == 0));
        verify(globalUsageMapper).add(eq(month()), eq(1_500_000L),
                argThat(cost -> cost.compareTo(new BigDecimal("6")) == 0), eq(1L));
        assertEquals(1_500_000, recorded.totalTokens());
        assertMoney("6", recorded.cost());
        assertEquals("CNY", recorded.currency());
        assertEquals(false, recorded.estimated());
    }

    @Test
    void recordChatHandlesNullPricesAndSwallowsGlobalFailure() {
        doThrow(new RuntimeException("global down")).when(globalUsageMapper)
                .add(anyString(), anyLong(), any(), anyLong());

        RecordedUsage recorded = service.recordChat(
                1L, "req2", "WEB", "model",
                100, 50, null, null, 10, null, true, null, null);

        ArgumentCaptor<AiUsageEntity> captor = ArgumentCaptor.forClass(AiUsageEntity.class);
        verify(aiUsageMapper).insert(captor.capture());
        AiUsageEntity entity = captor.getValue();
        assertNull(entity.getTeamId());
        assertMoney("0", entity.getCost());
        assertNull(entity.getFirstTokenMs());
        assertEquals(true, entity.getEstimated());
        verify(teamUsageMapper, never()).increment(anyLong(), anyString(), anyLong(), any());
        assertEquals(150, recorded.totalTokens());
        assertMoney("0", recorded.cost());
    }

    @Test
    void recordEvalRecordsUsageAndComputesCost() {
        RecordedUsage first = service.recordEval(
                1L, "eval1", "eval-model",
                1_000_000, 1_000_000, new BigDecimal("1"), new BigDecimal("3"),
                50, false);
        service.recordEval(
                1L, "eval2", "eval-model",
                100, 50, null, null, 10, true);

        ArgumentCaptor<AiUsageEntity> captor = ArgumentCaptor.forClass(AiUsageEntity.class);
        verify(aiUsageMapper, times(2)).insert(captor.capture());
        AiUsageEntity entity = captor.getAllValues().get(0);
        assertEquals("ADMIN", entity.getSource());
        assertEquals("EVAL", entity.getScene());
        assertNull(entity.getTeamId());
        assertEquals(2_000_000, entity.getTotalTokens());
        assertMoney("4", entity.getCost());
        assertEquals("SUCCESS", entity.getStatus());
        assertEquals(0, captor.getAllValues().get(1).getCost().signum());
        verify(monthlyMapper).increment(eq(1L), eq(month()), eq(2_000_000L),
                argThat(cost -> cost.compareTo(new BigDecimal("4")) == 0));
        verify(globalUsageMapper).add(eq(month()), eq(2_000_000L),
                argThat(cost -> cost.compareTo(new BigDecimal("4")) == 0), eq(1L));
        assertMoney("4", first.cost());
        assertEquals(2_000_000, first.totalTokens());
        assertTrue(captor.getAllValues().get(1).getEstimated());
    }

    @Test
    void recordFailedChatWritesFailedUsageWithOptionalTeam() {
        service.recordFailedChat(1L, "fail1", "WEB", "model", "AI_FAILED", 200, 88L, 2L);
        service.recordFailedChat(1L, "fail2", "WEB", "model", "AI_FAILED", 50, null, null);

        ArgumentCaptor<AiUsageEntity> captor = ArgumentCaptor.forClass(AiUsageEntity.class);
        verify(aiUsageMapper, times(2)).insert(captor.capture());
        AiUsageEntity first = captor.getAllValues().get(0);
        assertEquals("FAILED", first.getStatus());
        assertEquals("AI_FAILED", first.getErrorCode());
        assertEquals(0, first.getTotalTokens());
        assertMoney("0", first.getCost());
        assertEquals(2L, first.getTeamId());
        assertEquals(88L, first.getConversationId());
        assertEquals(200, first.getLatencyMs());
        assertNull(captor.getAllValues().get(1).getTeamId());
        verify(monthlyMapper, times(2)).increment(eq(1L), eq(month()), eq(0L),
                argThat(cost -> cost.signum() == 0));
        verify(teamUsageMapper, times(1)).increment(eq(2L), eq(month()), eq(0L),
                argThat(cost -> cost.signum() == 0));
        verify(globalUsageMapper, times(2)).add(eq(month()), eq(0L),
                argThat(cost -> cost.signum() == 0), eq(1L));
    }

    @Test
    void recordRerankClampsTokensAndWritesUsage() {
        service.recordRerank(1L, "rr1", "WEB", "bge", 500, 30, 88L, 2L);
        service.recordRerank(1L, "rr2", "WEB", "bge", -5, 10, 88L, null);

        ArgumentCaptor<AiUsageEntity> captor = ArgumentCaptor.forClass(AiUsageEntity.class);
        verify(aiUsageMapper, times(2)).insert(captor.capture());
        AiUsageEntity first = captor.getAllValues().get(0);
        assertEquals("RERANK", first.getScene());
        assertEquals(500, first.getPromptTokens());
        assertEquals(500, first.getTotalTokens());
        assertMoney("0", first.getCost());
        assertEquals(88L, first.getConversationId());
        AiUsageEntity second = captor.getAllValues().get(1);
        assertEquals(0, second.getPromptTokens());
        assertEquals(0, second.getTotalTokens());
        verify(monthlyMapper).increment(eq(1L), eq(month()), eq(500L),
                argThat(cost -> cost.signum() == 0));
        verify(monthlyMapper).increment(eq(1L), eq(month()), eq(0L),
                argThat(cost -> cost.signum() == 0));
        verify(teamUsageMapper, times(1)).increment(eq(2L), eq(month()), eq(500L),
                argThat(cost -> cost.signum() == 0));
        verify(globalUsageMapper, times(2)).add(eq(month()), anyLong(),
                argThat(cost -> cost.signum() == 0), eq(1L));
    }

    @Test
    void recordSummaryAndEmbeddingRecordUsage() {
        service.recordSummary(1L, "sum1", "WEB", "model",
                1000, 500, new BigDecimal("2"), new BigDecimal("4"),
                90, true, 77L);
        service.recordSummary(1L, "sum2", "WEB", "model",
                10, 5, null, null, 10, false, 78L);
        service.recordEmbedding(1L, "emb1", "WEB", "embed-model", 300, 40, 77L);
        service.recordEmbedding(1L, "emb2", "WEB", "embed-model", -10, 5, 78L);

        ArgumentCaptor<AiUsageEntity> captor = ArgumentCaptor.forClass(AiUsageEntity.class);
        verify(aiUsageMapper, times(4)).insert(captor.capture());
        List<AiUsageEntity> entities = captor.getAllValues();
        AiUsageEntity summary = entities.get(0);
        assertEquals("SUMMARY", summary.getScene());
        assertEquals(1500, summary.getTotalTokens());
        assertMoney("0.004", summary.getCost());
        assertEquals(77L, summary.getArticleId());
        assertEquals(true, summary.getEstimated());
        assertMoney("0", entities.get(1).getCost());
        AiUsageEntity embedding = entities.get(2);
        assertEquals("EMBEDDING", embedding.getScene());
        assertEquals(300, embedding.getTotalTokens());
        assertMoney("0", embedding.getCost());
        assertEquals(true, embedding.getEstimated());
        assertEquals(77L, embedding.getArticleId());
        assertEquals(0, entities.get(3).getTotalTokens());

        verify(monthlyMapper).increment(eq(1L), eq(month()), eq(1500L),
                argThat(cost -> cost.compareTo(new BigDecimal("0.004")) == 0));
        verify(monthlyMapper).increment(eq(1L), eq(month()), eq(300L),
                argThat(cost -> cost.signum() == 0));
        verify(globalUsageMapper, times(4)).add(eq(month()), anyLong(), any(), eq(1L));
    }

    @Test
    void recordsPagingFiltersAndReturnsEmpty() {
        when(aiUsageMapper.count(1L, "WEB", "CHAT", "model", "SUCCESS")).thenReturn(0L);
        PageResult<UsageRecordVO> empty = service.records(
                1L, 0, 0, " WEB ", " CHAT ", "model", " SUCCESS ");
        assertTrue(empty.items().isEmpty());
        assertEquals(1, empty.page());
        assertEquals(20, empty.pageSize());
        verify(aiUsageMapper, never()).findPage(
                anyLong(), any(), any(), any(), any(), anyInt(), anyInt());

        when(aiUsageMapper.count(1L, null, null, null, null)).thenReturn(0L);
        PageResult<UsageRecordVO> clamped = service.records(1L, 3, 500, "  ", null, " ", "");
        assertEquals(3, clamped.page());
        assertEquals(100, clamped.pageSize());

        when(aiUsageMapper.count(1L, "WEB", "CHAT", "model", "SUCCESS")).thenReturn(1L);
        when(aiUsageMapper.findPage(1L, "WEB", "CHAT", "model", "SUCCESS", 10, 10))
                .thenReturn(List.of(usageRow(55L)));
        PageResult<UsageRecordVO> page = service.records(
                1L, 2, 10, " WEB ", " CHAT ", "model", " SUCCESS ");
        assertEquals(1L, page.total());
        assertEquals(2, page.page());
        assertEquals(10, page.pageSize());
        assertEquals("55", page.items().get(0).id());
        assertEquals("req-55", page.items().get(0).requestId());
        assertEquals(10, page.items().get(0).promptTokens());
        assertEquals(5, page.items().get(0).completionTokens());
        assertEquals(15, page.items().get(0).totalTokens());
    }

    @Test
    void summaryAggregatesTotalsBreakdownsAndDaily() {
        LocalDate to = LocalDate.now(ZoneOffset.UTC);
        LocalDate fromDate = to.minusDays(2);
        LocalDateTime from = fromDate.atStartOfDay();
        UsageRangeTotalsRow totals = new UsageRangeTotalsRow();
        totals.setCalls(5L);
        totals.setTokens(100L);
        totals.setCost(new BigDecimal("1.5"));
        totals.setErrors(1L);
        when(aiUsageMapper.summary(1L, from)).thenReturn(totals);
        when(aiUsageMapper.summaryByScene(1L, from)).thenReturn(List.of(
                breakdown("CHAT", 3L, 60L, new BigDecimal("0.9")),
                breakdown("SUMMARY", null, null, null)));
        when(aiUsageMapper.summaryBySource(1L, from)).thenReturn(List.of(
                breakdown("WEB", 5L, 100L, new BigDecimal("1.5"))));
        UsageDailyRow dayRow = new UsageDailyRow();
        dayRow.setDate(to);
        dayRow.setCalls(2L);
        dayRow.setTokens(40L);
        dayRow.setCost(new BigDecimal("0.5"));
        dayRow.setErrors(1L);
        UsageDailyRow noDate = new UsageDailyRow();
        noDate.setDate(null);
        when(aiUsageMapper.summaryDaily(1L, from)).thenReturn(List.of(noDate, dayRow));

        UsageSummaryVO summary = service.summary(1L, 3);

        assertEquals(fromDate, summary.from());
        assertEquals(to, summary.to());
        assertEquals(3, summary.days());
        assertEquals(5L, summary.calls());
        assertEquals(100L, summary.tokens());
        assertMoney("1.5", summary.cost());
        assertEquals(1L, summary.errors());
        assertEquals(2, summary.scenes().size());
        UsageBreakdownVO scene = summary.scenes().get(0);
        assertEquals("CHAT", scene.label());
        assertEquals(3L, scene.calls());
        assertEquals(60L, scene.tokens());
        assertMoney("0.9", scene.cost());
        UsageBreakdownVO emptyScene = summary.scenes().get(1);
        assertEquals(0L, emptyScene.calls());
        assertEquals(0L, emptyScene.tokens());
        assertEquals(BigDecimal.ZERO, emptyScene.cost());
        assertEquals(1, summary.sources().size());
        assertEquals(3, summary.daily().size());
        UsageDailyVO firstDay = summary.daily().get(0);
        assertEquals(fromDate, firstDay.date());
        assertEquals(0L, firstDay.calls());
        assertEquals(BigDecimal.ZERO, firstDay.cost());
        assertEquals(0L, firstDay.errors());
        UsageDailyVO lastDay = summary.daily().get(2);
        assertEquals(2L, lastDay.calls());
        assertEquals(40L, lastDay.tokens());
        assertMoney("0.5", lastDay.cost());
        assertEquals(1L, lastDay.errors());
    }

    @Test
    void summaryHandlesEmptyDataAndClampsDays() {
        when(aiUsageMapper.summary(eq(1L), any(LocalDateTime.class))).thenReturn(null);
        when(aiUsageMapper.summaryByScene(eq(1L), any(LocalDateTime.class))).thenReturn(List.of());
        when(aiUsageMapper.summaryBySource(eq(1L), any(LocalDateTime.class))).thenReturn(List.of());
        when(aiUsageMapper.summaryDaily(eq(1L), any(LocalDateTime.class))).thenReturn(List.of());

        UsageSummaryVO summary = service.summary(1L, 99);
        assertEquals(30, summary.days());
        assertEquals(30, summary.daily().size());
        assertEquals(0L, summary.calls());
        assertEquals(BigDecimal.ZERO, summary.cost());

        UsageSummaryVO oneDay = service.summary(1L, 0);
        assertEquals(1, oneDay.days());
        assertEquals(1, oneDay.daily().size());
    }

    @Test
    void exportCsvWritesHeaderEscapedAndNullFields() {
        AiUsageEntity first = usageRow(1L);
        first.setCreatedAt(LocalDateTime.of(2026, 12, 17, 10, 0));
        first.setSource("WEB,TEST");
        first.setModel("model,1");
        first.setCost(new BigDecimal("0.0123"));
        first.setErrorCode(null);
        AiUsageEntity second = new AiUsageEntity();
        second.setId(2L);
        second.setSource("MANUAL");
        when(aiUsageMapper.findForExport(1L, "WEB", "CHAT", "model", "SUCCESS"))
                .thenReturn(List.of(first, second));

        String csv = service.exportCsv(1L, " WEB ", " CHAT ", "model", " SUCCESS ");

        assertTrue(csv.startsWith(
                "\uFEFFcreatedAt,source,scene,model,promptTokens,completionTokens,totalTokens,"
                        + "cost,currency,latencyMs,firstTokenMs,status,errorCode\n"));
        assertTrue(csv.contains("\"WEB,TEST\",CHAT,\"model,1\",10,5,15,0.0123,CNY,100,20,SUCCESS,"));
        assertTrue(csv.contains("2026-12-17T10:00"));
        assertTrue(csv.contains(",MANUAL,,,0,0,0,0,,0,,,"));
        verify(aiUsageMapper).findForExport(1L, "WEB", "CHAT", "model", "SUCCESS");
        assertEquals(3, csv.split("\n").length);
    }

    @Test
    void releaseChatCompatibilityPathReleasesAggregates() {
        service.releaseChat(null);
        verify(monthlyMapper, never()).release(anyLong(), anyString(), anyLong(), any());

        ChatReservation legacy = new ChatReservation(null,
                new UserReservation(1L, month(), 8000L, new BigDecimal("0.06")),
                new TeamReservation(2L, month(), 12000L, new BigDecimal("0.12")),
                new GlobalReservation(month(), 8000L, new BigDecimal("0.06")));
        service.releaseChat(legacy);
        service.releaseChat(new ChatReservation(null, null, null, null));

        verify(monthlyMapper).release(1L, month(), 8000L, new BigDecimal("0.06"));
        verify(teamUsageMapper).release(2L, month(), 12000L, new BigDecimal("0.12"));
        verify(globalUsageMapper).release(month(), 8000L, new BigDecimal("0.06"));
        verify(reservationMapper, never()).markReleased(anyLong());
    }

    @Test
    void releaseChatSwallowsTransactionFailure() {
        when(reservationMapper.markReleased(9L)).thenThrow(new RuntimeException("db down"));
        ChatReservation reservation = new ChatReservation(9L,
                new UserReservation(1L, month(), 8000L, new BigDecimal("0.06")),
                null, null);

        assertDoesNotThrow(() -> service.releaseChat(reservation));

        verify(reservationMapper).markReleased(9L);
        verify(monthlyMapper, never()).release(anyLong(), anyString(), anyLong(), any());
    }

    @Test
    void reapExpiredReservationsHandlesTeamAndZeroAggregates() {
        UsageReservationEntity teamOnly = new UsageReservationEntity();
        teamOnly.setId(21L);
        teamOnly.setUserId(1L);
        teamOnly.setTeamId(2L);
        teamOnly.setMonth(month());
        teamOnly.setUserTokens(0L);
        teamOnly.setUserCost(BigDecimal.ZERO);
        teamOnly.setTeamTokens(5000L);
        teamOnly.setTeamCost(new BigDecimal("0.12"));
        teamOnly.setGlobalTokens(null);
        teamOnly.setGlobalCost(null);

        UsageReservationEntity empty = new UsageReservationEntity();
        empty.setId(22L);
        empty.setUserId(1L);
        empty.setMonth(month());
        empty.setUserTokens(null);
        empty.setUserCost(null);

        UsageReservationEntity globalOnly = new UsageReservationEntity();
        globalOnly.setId(23L);
        globalOnly.setUserId(1L);
        globalOnly.setTeamId(3L);
        globalOnly.setMonth(month());
        globalOnly.setUserTokens(100L);
        globalOnly.setUserCost(new BigDecimal("0.01"));
        globalOnly.setTeamTokens(0L);
        globalOnly.setTeamCost(BigDecimal.ZERO);
        globalOnly.setGlobalTokens(0L);
        globalOnly.setGlobalCost(new BigDecimal("0.05"));

        when(reservationMapper.findExpired(200)).thenReturn(List.of(teamOnly, empty, globalOnly));
        when(reservationMapper.markReleased(21L)).thenReturn(1);
        when(reservationMapper.markReleased(22L)).thenReturn(1);
        when(reservationMapper.markReleased(23L)).thenReturn(1);

        service.reapExpiredReservations();

        verify(teamUsageMapper).release(2L, month(), 5000L, new BigDecimal("0.12"));
        verify(monthlyMapper).release(1L, month(), 100L, new BigDecimal("0.01"));
        verify(globalUsageMapper).release(month(), 0L, new BigDecimal("0.05"));
        verify(teamUsageMapper, never()).release(eq(3L), eq(month()), anyLong(), any());
        verify(reservationMapper, times(3)).markReleased(anyLong());
    }

    @Test
    void reapExpiredReservationsHandlesLoadAndReleaseFailures() {
        when(reservationMapper.findExpired(200)).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(() -> service.reapExpiredReservations());

        UsageReservationEntity failing = new UsageReservationEntity();
        failing.setId(24L);
        failing.setUserId(1L);
        failing.setMonth(month());
        failing.setUserTokens(100L);
        failing.setUserCost(new BigDecimal("0.01"));
        UsageReservationEntity raced = new UsageReservationEntity();
        raced.setId(25L);
        raced.setUserId(1L);
        raced.setMonth(month());
        doReturn(List.of(failing, raced)).when(reservationMapper).findExpired(200);
        when(reservationMapper.markReleased(24L)).thenReturn(1);
        when(reservationMapper.markReleased(25L)).thenReturn(0);
        doThrow(new RuntimeException("release down")).when(monthlyMapper)
                .release(1L, month(), 100L, new BigDecimal("0.01"));

        assertDoesNotThrow(() -> service.reapExpiredReservations());

        verify(reservationMapper).markReleased(24L);
        verify(reservationMapper).markReleased(25L);
        verify(monthlyMapper).release(1L, month(), 100L, new BigDecimal("0.01"));
    }
}
