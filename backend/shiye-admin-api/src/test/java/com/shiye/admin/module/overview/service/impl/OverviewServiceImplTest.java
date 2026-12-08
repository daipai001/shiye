package com.shiye.admin.module.overview.service.impl;

import com.shiye.admin.module.overview.domain.entity.UsageSummaryRow;
import com.shiye.admin.module.overview.domain.entity.UsageTrendRow;
import com.shiye.admin.module.overview.mapper.OverviewMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OverviewServiceImplTest {

    private final OverviewMapper mapper = mock(OverviewMapper.class);
    private final OverviewServiceImpl service = new OverviewServiceImpl(mapper);

    @Test
    void fillsSevenDayTrendAndFallsBackToMaxLatency() {
        UsageSummaryRow usage = new UsageSummaryRow();
        usage.setCalls(10L);
        usage.setTokens(1000L);
        usage.setCost(new BigDecimal("0.1"));
        usage.setErrors(1L);
        when(mapper.usageSince(any())).thenReturn(usage);
        when(mapper.p95Latency(any())).thenReturn(null);
        when(mapper.maxLatencySince(any())).thenReturn(500);

        LocalDate trendDay = LocalDate.now(ZoneOffset.UTC).minusDays(2);
        UsageTrendRow trend = new UsageTrendRow();
        trend.setDay(trendDay);
        trend.setCalls(3L);
        trend.setTokens(300L);
        trend.setCost(new BigDecimal("0.03"));
        when(mapper.trendsSince(any())).thenReturn(List.of(trend));
        when(mapper.countUsers()).thenReturn(5L);
        when(mapper.countArticles()).thenReturn(8L);
        when(mapper.countChunks()).thenReturn(20L);
        when(mapper.sourceSplitSince(any())).thenReturn(List.of());
        when(mapper.recentFailures()).thenReturn(List.of());

        var result = service.overview();

        assertEquals(10, result.todayCalls());
        assertEquals(1000, result.todayTokens());
        assertEquals(0.1, result.errorRate(), 0.0001);
        assertEquals(500, result.p95LatencyMs());
        assertEquals(7, result.trends().size());
        assertEquals(0, result.trends().stream()
                .filter((point) -> !point.date().equals(trendDay.toString()))
                .mapToLong((point) -> point.calls())
                .sum());
        assertEquals(3, result.trends().stream()
                .filter((point) -> point.date().equals(trendDay.toString()))
                .findFirst().orElseThrow().calls());
    }

    @Test
    void handlesMissingUsageSummary() {
        when(mapper.usageSince(any())).thenReturn(null);
        when(mapper.p95Latency(any())).thenReturn(120);
        when(mapper.trendsSince(any())).thenReturn(List.of());
        when(mapper.sourceSplitSince(any())).thenReturn(List.of());
        when(mapper.recentFailures()).thenReturn(List.of());

        var result = service.overview();

        assertEquals(0, result.todayCalls());
        assertEquals(0, result.todayTokens());
        assertEquals(BigDecimal.ZERO, result.todayCost());
        assertEquals(0.0, result.errorRate(), 0.0001);
        assertEquals(120, result.p95LatencyMs());
        assertEquals(7, result.trends().size());
        assertEquals(0, result.trends().stream().mapToLong((point) -> point.calls()).sum());
    }
}
