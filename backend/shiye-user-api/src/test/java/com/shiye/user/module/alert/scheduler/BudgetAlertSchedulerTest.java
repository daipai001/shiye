package com.shiye.user.module.alert.scheduler;

import com.shiye.common.settings.SystemSettings;
import com.shiye.common.webhook.WebhookClient;
import com.shiye.user.common.settings.RuntimeSystemSettingsService;
import com.shiye.user.module.usage.domain.vo.UsageTotals;
import com.shiye.user.module.usage.service.UsageService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BudgetAlertSchedulerTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valueOps = mock(ValueOperations.class);
    private final UsageService usageService = mock(UsageService.class);
    private final RuntimeSystemSettingsService settingsService =
            mock(RuntimeSystemSettingsService.class);
    private final WebhookClient webhookClient = mock(WebhookClient.class);
    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final BudgetAlertScheduler scheduler = new BudgetAlertScheduler(
            usageService, settingsService, webhookClient, redisTemplate, meterRegistry);

    @Test
    void tickSkipsWhenWebhookDisabledOrUrlBlank() {
        when(settingsService.current()).thenReturn(
                settings(false, "http://hook.local/alert", 1000, BigDecimal.TEN, 0.8),
                settings(true, "  ", 1000, BigDecimal.TEN, 0.8));

        scheduler.tick();
        scheduler.tick();

        verify(usageService, never()).monthTotals();
        verify(webhookClient, never()).send(anyString(), anyMap());
    }

    @Test
    void tickSkipsWhenThresholdNotReached() {
        when(settingsService.current())
                .thenReturn(settings(true, "http://hook.local/alert", 1000, BigDecimal.TEN, 0.8));
        when(usageService.monthTotals())
                .thenReturn(new UsageTotals(100L, new BigDecimal("1.00"), 2L));

        scheduler.tick();

        verify(webhookClient, never()).send(anyString(), anyMap());
        verify(redisTemplate, never()).hasKey(anyString());
        verify(redisTemplate, never()).opsForValue();
    }

    @Test
    void tickSendsWarningAndMarksDedupe() {
        String url = "http://hook.local/alert";
        when(settingsService.current())
                .thenReturn(settings(true, url, 1000, BigDecimal.TEN, 0.8));
        when(usageService.monthTotals())
                .thenReturn(new UsageTotals(800L, new BigDecimal("1.5"), 3L));
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(webhookClient.send(eq(url), anyMap()))
                .thenReturn(new WebhookClient.WebhookResult(true, 200, "ok"));

        scheduler.tick();

        String month = YearMonth.now(ZoneOffset.UTC).toString();
        String key = "shiye:alert:budget:" + month + ":WARNING";
        verify(redisTemplate).hasKey(key);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(webhookClient).send(eq(url), payloadCaptor.capture());
        Map<String, Object> payload = payloadCaptor.getValue();
        assertEquals("BUDGET_ALERT", payload.get("event"));
        assertEquals("WARNING", payload.get("level"));
        assertEquals(month, payload.get("month"));
        assertEquals(800L, payload.get("tokens"));
        assertEquals(new BigDecimal("1.5"), payload.get("cost"));
        assertEquals(1000L, payload.get("tokenBudget"));
        assertEquals(BigDecimal.TEN, payload.get("costBudget"));
        assertEquals(new BigDecimal("0.8000"), payload.get("tokenRatio"));
        assertEquals(new BigDecimal("0.1500"), payload.get("costRatio"));
        assertEquals(0.8, (Double) payload.get("alertThreshold"), 0.0001);
        assertEquals("全站月度 AI 预算已达到告警阈值", payload.get("message"));
        assertNotNull(payload.get("sentAt"));
        verify(valueOps).set(eq(key), eq("1"), any(Duration.class));
    }

    @Test
    void tickSendsExceededAndSuppressesWarningDedupe() {
        String url = "http://hook.local/alert";
        when(settingsService.current())
                .thenReturn(settings(true, url, 1000, BigDecimal.TEN, 0.8));
        when(usageService.monthTotals())
                .thenReturn(new UsageTotals(1200L, new BigDecimal("1.00"), 3L));
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(webhookClient.send(eq(url), anyMap()))
                .thenReturn(new WebhookClient.WebhookResult(true, 200, "ok"));

        scheduler.tick();

        String month = YearMonth.now(ZoneOffset.UTC).toString();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(webhookClient).send(eq(url), payloadCaptor.capture());
        assertEquals("EXCEEDED", payloadCaptor.getValue().get("level"));
        assertEquals("全站月度 AI 预算已用尽", payloadCaptor.getValue().get("message"));
        assertEquals(new BigDecimal("1.2000"), payloadCaptor.getValue().get("tokenRatio"));

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(valueOps, times(2)).set(keys.capture(), eq("1"), any(Duration.class));
        assertEquals(List.of(
                "shiye:alert:budget:" + month + ":EXCEEDED",
                "shiye:alert:budget:" + month + ":WARNING"), keys.getAllValues());
    }

    @Test
    void tickSkipsAlreadySentAlert() {
        when(settingsService.current())
                .thenReturn(settings(true, "http://hook.local/alert", 1000, BigDecimal.TEN, 0.8));
        when(usageService.monthTotals())
                .thenReturn(new UsageTotals(800L, new BigDecimal("1.00"), 1L));
        when(redisTemplate.hasKey(anyString())).thenReturn(true);

        scheduler.tick();

        verify(webhookClient, never()).send(anyString(), anyMap());
        verify(redisTemplate, never()).opsForValue();
    }

    @Test
    void tickIncrementsCounterOnWebhookFailureAndRetriesNextTick() {
        String url = "http://hook.local/alert";
        when(settingsService.current())
                .thenReturn(settings(true, url, 1000, BigDecimal.TEN, 0.8));
        when(usageService.monthTotals())
                .thenReturn(new UsageTotals(800L, new BigDecimal("1.00"), 1L));
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(webhookClient.send(eq(url), anyMap()))
                .thenReturn(new WebhookClient.WebhookResult(false, 500, "failed"))
                .thenReturn(new WebhookClient.WebhookResult(true, 200, "ok"));

        scheduler.tick();
        scheduler.tick();

        verify(webhookClient, times(2)).send(eq(url), anyMap());
        verify(valueOps, times(1)).set(anyString(), eq("1"), any(Duration.class));
        assertNotNull(meterRegistry.find("shiye.alert.webhook.failures").counter());
        assertEquals(1.0,
                meterRegistry.find("shiye.alert.webhook.failures").counter().count(), 0.0001);
    }

    @Test
    void tickFailsOpenOnRedisErrorsAndHandlesNullCosts() {
        String url = "http://hook.local/alert";
        when(settingsService.current())
                .thenReturn(settings(true, url, 1000, BigDecimal.TEN, 0.8));
        when(usageService.monthTotals()).thenReturn(new UsageTotals(800L, null, 1L));
        when(redisTemplate.hasKey(anyString())).thenThrow(new RuntimeException("redis down"));
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        doThrow(new RuntimeException("redis write failed"))
                .when(valueOps).set(anyString(), eq("1"), any(Duration.class));
        when(webhookClient.send(eq(url), anyMap()))
                .thenReturn(new WebhookClient.WebhookResult(true, 200, "ok"));

        scheduler.tick();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(webhookClient).send(eq(url), payloadCaptor.capture());
        Map<String, Object> payload = payloadCaptor.getValue();
        assertEquals("WARNING", payload.get("level"));
        assertEquals(BigDecimal.ZERO, payload.get("cost"));
        assertEquals(new BigDecimal("0.0000"), payload.get("costRatio"));
        assertEquals(BigDecimal.TEN, payload.get("costBudget"));
        assertEquals(new BigDecimal("0.8000"), payload.get("tokenRatio"));
    }

    private static SystemSettings settings(boolean webhookEnabled, String webhookUrl,
                                           long globalTokens, BigDecimal globalCost,
                                           double threshold) {
        return new SystemSettings(
                true,
                1000L,
                BigDecimal.TEN,
                globalTokens,
                globalCost,
                threshold,
                10,
                0L,
                700,
                100,
                8,
                true,
                true,
                true,
                false,
                "",
                webhookEnabled,
                webhookUrl);
    }
}
