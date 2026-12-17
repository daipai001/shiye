package com.shiye.admin.module.auth.service.impl;

import com.shiye.admin.module.auth.domain.dto.AdminLoginRequest;
import com.shiye.admin.module.auth.domain.entity.AdminRefreshTokenEntity;
import com.shiye.admin.module.auth.domain.entity.AdminUserEntity;
import com.shiye.admin.module.auth.domain.vo.AdminSummary;
import com.shiye.admin.module.auth.domain.vo.AdminTokenResponse;
import com.shiye.admin.module.auth.mapper.AdminRefreshTokenMapper;
import com.shiye.admin.module.auth.mapper.AdminUserMapper;
import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.security.Hashes;
import com.shiye.common.security.JwtTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminAuthServiceImplTest {

    private final AdminUserMapper adminUserMapper = mock(AdminUserMapper.class);
    private final AdminRefreshTokenMapper refreshTokenMapper = mock(AdminRefreshTokenMapper.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final JwtTokenService jwtTokenService = mock(JwtTokenService.class);
    private final AdminAuthServiceImpl service = new AdminAuthServiceImpl(
            adminUserMapper, refreshTokenMapper, passwordEncoder, jwtTokenService);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "refreshExpireSeconds", 3600L);
    }

    @Test
    void loginNormalizesEmailAndIssuesTokens() {
        AdminUserEntity admin = admin(1L, "SUPER_ADMIN", "ACTIVE");
        when(adminUserMapper.findByEmail("admin@example.com")).thenReturn(admin);
        when(passwordEncoder.matches("Passw0rd!", "hash")).thenReturn(true);
        when(jwtTokenService.issue(1L, "SUPER_ADMIN")).thenReturn("access-token");
        when(jwtTokenService.accessTtlSeconds()).thenReturn(7200L);

        AdminTokenResponse result = service.login(
                new AdminLoginRequest(" Admin@Example.com ", "Passw0rd!"),
                "agent-" + "x".repeat(600), "ip-" + "y".repeat(60));

        assertEquals("access-token", result.accessToken());
        assertNotNull(result.refreshToken());
        assertEquals(7200L, result.expiresIn());
        assertEquals("Bearer", result.tokenType());
        assertEquals("1", result.admin().id());
        assertEquals("admin@example.com", result.admin().email());
        assertEquals("SUPER_ADMIN", result.admin().role());
        verify(adminUserMapper).updateLastLogin(1L);
        ArgumentCaptor<AdminRefreshTokenEntity> token = ArgumentCaptor.forClass(AdminRefreshTokenEntity.class);
        verify(refreshTokenMapper).insert(token.capture());
        assertEquals("ADMIN", token.getValue().getSubjectType());
        assertEquals(1L, token.getValue().getSubjectId());
        assertEquals(Hashes.sha256Hex(result.refreshToken()), token.getValue().getTokenHash());
        assertTrue(token.getValue().getExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC)));
        assertEquals(512, token.getValue().getUserAgent().length());
        assertEquals(45, token.getValue().getIp().length());
    }

    @Test
    void loginRejectsUnknownWrongPasswordAndDisabledAdmin() {
        when(adminUserMapper.findByEmail("missing@example.com")).thenReturn(null);
        BizException unknown = assertThrows(BizException.class,
                () -> service.login(new AdminLoginRequest("missing@example.com", "x"), "ua", "ip"));
        assertEquals(ErrorCode.UNAUTHORIZED, unknown.getErrorCode());

        AdminUserEntity disabled = admin(2L, "VIEWER", "DISABLED");
        when(adminUserMapper.findByEmail("disabled@example.com")).thenReturn(disabled);
        when(passwordEncoder.matches("x", "hash")).thenReturn(true);
        BizException disabledError = assertThrows(BizException.class,
                () -> service.login(new AdminLoginRequest("disabled@example.com", "x"), "ua", "ip"));
        assertEquals(ErrorCode.ADMIN_DISABLED, disabledError.getErrorCode());

        AdminUserEntity active = admin(3L, "VIEWER", "ACTIVE");
        when(adminUserMapper.findByEmail("active@example.com")).thenReturn(active);
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);
        BizException wrong = assertThrows(BizException.class,
                () -> service.login(new AdminLoginRequest("active@example.com", "wrong"), "ua", "ip"));
        assertEquals(ErrorCode.UNAUTHORIZED, wrong.getErrorCode());
        verify(adminUserMapper, never()).updateLastLogin(3L);
    }

    @Test
    void loginWithNullEmailDoesNotFailOnNormalization() {
        when(adminUserMapper.findByEmail("")).thenReturn(null);
        assertThrows(BizException.class,
                () -> service.login(new AdminLoginRequest(null, "x"), null, null));
    }

    @Test
    void refreshRotatesValidTokenAndRejectsInvalidCases() {
        AdminRefreshTokenEntity existing = refreshToken(10L, "ADMIN", 1L);
        AdminUserEntity admin = admin(1L, "SUPER_ADMIN", "ACTIVE");
        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("r1"))).thenReturn(existing);
        when(adminUserMapper.findById(1L)).thenReturn(admin);
        when(refreshTokenMapper.revoke(10L, null)).thenReturn(1);
        when(jwtTokenService.issue(1L, "SUPER_ADMIN")).thenReturn("access2");
        when(jwtTokenService.accessTtlSeconds()).thenReturn(3600L);

        AdminTokenResponse result = service.refresh("r1", null, null);

        assertEquals("access2", result.accessToken());
        assertNotNull(result.refreshToken());
        verify(refreshTokenMapper).revoke(10L, null);
        ArgumentCaptor<AdminRefreshTokenEntity> inserted = ArgumentCaptor.forClass(AdminRefreshTokenEntity.class);
        verify(refreshTokenMapper).insert(inserted.capture());
        assertNull(inserted.getValue().getUserAgent());
        assertNull(inserted.getValue().getIp());

        BizException blank = assertThrows(BizException.class, () -> service.refresh(" ", "ua", "ip"));
        assertEquals(ErrorCode.REFRESH_REVOKED, blank.getErrorCode());

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("bad"))).thenReturn(null);
        assertEquals(ErrorCode.REFRESH_REVOKED, assertThrows(BizException.class,
                () -> service.refresh("bad", "ua", "ip")).getErrorCode());

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("user")))
                .thenReturn(refreshToken(11L, "USER", 1L));
        assertEquals(ErrorCode.REFRESH_REVOKED, assertThrows(BizException.class,
                () -> service.refresh("user", "ua", "ip")).getErrorCode());

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("gone")))
                .thenReturn(refreshToken(12L, "ADMIN", 99L));
        when(adminUserMapper.findById(99L)).thenReturn(null);
        assertEquals(ErrorCode.ADMIN_DISABLED, assertThrows(BizException.class,
                () -> service.refresh("gone", "ua", "ip")).getErrorCode());

        AdminUserEntity disabled = admin(2L, "VIEWER", "DISABLED");
        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("disabled")))
                .thenReturn(refreshToken(13L, "ADMIN", 2L));
        when(adminUserMapper.findById(2L)).thenReturn(disabled);
        assertEquals(ErrorCode.ADMIN_DISABLED, assertThrows(BizException.class,
                () -> service.refresh("disabled", "ua", "ip")).getErrorCode());

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("race")))
                .thenReturn(refreshToken(14L, "ADMIN", 1L));
        when(adminUserMapper.findById(1L)).thenReturn(admin);
        when(refreshTokenMapper.revoke(14L, null)).thenReturn(0);
        assertEquals(ErrorCode.REFRESH_REVOKED, assertThrows(BizException.class,
                () -> service.refresh("race", "ua", "ip")).getErrorCode());
    }

    @Test
    void logoutRevokesMatchingTokenOrAllTokens() {
        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("r1")))
                .thenReturn(refreshToken(10L, "ADMIN", 1L));
        service.logout(1L, "r1");
        verify(refreshTokenMapper).revoke(10L, null);

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("other")))
                .thenReturn(refreshToken(11L, "ADMIN", 2L));
        service.logout(1L, "other");
        verify(refreshTokenMapper, never()).revoke(11L, null);

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("user")))
                .thenReturn(refreshToken(12L, "USER", 1L));
        service.logout(1L, "user");
        verify(refreshTokenMapper, never()).revoke(12L, null);

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("missing"))).thenReturn(null);
        service.logout(1L, "missing");
        verify(refreshTokenMapper, org.mockito.Mockito.times(1)).revoke(10L, null);

        service.logout(1L, null);
        service.logout(1L, " ");
        verify(refreshTokenMapper, org.mockito.Mockito.times(2)).revokeAllForSubject("ADMIN", 1L);
    }

    @Test
    void meAndAuthenticateReturnSummaryOrReject() {
        AdminUserEntity admin = admin(1L, "SUPER_ADMIN", "ACTIVE");
        when(adminUserMapper.findById(1L)).thenReturn(admin);

        AdminSummary summary = service.me(1L);

        assertEquals("1", summary.id());
        assertEquals("admin@example.com", summary.email());
        assertEquals("管理员", summary.name());
        assertEquals("SUPER_ADMIN", summary.role());
        assertFalse(summary.id().isBlank());

        when(adminUserMapper.findById(2L)).thenReturn(null);
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class,
                () -> service.authenticate(2L)).getErrorCode());

        when(adminUserMapper.findById(3L)).thenReturn(admin(3L, "VIEWER", "DISABLED"));
        assertEquals(ErrorCode.ADMIN_DISABLED, assertThrows(BizException.class,
                () -> service.authenticate(3L)).getErrorCode());
    }

    private static AdminUserEntity admin(long id, String role, String status) {
        AdminUserEntity admin = new AdminUserEntity();
        admin.setId(id);
        admin.setEmail("admin@example.com");
        admin.setPasswordHash("hash");
        admin.setName("管理员");
        admin.setRole(role);
        admin.setStatus(status);
        return admin;
    }

    private static AdminRefreshTokenEntity refreshToken(long id, String subjectType, long subjectId) {
        AdminRefreshTokenEntity token = new AdminRefreshTokenEntity();
        token.setId(id);
        token.setSubjectType(subjectType);
        token.setSubjectId(subjectId);
        return token;
    }
}
