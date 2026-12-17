package com.shiye.user.module.auth.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.security.Hashes;
import com.shiye.common.security.JwtTokenService;
import com.shiye.common.settings.SystemSettings;
import com.shiye.user.common.settings.RuntimeSystemSettingsService;
import com.shiye.user.module.auth.domain.dto.LoginRequest;
import com.shiye.user.module.auth.domain.dto.RegisterRequest;
import com.shiye.user.module.auth.domain.dto.UserPasswordUpdateRequest;
import com.shiye.user.module.auth.domain.dto.UserProfileUpdateRequest;
import com.shiye.user.module.auth.domain.entity.ExtensionAuthCodeEntity;
import com.shiye.user.module.auth.domain.entity.RefreshTokenEntity;
import com.shiye.user.module.auth.domain.entity.UserEntity;
import com.shiye.user.module.auth.domain.vo.ExtensionCodeResponse;
import com.shiye.user.module.auth.domain.vo.TokenResponse;
import com.shiye.user.module.auth.domain.vo.UserQuotaVO;
import com.shiye.user.module.auth.domain.vo.UserSummary;
import com.shiye.user.module.auth.mapper.ExtensionAuthCodeMapper;
import com.shiye.user.module.auth.mapper.RefreshTokenMapper;
import com.shiye.user.module.auth.mapper.UserMapper;
import com.shiye.user.module.auth.service.EmailTokenService;
import com.shiye.user.module.auth.service.MailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceImplTest {

    private final UserMapper userMapper = mock(UserMapper.class);
    private final RefreshTokenMapper refreshTokenMapper = mock(RefreshTokenMapper.class);
    private final ExtensionAuthCodeMapper extensionAuthCodeMapper = mock(ExtensionAuthCodeMapper.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final JwtTokenService jwtTokenService = mock(JwtTokenService.class);
    private final RuntimeSystemSettingsService systemSettingsService = mock(RuntimeSystemSettingsService.class);
    private final EmailTokenService emailTokenService = mock(EmailTokenService.class);
    private final MailService mailService = mock(MailService.class);
    private final AuthServiceImpl service = new AuthServiceImpl(
            userMapper, refreshTokenMapper, extensionAuthCodeMapper, passwordEncoder,
            jwtTokenService, systemSettingsService, emailTokenService, mailService);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "refreshExpireSeconds", 3600L);
        when(jwtTokenService.accessTtlSeconds()).thenReturn(7200L);
    }

    @Test
    void registerCreatesUserSendsVerificationAndIssuesTokens() {
        when(systemSettingsService.current()).thenReturn(settings(true, false, null));
        when(userMapper.findByEmail("new@example.com")).thenReturn(null);
        when(passwordEncoder.encode("Passw0rd!")).thenReturn("hash");
        doAnswer(invocation -> {
            UserEntity entity = invocation.getArgument(0);
            entity.setId(7L);
            return 1;
        }).when(userMapper).insert(any(UserEntity.class));
        UserEntity saved = user(7L, "new@example.com", "ACTIVE");
        saved.setDisplayName("new");
        saved.setMonthlyTokenQuota(200000L);
        saved.setMonthlyCostQuota(new BigDecimal("5.000000"));
        saved.setCreatedAt(LocalDateTime.of(2026, 12, 17, 9, 0));
        when(userMapper.findById(7L)).thenReturn(saved);
        when(jwtTokenService.issue(7L, "USER")).thenReturn("access");

        TokenResponse result = service.register(
                new RegisterRequest(" New@Example.com ", "Passw0rd!", "  ", null),
                null, null);

        assertEquals("access", result.accessToken());
        assertEquals(7200L, result.expiresIn());
        assertEquals("Bearer", result.tokenType());
        assertEquals("7", result.user().id());
        assertEquals("new@example.com", result.user().email());
        assertEquals("new", result.user().displayName());
        assertNotNull(result.refreshToken());
        ArgumentCaptor<UserEntity> inserted = ArgumentCaptor.forClass(UserEntity.class);
        verify(userMapper).insert(inserted.capture());
        assertEquals("new@example.com", inserted.getValue().getEmail());
        assertEquals("hash", inserted.getValue().getPasswordHash());
        assertEquals("new", inserted.getValue().getDisplayName());
        assertEquals("ACTIVE", inserted.getValue().getStatus());
        assertEquals(200000L, inserted.getValue().getMonthlyTokenQuota());
        assertEquals("NEW_USER", inserted.getValue().getQuotaSource());
        verify(emailTokenService).sendVerification(saved);
        ArgumentCaptor<RefreshTokenEntity> refresh = ArgumentCaptor.forClass(RefreshTokenEntity.class);
        verify(refreshTokenMapper).insert(refresh.capture());
        assertEquals("USER", refresh.getValue().getSubjectType());
        assertEquals(7L, refresh.getValue().getSubjectId());
        assertEquals(Hashes.sha256Hex(result.refreshToken()), refresh.getValue().getTokenHash());
        assertNull(refresh.getValue().getUserAgent());
        assertNull(refresh.getValue().getIp());
    }

    @Test
    void registerUsesExplicitDisplayNameInvitationAndIgnoresMailFailure() {
        when(systemSettingsService.current()).thenReturn(settings(true, true, "INV-1"));
        when(userMapper.findByEmail("a@example.com")).thenReturn(null);
        when(passwordEncoder.encode("Passw0rd!")).thenReturn("hash");
        doAnswer(invocation -> {
            UserEntity entity = invocation.getArgument(0);
            entity.setId(8L);
            return 1;
        }).when(userMapper).insert(any(UserEntity.class));
        UserEntity saved = user(8L, "a@example.com", "ACTIVE");
        saved.setDisplayName("张三");
        when(userMapper.findById(8L)).thenReturn(saved);
        when(jwtTokenService.issue(8L, "USER")).thenReturn("access");
        doThrow(new RuntimeException("smtp down")).when(emailTokenService).sendVerification(saved);

        TokenResponse result = service.register(
                new RegisterRequest("a@example.com", "Passw0rd!", " 张三 ", " INV-1 "),
                "user-agent", "127.0.0.1");

        assertEquals("张三", result.user().displayName());
        ArgumentCaptor<UserEntity> inserted = ArgumentCaptor.forClass(UserEntity.class);
        verify(userMapper).insert(inserted.capture());
        assertEquals("张三", inserted.getValue().getDisplayName());
    }

    @Test
    void registerRejectsClosedInvitationDuplicateAndPersistenceFailures() {
        when(systemSettingsService.current()).thenReturn(settings(false, false, null));
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BizException.class,
                () -> service.register(new RegisterRequest("a@example.com", "Passw0rd!", null, null),
                        "ua", "ip")).getErrorCode());

        when(systemSettingsService.current()).thenReturn(settings(true, true, ""));
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BizException.class,
                () -> service.register(new RegisterRequest("a@example.com", "Passw0rd!", null, "x"),
                        "ua", "ip")).getErrorCode());

        when(systemSettingsService.current()).thenReturn(settings(true, true, "INV-1"));
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(BizException.class,
                () -> service.register(new RegisterRequest("a@example.com", "Passw0rd!", null, "bad"),
                        "ua", "ip")).getErrorCode());

        when(systemSettingsService.current()).thenReturn(settings(true, false, null));
        when(userMapper.findByEmail("dup@example.com")).thenReturn(user(1L, "dup@example.com", "ACTIVE"));
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class,
                () -> service.register(new RegisterRequest("dup@example.com", "Passw0rd!", null, null),
                        "ua", "ip")).getErrorCode());

        when(userMapper.findByEmail("race@example.com")).thenReturn(null);
        when(passwordEncoder.encode("Passw0rd!")).thenReturn("hash");
        when(userMapper.insert(any(UserEntity.class))).thenThrow(new DuplicateKeyException("dup"));
        assertEquals(ErrorCode.CONFLICT, assertThrows(BizException.class,
                () -> service.register(new RegisterRequest("race@example.com", "Passw0rd!", null, null),
                        "ua", "ip")).getErrorCode());

        doReturn(1).when(userMapper).insert(any(UserEntity.class));
        when(userMapper.findById(any())).thenReturn(null);
        assertEquals(ErrorCode.INTERNAL_ERROR, assertThrows(BizException.class,
                () -> service.register(new RegisterRequest("none@example.com", "Passw0rd!", null, null),
                        "ua", "ip")).getErrorCode());
    }

    @Test
    void loginValidatesCredentialsStatusAndIssuesTokens() {
        when(userMapper.findByEmail("a@example.com")).thenReturn(null);
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class,
                () -> service.login(new LoginRequest("a@example.com", "x"), "ua", "ip")).getErrorCode());

        UserEntity disabled = user(2L, "b@example.com", "DISABLED");
        when(userMapper.findByEmail("b@example.com")).thenReturn(disabled);
        when(passwordEncoder.matches("x", "hash")).thenReturn(true);
        assertEquals(ErrorCode.USER_DISABLED, assertThrows(BizException.class,
                () -> service.login(new LoginRequest("B@Example.com", "x"), "ua", "ip")).getErrorCode());

        UserEntity active = user(9L, "c@example.com", "ACTIVE");
        when(userMapper.findByEmail("c@example.com")).thenReturn(active);
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class,
                () -> service.login(new LoginRequest("c@example.com", "wrong"), "ua", "ip")).getErrorCode());

        when(passwordEncoder.matches("right", "hash")).thenReturn(true);
        when(jwtTokenService.issue(9L, "USER")).thenReturn("access");
        String longAgent = "agent-" + "x".repeat(600);
        String longIp = "ip-" + "y".repeat(60);

        TokenResponse result = service.login(new LoginRequest(" C@Example.com ", "right"),
                longAgent, longIp);

        assertEquals("access", result.accessToken());
        assertEquals("9", result.user().id());
        verify(userMapper).updateLastLogin(9L);
        ArgumentCaptor<RefreshTokenEntity> refresh = ArgumentCaptor.forClass(RefreshTokenEntity.class);
        verify(refreshTokenMapper).insert(refresh.capture());
        assertEquals(512, refresh.getValue().getUserAgent().length());
        assertEquals(45, refresh.getValue().getIp().length());
    }

    @Test
    void refreshRotatesAndRejectsInvalidTokens() {
        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("r1")))
                .thenReturn(refreshToken(10L, "USER", 9L));
        UserEntity active = user(9L, "c@example.com", "ACTIVE");
        when(userMapper.findById(9L)).thenReturn(active);
        when(refreshTokenMapper.revoke(10L, null)).thenReturn(1);
        when(jwtTokenService.issue(9L, "USER")).thenReturn("access2");

        TokenResponse result = service.refresh("r1", "ua", "ip");

        assertEquals("access2", result.accessToken());
        assertEquals("9", result.user().id());
        verify(refreshTokenMapper).revoke(10L, null);

        assertEquals(ErrorCode.REFRESH_REVOKED, assertThrows(BizException.class,
                () -> service.refresh(" ", "ua", "ip")).getErrorCode());

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("none"))).thenReturn(null);
        assertEquals(ErrorCode.REFRESH_REVOKED, assertThrows(BizException.class,
                () -> service.refresh("none", "ua", "ip")).getErrorCode());

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("admin")))
                .thenReturn(refreshToken(11L, "ADMIN", 1L));
        assertEquals(ErrorCode.REFRESH_REVOKED, assertThrows(BizException.class,
                () -> service.refresh("admin", "ua", "ip")).getErrorCode());

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("gone")))
                .thenReturn(refreshToken(12L, "USER", 99L));
        when(userMapper.findById(99L)).thenReturn(null);
        assertEquals(ErrorCode.REFRESH_REVOKED, assertThrows(BizException.class,
                () -> service.refresh("gone", "ua", "ip")).getErrorCode());

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("disabled")))
                .thenReturn(refreshToken(13L, "USER", 2L));
        when(userMapper.findById(2L)).thenReturn(user(2L, "b@example.com", "DISABLED"));
        assertEquals(ErrorCode.USER_DISABLED, assertThrows(BizException.class,
                () -> service.refresh("disabled", "ua", "ip")).getErrorCode());

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("race")))
                .thenReturn(refreshToken(14L, "USER", 9L));
        when(userMapper.findById(9L)).thenReturn(active);
        when(refreshTokenMapper.revoke(14L, null)).thenReturn(0);
        assertEquals(ErrorCode.REFRESH_REVOKED, assertThrows(BizException.class,
                () -> service.refresh("race", "ua", "ip")).getErrorCode());
    }

    @Test
    void logoutRevokesMatchingTokenOrAllTokens() {
        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("r1")))
                .thenReturn(refreshToken(10L, "USER", 9L));
        service.logout(9L, "r1");
        verify(refreshTokenMapper).revoke(10L, null);

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("other")))
                .thenReturn(refreshToken(11L, "USER", 8L));
        service.logout(9L, "other");
        verify(refreshTokenMapper, never()).revoke(11L, null);

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("admin")))
                .thenReturn(refreshToken(12L, "ADMIN", 9L));
        service.logout(9L, "admin");
        verify(refreshTokenMapper, never()).revoke(12L, null);

        when(refreshTokenMapper.findActiveByHash(Hashes.sha256Hex("missing"))).thenReturn(null);
        service.logout(9L, "missing");
        service.logout(9L, null);
        service.logout(9L, " ");
        verify(refreshTokenMapper, org.mockito.Mockito.times(2)).revokeAllForSubject("USER", 9L);
    }

    @Test
    void issueExtensionCodeValidatesUserAndStoresHashedCode() {
        when(userMapper.findById(9L)).thenReturn(null);
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class,
                () -> service.issueExtensionCode(9L)).getErrorCode());

        when(userMapper.findById(9L)).thenReturn(user(9L, "c@example.com", "DISABLED"));
        assertEquals(ErrorCode.USER_DISABLED, assertThrows(BizException.class,
                () -> service.issueExtensionCode(9L)).getErrorCode());

        when(userMapper.findById(9L)).thenReturn(user(9L, "c@example.com", "ACTIVE"));
        ExtensionCodeResponse response = service.issueExtensionCode(9L);

        assertTrue(response.code().startsWith("SHIYE-"));
        assertEquals(14, response.code().length());
        assertEquals(300L, response.expiresIn());
        ArgumentCaptor<ExtensionAuthCodeEntity> saved = ArgumentCaptor.forClass(ExtensionAuthCodeEntity.class);
        verify(extensionAuthCodeMapper).insert(saved.capture());
        assertEquals(9L, saved.getValue().getUserId());
        assertEquals(Hashes.sha256Hex(response.code()), saved.getValue().getCodeHash());
        assertTrue(saved.getValue().getExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC)));
    }

    @Test
    void exchangeExtensionCodeValidatesAndIssuesTokensWithClientInfo() {
        String hash = Hashes.sha256Hex("SHIYE-ABCD");
        when(extensionAuthCodeMapper.findActiveByHash(hash)).thenReturn(null);
        assertEquals(ErrorCode.INVALID_AUTH_CODE, assertThrows(BizException.class,
                () -> service.exchangeExtensionCode(" shiye-abcd ", null, "ua", "ip")).getErrorCode());

        ExtensionAuthCodeEntity code = new ExtensionAuthCodeEntity();
        code.setId(5L);
        code.setUserId(9L);
        when(extensionAuthCodeMapper.findActiveByHash(hash)).thenReturn(code);
        when(extensionAuthCodeMapper.markUsed(5L)).thenReturn(0);
        assertEquals(ErrorCode.INVALID_AUTH_CODE, assertThrows(BizException.class,
                () -> service.exchangeExtensionCode("SHIYE-ABCD", null, "ua", "ip")).getErrorCode());

        when(extensionAuthCodeMapper.markUsed(5L)).thenReturn(1);
        when(userMapper.findById(9L)).thenReturn(null);
        assertEquals(ErrorCode.INVALID_AUTH_CODE, assertThrows(BizException.class,
                () -> service.exchangeExtensionCode("SHIYE-ABCD", null, "ua", "ip")).getErrorCode());

        when(userMapper.findById(9L)).thenReturn(user(9L, "c@example.com", "DISABLED"));
        assertEquals(ErrorCode.USER_DISABLED, assertThrows(BizException.class,
                () -> service.exchangeExtensionCode("SHIYE-ABCD", null, "ua", "ip")).getErrorCode());

        UserEntity active = user(9L, "c@example.com", "ACTIVE");
        when(userMapper.findById(9L)).thenReturn(active);
        when(jwtTokenService.issue(9L, "USER")).thenReturn("access");

        TokenResponse withClient = service.exchangeExtensionCode("SHIYE-ABCD", "Chrome", "ua", "ip");
        assertEquals("access", withClient.accessToken());
        ArgumentCaptor<RefreshTokenEntity> refresh = ArgumentCaptor.forClass(RefreshTokenEntity.class);
        verify(refreshTokenMapper).insert(refresh.capture());
        assertEquals("Chrome / ua", refresh.getValue().getUserAgent());

        service.exchangeExtensionCode("SHIYE-ABCD", "  ", "ua", "ip");
        verify(refreshTokenMapper, org.mockito.Mockito.times(2)).insert(refresh.capture());
        assertEquals("ua", refresh.getValue().getUserAgent());
    }

    @Test
    void meFindByEmailAndQuotaValidateActiveUser() {
        when(userMapper.findById(9L)).thenReturn(null);
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class, () -> service.me(9L)).getErrorCode());

        when(userMapper.findById(9L)).thenReturn(user(9L, "c@example.com", "DISABLED"));
        assertEquals(ErrorCode.USER_DISABLED, assertThrows(BizException.class, () -> service.me(9L)).getErrorCode());

        UserEntity active = user(9L, "c@example.com", "ACTIVE");
        active.setEmailVerifiedAt(LocalDateTime.of(2026, 12, 17, 0, 0));
        when(userMapper.findById(9L)).thenReturn(active);
        UserSummary me = service.me(9L);
        assertEquals("9", me.id());
        assertTrue(me.emailVerified());

        when(userMapper.findByEmail("missing@example.com")).thenReturn(null);
        assertNull(service.findByEmail("missing@example.com"));
        when(userMapper.findByEmail("c@example.com")).thenReturn(active);
        assertEquals("9", service.findByEmail(" C@Example.com ").id());

        UserQuotaVO quota = service.quota(9L);
        assertEquals(0L, quota.monthlyTokenQuota());
        assertEquals(BigDecimal.ZERO, quota.monthlyCostQuota());

        active.setMonthlyTokenQuota(1000L);
        active.setMonthlyCostQuota(new BigDecimal("2.50"));
        UserQuotaVO configured = service.quota(9L);
        assertEquals(1000L, configured.monthlyTokenQuota());
        assertEquals(2.50, configured.monthlyCostQuota().doubleValue());
    }

    @Test
    void updateProfileKeepsFallbacksAndRejectsEmptyName() {
        UserEntity active = user(9L, "c@example.com", "ACTIVE");
        active.setDisplayName("Old");
        active.setAvatarUrl("old.png");
        when(userMapper.findById(9L)).thenReturn(active);

        UserSummary unchanged = service.updateProfile(9L, new UserProfileUpdateRequest(null, null));
        assertEquals("Old", unchanged.displayName());
        assertEquals("old.png", unchanged.avatarUrl());
        verify(userMapper).updateProfile(9L, "Old", "old.png");

        assertEquals(ErrorCode.VALIDATION_ERROR, assertThrows(BizException.class,
                () -> service.updateProfile(9L, new UserProfileUpdateRequest("  ", null))).getErrorCode());

        UserSummary updated = service.updateProfile(9L,
                new UserProfileUpdateRequest(" New ", "   "));
        assertEquals("New", updated.displayName());
        assertNull(updated.avatarUrl());
        verify(userMapper).updateProfile(9L, "New", null);
    }

    @Test
    void passwordChangeVerifyResetAndDeleteFlows() {
        UserEntity active = user(9L, "c@example.com", "ACTIVE");
        when(userMapper.findById(9L)).thenReturn(active);
        when(passwordEncoder.matches("old", "hash")).thenReturn(false);
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class,
                () -> service.changePassword(9L, new UserPasswordUpdateRequest("old", "newPass1"))).getErrorCode());

        when(passwordEncoder.matches("old", "hash")).thenReturn(true);
        when(passwordEncoder.matches("same", "hash")).thenReturn(true);
        assertEquals(ErrorCode.VALIDATION_ERROR, assertThrows(BizException.class,
                () -> service.changePassword(9L, new UserPasswordUpdateRequest("old", "same"))).getErrorCode());

        when(passwordEncoder.matches("newPass1", "hash")).thenReturn(false);
        when(passwordEncoder.encode("newPass1")).thenReturn("new-hash");
        service.changePassword(9L, new UserPasswordUpdateRequest("old", "newPass1"));
        verify(userMapper).updatePassword(9L, "new-hash");
        verify(refreshTokenMapper).revokeAllForSubject("USER", 9L);

        when(passwordEncoder.matches("bad", "hash")).thenReturn(false);
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class,
                () -> service.verifyPassword(9L, "bad")).getErrorCode());
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class,
                () -> service.verifyPassword(9L, null)).getErrorCode());
        when(passwordEncoder.matches("right", "hash")).thenReturn(true);
        service.verifyPassword(9L, "right");

        service.deleteUser(9L);
        verify(userMapper).deleteById(9L);
        verify(refreshTokenMapper, org.mockito.Mockito.times(2)).revokeAllForSubject("USER", 9L);
    }

    @Test
    void emailVerificationFlows() {
        when(mailService.isEnabled()).thenReturn(false);
        assertEquals(ErrorCode.MAIL_UNAVAILABLE, assertThrows(BizException.class,
                () -> service.requestEmailVerification(9L)).getErrorCode());

        when(mailService.isEnabled()).thenReturn(true);
        when(userMapper.findById(9L)).thenReturn(null);
        assertEquals(ErrorCode.UNAUTHORIZED, assertThrows(BizException.class,
                () -> service.requestEmailVerification(9L)).getErrorCode());

        UserEntity verified = user(9L, "c@example.com", "ACTIVE");
        verified.setEmailVerifiedAt(LocalDateTime.of(2026, 12, 17, 0, 0));
        when(userMapper.findById(9L)).thenReturn(verified);
        service.requestEmailVerification(9L);
        verify(emailTokenService, never()).sendVerification(verified);

        UserEntity unverified = user(9L, "c@example.com", "ACTIVE");
        when(userMapper.findById(9L)).thenReturn(unverified);
        service.requestEmailVerification(9L);
        verify(emailTokenService).sendVerification(unverified);

        doThrow(new RuntimeException("smtp down")).when(emailTokenService).sendVerification(unverified);
        assertEquals(ErrorCode.MAIL_UNAVAILABLE, assertThrows(BizException.class,
                () -> service.requestEmailVerification(9L)).getErrorCode());

        when(emailTokenService.consume("token", EmailTokenService.TYPE_VERIFY)).thenReturn(9L);
        UserEntity toVerify = user(9L, "c@example.com", "ACTIVE");
        toVerify.setEmailVerifiedAt(LocalDateTime.of(2026, 12, 17, 0, 0));
        when(userMapper.findById(9L)).thenReturn(toVerify);
        assertTrue(service.verifyEmail("token").emailVerified());
        verify(userMapper).markEmailVerified(9L);
    }

    @Test
    void passwordResetFlows() {
        when(mailService.isEnabled()).thenReturn(false);
        assertEquals(ErrorCode.MAIL_UNAVAILABLE, assertThrows(BizException.class,
                () -> service.requestPasswordReset("c@example.com")).getErrorCode());

        when(mailService.isEnabled()).thenReturn(true);
        service.requestPasswordReset(null);
        service.requestPasswordReset(" ");

        when(userMapper.findByEmail("missing@example.com")).thenReturn(null);
        service.requestPasswordReset("missing@example.com");

        when(userMapper.findByEmail("disabled@example.com"))
                .thenReturn(user(2L, "disabled@example.com", "DISABLED"));
        service.requestPasswordReset("disabled@example.com");

        UserEntity active = user(9L, "c@example.com", "ACTIVE");
        when(userMapper.findByEmail("c@example.com")).thenReturn(active);
        service.requestPasswordReset(" C@Example.com ");
        verify(emailTokenService).sendPasswordReset(active);

        doThrow(new RuntimeException("smtp down")).when(emailTokenService).sendPasswordReset(active);
        assertEquals(ErrorCode.MAIL_UNAVAILABLE, assertThrows(BizException.class,
                () -> service.requestPasswordReset("c@example.com")).getErrorCode());

        when(emailTokenService.consume("reset-token", EmailTokenService.TYPE_RESET)).thenReturn(9L);
        when(userMapper.findById(9L)).thenReturn(user(9L, "c@example.com", "DISABLED"));
        assertEquals(ErrorCode.INVALID_AUTH_CODE, assertThrows(BizException.class,
                () -> service.resetPassword("reset-token", "NewPass1")).getErrorCode());

        when(userMapper.findById(9L)).thenReturn(active);
        when(passwordEncoder.encode("NewPass1")).thenReturn("reset-hash");
        service.resetPassword("reset-token", "NewPass1");
        verify(userMapper).updatePassword(9L, "reset-hash");
        verify(refreshTokenMapper).revokeAllForSubject("USER", 9L);
    }

    private static SystemSettings settings(boolean registrationEnabled, boolean invitationRequired,
            String invitationCode) {
        return new SystemSettings(
                registrationEnabled, 200000L, new BigDecimal("5.000000"),
                2000000L, new BigDecimal("20.00"), 0.8, 10, 0L,
                700, 100, 8, true, true, true,
                invitationRequired, invitationCode, false, "");
    }

    private static UserEntity user(long id, String email, String status) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setEmail(email);
        user.setPasswordHash("hash");
        user.setDisplayName("用户" + id);
        user.setStatus(status);
        user.setCreatedAt(LocalDateTime.of(2026, 12, 17, 9, 0));
        return user;
    }

    private static RefreshTokenEntity refreshToken(long id, String subjectType, long subjectId) {
        RefreshTokenEntity token = new RefreshTokenEntity();
        token.setId(id);
        token.setSubjectType(subjectType);
        token.setSubjectId(subjectId);
        return token;
    }
}
