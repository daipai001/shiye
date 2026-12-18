package com.shiye.user.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.security.JwtTokenService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserJwtAuthFilterTest {

    private final JwtTokenService jwtTokenService = mock(JwtTokenService.class);
    private final UserStatusProvider userStatusProvider = mock(UserStatusProvider.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final UserJwtAuthFilter filter = new UserJwtAuthFilter(
            jwtTokenService, objectMapper, userStatusProvider);

    @AfterEach
    void clearContext() {
        UserContext.clear();
    }

    private MockHttpServletRequest request(String method, String uri, String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        if (authorization != null) {
            request.addHeader(HttpHeaders.AUTHORIZATION, authorization);
        }
        return request;
    }

    private int code(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString()).path("code").asInt();
    }

    private void assertError(MockHttpServletResponse response, ErrorCode errorCode)
            throws Exception {
        assertEquals(errorCode.httpStatus(), response.getStatus());
        assertEquals(errorCode.code(), code(response));
        assertTrue(response.getContentType().startsWith(MediaType.APPLICATION_JSON_VALUE));
    }

    @Test
    void shouldNotFilterSkipsOptionsPublicAuthAndActuatorPaths() {
        assertTrue(filter.shouldNotFilter(
                new MockHttpServletRequest("OPTIONS", "/api/v1/articles")));
        assertTrue(filter.shouldNotFilter(
                new MockHttpServletRequest("options", "/api/v1/articles")));
        for (String path : List.of(
                "/api/v1/health",
                "/api/v1/auth/register",
                "/api/v1/auth/login",
                "/api/v1/auth/refresh",
                "/api/v1/auth/extension-token",
                "/api/v1/auth/email/verify",
                "/api/v1/auth/password/forgot",
                "/api/v1/auth/password/reset",
                "/actuator/health",
                "/actuator/prometheus")) {
            assertTrue(filter.shouldNotFilter(new MockHttpServletRequest("GET", path)), path);
        }
        for (String path : List.of(
                "/api/v1/articles",
                "/api/v1/auth/logout",
                "/api/v1/auth/email/resend",
                "/api/v1/auth/password/change",
                "/api/v1/health/extra",
                "/actuator")) {
            assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("GET", path)), path);
        }
    }

    @Test
    void rejectsMissingOrNonBearerAuthorizationHeader() throws Exception {
        for (String authorization : new String[] { null, "Basic abc", "bearer token", "Bearer" }) {
            MockHttpServletRequest request = request("GET", "/api/v1/articles", authorization);
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean();
            FilterChain chain = (req, res) -> called.set(true);

            filter.doFilterInternal(request, response, chain);

            assertError(response, ErrorCode.UNAUTHORIZED);
            assertFalse(called.get());
            assertNull(UserContext.get());
        }
        verifyNoInteractions(jwtTokenService, userStatusProvider);
    }

    @Test
    void mapsTokenErrorsAndRejectsNonUserAudienceAndDisabledUsers() throws Exception {
        when(jwtTokenService.parse("expired")).thenThrow(new BizException(ErrorCode.TOKEN_EXPIRED));
        MockHttpServletResponse expiredResponse = new MockHttpServletResponse();
        AtomicBoolean expiredCalled = new AtomicBoolean();
        filter.doFilterInternal(request("GET", "/api/v1/articles", "Bearer expired"),
                expiredResponse, (req, res) -> expiredCalled.set(true));
        assertError(expiredResponse, ErrorCode.TOKEN_EXPIRED);
        assertFalse(expiredCalled.get());
        assertNull(UserContext.get());

        when(jwtTokenService.parse("bad")).thenThrow(new BizException(ErrorCode.UNAUTHORIZED));
        MockHttpServletResponse badResponse = new MockHttpServletResponse();
        AtomicBoolean badCalled = new AtomicBoolean();
        filter.doFilterInternal(request("GET", "/api/v1/articles", "Bearer bad"),
                badResponse, (req, res) -> badCalled.set(true));
        assertError(badResponse, ErrorCode.UNAUTHORIZED);
        assertFalse(badCalled.get());
        assertNull(UserContext.get());

        when(jwtTokenService.parse("audience")).thenReturn(
                new JwtTokenService.JwtPrincipal(7L, "ADMIN"));
        MockHttpServletResponse audienceResponse = new MockHttpServletResponse();
        AtomicBoolean audienceCalled = new AtomicBoolean();
        filter.doFilterInternal(request("GET", "/api/v1/articles", "Bearer audience"),
                audienceResponse, (req, res) -> audienceCalled.set(true));
        assertError(audienceResponse, ErrorCode.INVALID_TOKEN_AUDIENCE);
        assertFalse(audienceCalled.get());
        assertNull(UserContext.get());
        verifyNoInteractions(userStatusProvider);

        when(jwtTokenService.parse("disabled")).thenReturn(
                new JwtTokenService.JwtPrincipal(8L, "USER"));
        when(userStatusProvider.isActive(8L)).thenReturn(false);
        MockHttpServletResponse disabledResponse = new MockHttpServletResponse();
        AtomicBoolean disabledCalled = new AtomicBoolean();
        filter.doFilterInternal(request("GET", "/api/v1/articles", "Bearer disabled"),
                disabledResponse, (req, res) -> disabledCalled.set(true));
        assertError(disabledResponse, ErrorCode.USER_DISABLED);
        assertFalse(disabledCalled.get());
        assertNull(UserContext.get());
    }

    @Test
    void setsUserContextAllowsRequestAndClearsContextAfterChain() throws Exception {
        when(jwtTokenService.parse("token"))
                .thenReturn(new JwtTokenService.JwtPrincipal(42L, "USER"));
        when(userStatusProvider.isActive(42L)).thenReturn(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean();
        AtomicLong visibleUserId = new AtomicLong();
        AtomicReference<UserContext.UserPrincipal> captured = new AtomicReference<>();
        FilterChain chain = (req, res) -> {
            called.set(true);
            captured.set(UserContext.get());
            visibleUserId.set(UserContext.requireUserId());
        };

        filter.doFilterInternal(request("GET", "/api/v1/articles", "Bearer token"),
                response, chain);

        assertTrue(called.get());
        assertEquals(42L, visibleUserId.get());
        assertEquals(42L, captured.get().userId());
        assertEquals("USER", captured.get().role());
        assertNull(UserContext.get());
    }

    @Test
    void clearsUserContextWhenDownstreamChainThrows() {
        when(jwtTokenService.parse("token"))
                .thenReturn(new JwtTokenService.JwtPrincipal(43L, "USER"));
        when(userStatusProvider.isActive(43L)).thenReturn(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> filter.doFilterInternal(request("GET", "/api/v1/articles", "Bearer token"),
                        response, (req, res) -> {
                            assertEquals(43L, UserContext.requireUserId());
                            throw new RuntimeException("chain failed");
                        }));

        assertEquals("chain failed", failure.getMessage());
        assertNull(UserContext.get());
    }
}
