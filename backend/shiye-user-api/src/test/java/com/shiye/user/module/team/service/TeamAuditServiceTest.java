package com.shiye.user.module.team.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.web.ClientIpResolver;
import com.shiye.user.module.team.mapper.TeamAuditLogMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamAuditServiceTest {

    @Mock
    private TeamAuditLogMapper auditMapper;

    @Mock
    private ClientIpResolver clientIpResolver;

    private SimpleMeterRegistry registry;
    private TeamAuditService service;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        service = new TeamAuditService(
                auditMapper, new ObjectMapper(), clientIpResolver, registry);
    }

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private double failureCount(String reason) {
        return registry.find("shiye.team.audit.write_failures")
                .tag("reason", reason)
                .counter()
                .count();
    }

    @Test
    void recordTruncatesLongFieldsSerializesDetailAndUsesRequestMetadata() {
        MockHttpServletRequest request = new MockHttpServletRequest(
                "POST", "/api/v1/teams/7/members");
        request.addHeader("User-Agent", "u".repeat(600));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(clientIpResolver.resolve(request)).thenReturn("i".repeat(60));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("role", "MEMBER");
        detail.put("count", 2);

        service.record(7L, 9L, "a".repeat(80), "t".repeat(40), "x".repeat(80), detail);

        verify(clientIpResolver).resolve(request);
        verify(auditMapper).insert(
                7L,
                9L,
                "a".repeat(64),
                "t".repeat(32),
                "x".repeat(64),
                "{\"role\":\"MEMBER\",\"count\":2}",
                "i".repeat(45),
                "u".repeat(512));
        assertEquals(0.0, failureCount("missing_table"));
        assertEquals(0.0, failureCount("serialize"));
    }

    @Test
    void recordHandlesMissingRequestNullTargetIdAndNullDetail() {
        service.record(1L, 2L, "member.remove", "user", null, null);

        verify(auditMapper).insert(1L, 2L, "member.remove", "user", null, null, null, null);
        verifyNoInteractions(clientIpResolver);
    }

    @Test
    void recordUsesShortRequestMetadataAndStringifiesNumericTargetId() {
        MockHttpServletRequest request = new MockHttpServletRequest(
                "POST", "/api/v1/teams/3/articles");
        request.addHeader("User-Agent", "ShiYeTest/1.0");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(clientIpResolver.resolve(request)).thenReturn("203.0.113.9");

        service.record(3L, 4L, "article.share", "article", 9876543210L, "detail");

        verify(auditMapper).insert(
                3L,
                4L,
                "article.share",
                "article",
                "9876543210",
                "\"detail\"",
                "203.0.113.9",
                "ShiYeTest/1.0");
    }

    @Test
    void recordCountsMissingTableFailureAndDoesNotThrow() {
        doThrow(new BadSqlGrammarException("insert", "INSERT INTO team_audit_logs",
                new SQLException("Table 'team_audit_logs' doesn't exist")))
                .when(auditMapper)
                .insert(anyLong(), anyLong(), any(), any(), any(), any(), any(), any());

        assertDoesNotThrow(() -> service.record(1L, 2L, "invite", "team", 3L, null));

        assertEquals(1.0, failureCount("missing_table"));
        assertEquals(0.0, failureCount("serialize"));
    }

    @Test
    void recordCountsSerializeFailureAndSkipsInsert() {
        assertDoesNotThrow(() -> service.record(1L, 2L, "invite", "team", 3L, new Object()));

        assertEquals(1.0, failureCount("serialize"));
        assertEquals(0.0, failureCount("missing_table"));
        verifyNoInteractions(auditMapper, clientIpResolver);
    }
}
