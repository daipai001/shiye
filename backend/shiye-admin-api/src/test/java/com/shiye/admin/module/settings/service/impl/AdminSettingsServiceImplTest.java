package com.shiye.admin.module.settings.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.admin.module.settings.domain.dto.AdminBudgetUpdateRequest;
import com.shiye.admin.module.settings.domain.dto.AdminSettingsUpdateRequest;
import com.shiye.admin.module.settings.domain.vo.AdminSettingsVO;
import com.shiye.admin.module.settings.domain.vo.AlertTestVO;
import com.shiye.admin.module.settings.mapper.AdminSettingsMapper;
import com.shiye.common.settings.SystemSettings;
import com.shiye.common.webhook.WebhookClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminSettingsServiceImplTest {

    private final AdminSettingsMapper mapper = mock(AdminSettingsMapper.class);
    private final WebhookClient webhookClient = mock(WebhookClient.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    private AdminSettingsServiceImpl service(boolean webhookEnabled, String webhookUrl) {
        return new AdminSettingsServiceImpl(
                mapper,
                objectMapper,
                webhookClient,
                true,
                200000L,
                new BigDecimal("5.000000"),
                2000000L,
                new BigDecimal("20.00"),
                0.8,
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

    @Test
    void getFallsBackToEnvironmentDefaults() {
        when(mapper.findSettings()).thenReturn(null);

        AdminSettingsVO vo = service(false, "").get();

        assertTrue(vo.registrationEnabled());
        assertEquals(200000L, vo.defaultMonthlyTokens());
        assertEquals(0, new BigDecimal("5.000000").compareTo(vo.defaultMonthlyCost()));
        assertEquals(2000000L, vo.globalMonthlyTokens());
        assertEquals(8, vo.ragTopK());
        assertTrue(vo.ragHybridEnabled());
        assertTrue(vo.ragRerankEnabled());
        assertTrue(vo.ragCitationRequired());
        assertEquals("ENV", vo.source());
    }

    @Test
    void getReadsDatabaseOverrides() throws Exception {
        SystemSettings stored = new SystemSettings(
                false, 1000L, new BigDecimal("2.00"), 5000L, new BigDecimal("30.00"),
                0.5, 5, 8000L, 500, 50, 4, false, false, false, true, "INV-1",
                true, "https://hooks.example/x");
        when(mapper.findSettings()).thenReturn(objectMapper.writeValueAsString(stored));

        AdminSettingsVO vo = service(false, "").get();

        assertFalse(vo.registrationEnabled());
        assertEquals(1000L, vo.defaultMonthlyTokens());
        assertEquals(30.00, vo.globalMonthlyCost().doubleValue());
        assertEquals(4, vo.ragTopK());
        assertFalse(vo.ragHybridEnabled());
        assertTrue(vo.registrationInvitationRequired());
        assertEquals("INV-1", vo.registrationInvitationCode());
        assertTrue(vo.alertWebhookEnabled());
        assertEquals("https://hooks.example/x", vo.alertWebhookUrl());
        assertEquals("DATABASE", vo.source());
    }

    @Test
    void currentFallsBackOnInvalidJsonOrDatabaseError() {
        when(mapper.findSettings()).thenReturn("not-json");
        SystemSettings settings = service(false, "").current();
        assertTrue(settings.registrationEnabled());

        when(mapper.findSettings()).thenThrow(new RuntimeException("db down"));
        AdminSettingsVO vo = service(false, "").get();
        assertTrue(vo.registrationEnabled());
        assertEquals("ENV", vo.source());
    }

    @Test
    void updateNormalizesAndPersistsSettings() throws Exception {
        when(mapper.upsertSettings(any(), eq(9L))).thenReturn(1);
        AdminSettingsUpdateRequest request = new AdminSettingsUpdateRequest(
                false,
                1000L,
                new BigDecimal("2.00"),
                5000L,
                new BigDecimal("30.00"),
                0.5,
                5,
                8000L,
                500,
                50,
                4,
                false,
                false,
                false,
                true,
                "INV-1",
                true,
                "https://hooks.example/x");

        AdminSettingsVO vo = service(false, "").update(request, 9L);

        assertFalse(vo.registrationEnabled());
        assertEquals(1000L, vo.defaultMonthlyTokens());
        assertEquals(500, vo.ragChunkTargetSize());
        assertTrue(vo.alertWebhookEnabled());
        assertEquals("DATABASE", vo.source());
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(mapper).upsertSettings(json.capture(), eq(9L));
        assertTrue(json.getValue().contains("\"registrationEnabled\":false"));
        assertTrue(json.getValue().contains("\"globalMonthlyTokens\":5000"));
    }

    @Test
    void updateBudgetKeepsOtherSettingsAndPersists() {
        when(mapper.findSettings()).thenReturn(null);
        when(mapper.upsertSettings(any(), eq(9L))).thenReturn(1);

        AdminSettingsVO vo = service(false, "")
                .updateBudget(new AdminBudgetUpdateRequest(9000L, new BigDecimal("40.00"), 0.6), 9L);

        assertEquals(9000L, vo.globalMonthlyTokens());
        assertEquals(40.00, vo.globalMonthlyCost().doubleValue());
        assertEquals(0.6, vo.alertThreshold());
        assertTrue(vo.registrationEnabled());
        assertEquals(8, vo.ragTopK());
        assertEquals("DATABASE", vo.source());
        verify(mapper).upsertSettings(any(), eq(9L));
    }

    @Test
    void saveFailureIsReported() {
        when(mapper.upsertSettings(any(), eq(9L))).thenThrow(new RuntimeException("db down"));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> service(false, "").updateBudget(
                        new AdminBudgetUpdateRequest(9000L, new BigDecimal("40.00"), 0.6), 9L));

        assertTrue(error.getMessage().contains("保存系统设置失败"));
    }

    @Test
    void testWebhookDisabledOrMissingUrlDoesNotSend() {
        when(mapper.findSettings()).thenReturn(null);

        AlertTestVO disabled = service(false, "https://hooks.example/x").testWebhook();
        assertFalse(disabled.ok());
        assertEquals("Webhook 未启用", disabled.message());

        AlertTestVO missing = service(true, "  ").testWebhook();
        assertFalse(missing.ok());
        assertEquals("未配置 Webhook URL", missing.message());
        verify(webhookClient, never()).send(any(), anyMap());
    }

    @Test
    void testWebhookSendsAlertAndMapsResult() {
        when(mapper.findSettings()).thenReturn(null);
        when(webhookClient.send(eq("https://hooks.example/x"), anyMap()))
                .thenReturn(new WebhookClient.WebhookResult(true, 204, "发送成功"));

        AlertTestVO result = service(true, "https://hooks.example/x").testWebhook();

        assertTrue(result.ok());
        assertEquals(204, result.status());
        assertEquals("发送成功", result.message());
        ArgumentCaptor<Map<String, Object>> payload = mapCaptor();
        verify(webhookClient).send(eq("https://hooks.example/x"), payload.capture());
        assertEquals("ALERT_TEST", payload.getValue().get("event"));
        assertEquals("TEST", payload.getValue().get("level"));

        when(webhookClient.send(eq("https://hooks.example/x"), anyMap()))
                .thenReturn(new WebhookClient.WebhookResult(false, 0, "Webhook 请求失败"));
        AlertTestVO failed = service(true, "https://hooks.example/x").testWebhook();
        assertFalse(failed.ok());
        assertNull(failed.status());
        assertEquals("Webhook 请求失败", failed.message());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<Map<String, Object>> mapCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Map.class);
    }
}
