package com.shiye.admin.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.admin.module.auth.domain.vo.AdminSummary;
import com.shiye.admin.module.auth.service.AdminAuthService;
import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.security.JwtTokenService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminJwtAuthFilterTest {

    private final JwtTokenService jwtTokenService = mock(JwtTokenService.class);
    private final AdminRateLimitService rateLimitService = mock(AdminRateLimitService.class);
    private final AdminAuthService adminAuthService = mock(AdminAuthService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AdminJwtAuthFilter filter = new AdminJwtAuthFilter(
            jwtTokenService, objectMapper, rateLimitService, adminAuthService);

    @AfterEach
    void clearContext() {
        AdminContext.clear();
    }

    private MockHttpServletRequest request(String method, String uri, String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        if (authorization != null) {
            request.addHeader(HttpHeaders.AUTHORIZATION, authorization);
        }
        return request;
    }

    private AdminSummary summary(String role) {
        return new AdminSummary("1", "admin@example.com", "Admin", role);
    }

    private int code(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString()).path("code").asInt();
    }

    @Test
    void shouldNotFilterSkipsOptionsHealthAuthAndActuatorPaths() {
        assertTrue(filter.shouldNotFilter(
                new MockHttpServletRequest("OPTIONS", "/admin/api/v1/users")));
        for (String path : List.of(
                "/admin/api/v1/health",
                "/admin/api/v1/auth/login",
                "/admin/api/v1/auth/refresh",
                "/actuator/health",
                "/actuator/prometheus")) {
            assertTrue(filter.shouldNotFilter(new MockHttpServletRequest("GET", path)), path);
        }
        for (String path : List.of(
                "/admin/api/v1/overview",
                "/admin/api/v1/auth/logout",
                "/admin/api/v1/health/extra",
                "/admin/api/v1/users")) {
            assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("GET", path)), path);
        }
    }

    @Test
    void rejectsUnsafePathMarkers() {
        assertTrue(AdminJwtAuthFilter.isUnsafePath(null));
        assertTrue(AdminJwtAuthFilter.isUnsafePath("   "));
        assertTrue(AdminJwtAuthFilter.isUnsafePath("/admin/api/v1/%61dmin"));
        assertTrue(AdminJwtAuthFilter.isUnsafePath("/admin/api/v1/users;x=1"));
        assertTrue(AdminJwtAuthFilter.isUnsafePath("/admin/api/v1\\users"));
        assertTrue(AdminJwtAuthFilter.isUnsafePath("/admin/api/v1//users"));
        assertTrue(AdminJwtAuthFilter.isUnsafePath("/admin/api/v1/../users"));
        assertFalse(AdminJwtAuthFilter.isUnsafePath("/admin/api/v1/users"));
    }

    @Test
    void rejectsUnsafeRequestPathBeforeAuth() throws Exception {
        MockHttpServletRequest request = request("GET", "/admin/api/v1/ad%6dins/users",
                "Bearer token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean();
        FilterChain chain = (req, res) -> called.set(true);

        filter.doFilterInternal(request, response, chain);

        assertEquals(ErrorCode.FORBIDDEN.httpStatus(), response.getStatus());
        assertEquals(ErrorCode.FORBIDDEN.code(), code(response));
        assertFalse(called.get());
        assertNull(AdminContext.get());
        verifyNoInteractions(jwtTokenService, adminAuthService, rateLimitService);
    }

    @Test
    void rejectsMissingOrNonBearerAuthorization() throws Exception {
        for (String authorization : new String[] { null, "Basic abc", "bearer token" }) {
            MockHttpServletRequest request = request("GET", "/admin/api/v1/overview",
                    authorization);
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean();
            FilterChain chain = (req, res) -> called.set(true);

            filter.doFilterInternal(request, response, chain);

            assertEquals(ErrorCode.UNAUTHORIZED.httpStatus(), response.getStatus());
            assertEquals(ErrorCode.UNAUTHORIZED.code(), code(response));
            assertFalse(called.get());
            assertNull(AdminContext.get());
        }
        verifyNoInteractions(jwtTokenService, adminAuthService, rateLimitService);
    }

    @Test
    void mapsTokenAndAdminAuthenticationFailures() throws Exception {
        when(jwtTokenService.parse("token"))
                .thenReturn(new JwtTokenService.JwtPrincipal(1L, "SUPER_ADMIN"));
        when(adminAuthService.authenticate(1L))
                .thenThrow(new BizException(ErrorCode.TOKEN_EXPIRED));
        MockHttpServletResponse expiredResponse = new MockHttpServletResponse();
        AtomicBoolean expiredCalled = new AtomicBoolean();

        filter.doFilterInternal(request("GET", "/admin/api/v1/overview", "Bearer token"),
                expiredResponse, (req, res) -> expiredCalled.set(true));

        assertEquals(ErrorCode.TOKEN_EXPIRED.httpStatus(), expiredResponse.getStatus());
        assertEquals(ErrorCode.TOKEN_EXPIRED.code(), code(expiredResponse));
        assertFalse(expiredCalled.get());
        assertNull(AdminContext.get());

        when(jwtTokenService.parse("bad")).thenThrow(new BizException(ErrorCode.UNAUTHORIZED));
        MockHttpServletResponse badResponse = new MockHttpServletResponse();
        AtomicBoolean badCalled = new AtomicBoolean();

        filter.doFilterInternal(request("GET", "/admin/api/v1/overview", "Bearer bad"),
                badResponse, (req, res) -> badCalled.set(true));

        assertEquals(ErrorCode.UNAUTHORIZED.httpStatus(), badResponse.getStatus());
        assertEquals(ErrorCode.UNAUTHORIZED.code(), code(badResponse));
        assertFalse(badCalled.get());
        assertNull(AdminContext.get());
    }

    @Test
    void rejectsUnknownRoleAndDisallowedPermissions() throws Exception {
        when(jwtTokenService.parse("token"))
                .thenReturn(new JwtTokenService.JwtPrincipal(1L, "SUPER_ADMIN"));
        when(adminAuthService.authenticate(1L)).thenReturn(summary("GUEST"));

        MockHttpServletResponse unknownResponse = new MockHttpServletResponse();
        AtomicBoolean unknownCalled = new AtomicBoolean();
        filter.doFilterInternal(request("GET", "/admin/api/v1/overview", "Bearer token"),
                unknownResponse, (req, res) -> unknownCalled.set(true));
        assertEquals(ErrorCode.FORBIDDEN.code(), code(unknownResponse));
        assertFalse(unknownCalled.get());

        when(adminAuthService.authenticate(1L)).thenReturn(summary("VIEWER"));
        MockHttpServletResponse viewerWriteResponse = new MockHttpServletResponse();
        AtomicBoolean viewerWriteCalled = new AtomicBoolean();
        filter.doFilterInternal(request("POST", "/admin/api/v1/users/1/status", "Bearer token"),
                viewerWriteResponse, (req, res) -> viewerWriteCalled.set(true));
        assertEquals(ErrorCode.FORBIDDEN.code(), code(viewerWriteResponse));
        assertFalse(viewerWriteCalled.get());

        MockHttpServletResponse viewerModelsResponse = new MockHttpServletResponse();
        AtomicBoolean viewerModelsCalled = new AtomicBoolean();
        filter.doFilterInternal(request("GET", "/admin/api/v1/models", "Bearer token"),
                viewerModelsResponse, (req, res) -> viewerModelsCalled.set(true));
        assertEquals(ErrorCode.FORBIDDEN.code(), code(viewerModelsResponse));
        assertFalse(viewerModelsCalled.get());

        when(adminAuthService.authenticate(1L)).thenReturn(summary("OPERATOR"));
        MockHttpServletResponse operatorSettingsResponse = new MockHttpServletResponse();
        AtomicBoolean operatorSettingsCalled = new AtomicBoolean();
        filter.doFilterInternal(request("GET", "/admin/api/v1/settings", "Bearer token"),
                operatorSettingsResponse, (req, res) -> operatorSettingsCalled.set(true));
        assertEquals(ErrorCode.FORBIDDEN.code(), code(operatorSettingsResponse));
        assertFalse(operatorSettingsCalled.get());
        verify(rateLimitService, never()).hit(1L);
    }

    @Test
    void allowsRequestsSetsRateLimitHeadersAndClearsContext() throws Exception {
        when(jwtTokenService.parse("token"))
                .thenReturn(new JwtTokenService.JwtPrincipal(1L, "ignored"));
        when(adminAuthService.authenticate(1L)).thenReturn(summary("ADMIN"));
        when(rateLimitService.hit(1L)).thenReturn(
                new AdminRateLimitService.RateLimitResult(60, 59, 1_800_000_000L, false));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean();
        AtomicReference<AdminContext.AdminPrincipal> captured = new AtomicReference<>();
        FilterChain chain = (req, res) -> {
            called.set(true);
            captured.set(AdminContext.get());
        };

        filter.doFilterInternal(request("GET", "/admin/api/v1/overview", "Bearer token"),
                response, chain);

        assertTrue(called.get());
        assertEquals("60", response.getHeader("X-RateLimit-Limit"));
        assertEquals("59", response.getHeader("X-RateLimit-Remaining"));
        assertEquals("1800000000", response.getHeader("X-RateLimit-Reset"));
        assertEquals(1L, captured.get().adminId());
        assertEquals("SUPER_ADMIN", captured.get().role());
        assertNull(AdminContext.get());

        when(jwtTokenService.parse("operator"))
                .thenReturn(new JwtTokenService.JwtPrincipal(2L, "OPERATOR"));
        when(adminAuthService.authenticate(2L)).thenReturn(
                new AdminSummary("2", "op@example.com", "Op", "OPERATOR"));
        when(rateLimitService.hit(2L)).thenReturn(null);
        MockHttpServletResponse noLimitResponse = new MockHttpServletResponse();
        AtomicBoolean operatorCalled = new AtomicBoolean();
        AtomicReference<AdminContext.AdminPrincipal> operatorCaptured =
                new AtomicReference<>();
        filter.doFilterInternal(request("POST", "/admin/api/v1/users/2/disable", "Bearer operator"),
                noLimitResponse, (req, res) -> {
                    operatorCalled.set(true);
                    operatorCaptured.set(AdminContext.get());
                });

        assertTrue(operatorCalled.get());
        assertNull(noLimitResponse.getHeader("X-RateLimit-Limit"));
        assertEquals("OPERATOR", operatorCaptured.get().role());
        assertNull(AdminContext.get());
    }

    @Test
    void rejectsExceededRateLimitWithHeaders() throws Exception {
        when(jwtTokenService.parse("token"))
                .thenReturn(new JwtTokenService.JwtPrincipal(1L, "SUPER_ADMIN"));
        when(adminAuthService.authenticate(1L)).thenReturn(summary("SUPER_ADMIN"));
        when(rateLimitService.hit(1L)).thenReturn(
                new AdminRateLimitService.RateLimitResult(60, 0, 1_800_000_000L, true));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean();

        filter.doFilterInternal(request("GET", "/admin/api/v1/overview", "Bearer token"),
                response, (req, res) -> called.set(true));

        assertEquals(ErrorCode.RATE_LIMITED.httpStatus(), response.getStatus());
        assertEquals(ErrorCode.RATE_LIMITED.code(), code(response));
        assertEquals("60", response.getHeader("X-RateLimit-Limit"));
        assertEquals("0", response.getHeader("X-RateLimit-Remaining"));
        assertEquals("1800000000", response.getHeader("X-RateLimit-Reset"));
        assertFalse(called.get());
        assertNull(AdminContext.get());
    }
}
