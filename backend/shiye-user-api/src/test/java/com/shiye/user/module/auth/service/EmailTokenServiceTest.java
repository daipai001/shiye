package com.shiye.user.module.auth.service;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.security.Hashes;
import com.shiye.user.module.auth.domain.entity.EmailTokenEntity;
import com.shiye.user.module.auth.domain.entity.UserEntity;
import com.shiye.user.module.auth.mapper.EmailTokenMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EmailTokenServiceTest {

    @Mock
    private EmailTokenMapper tokenMapper;

    @Mock
    private MailService mailService;

    @InjectMocks
    private EmailTokenService service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "verifyExpireMinutes", 60L);
        ReflectionTestUtils.setField(service, "resetExpireMinutes", 30L);
    }

    private UserEntity user(long id, String email) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setEmail(email);
        return user;
    }

    @Test
    void skipsAllSendsWhenMailIsDisabled() {
        when(mailService.isEnabled()).thenReturn(false);

        service.sendVerification(user(1L, "user@example.com"));
        service.sendPasswordReset(user(1L, "user@example.com"));
        service.sendTeamInvite("invite@example.com", "Team", "CODE");

        verify(tokenMapper, never()).deleteExpired();
        verify(tokenMapper, never()).insert(any());
        verify(mailService, never()).sendVerification(anyString(), anyString());
        verify(mailService, never()).sendPasswordReset(anyString(), anyString());
        verify(mailService, never()).sendTeamInvite(anyString(), anyString(), anyString());
        verify(mailService, times(3)).isEnabled();
    }

    @Test
    void sendVerificationIssuesHashedTokenAndSendsMail() {
        when(mailService.isEnabled()).thenReturn(true);
        LocalDateTime before = LocalDateTime.now(ZoneOffset.UTC);

        service.sendVerification(user(7L, "verify@example.com"));

        LocalDateTime after = LocalDateTime.now(ZoneOffset.UTC);
        ArgumentCaptor<EmailTokenEntity> tokenCaptor =
                ArgumentCaptor.forClass(EmailTokenEntity.class);
        ArgumentCaptor<String> rawCaptor = ArgumentCaptor.forClass(String.class);
        verify(tokenMapper).deleteExpired();
        verify(tokenMapper).insert(tokenCaptor.capture());
        verify(mailService).sendVerification(eq("verify@example.com"), rawCaptor.capture());

        String raw = rawCaptor.getValue();
        EmailTokenEntity token = tokenCaptor.getValue();
        assertTrue(raw.matches("[A-Za-z0-9_-]{43}"));
        assertEquals(7L, token.getUserId());
        assertEquals(EmailTokenService.TYPE_VERIFY, token.getType());
        assertEquals(Hashes.sha256Hex(raw), token.getTokenHash());
        assertNotEquals(raw, token.getTokenHash());
        assertFalse(token.getExpiresAt().isBefore(before.plusMinutes(60)));
        assertFalse(token.getExpiresAt().isAfter(after.plusMinutes(60)));
        assertNull(token.getUsedAt());
    }

    @Test
    void sendVerificationClampsConfiguredExpiryToAtLeastFiveMinutes() {
        ReflectionTestUtils.setField(service, "verifyExpireMinutes", 1L);
        when(mailService.isEnabled()).thenReturn(true);
        LocalDateTime before = LocalDateTime.now(ZoneOffset.UTC);

        service.sendVerification(user(8L, "clamp@example.com"));

        LocalDateTime after = LocalDateTime.now(ZoneOffset.UTC);
        ArgumentCaptor<EmailTokenEntity> tokenCaptor =
                ArgumentCaptor.forClass(EmailTokenEntity.class);
        verify(tokenMapper).insert(tokenCaptor.capture());
        LocalDateTime expiresAt = tokenCaptor.getValue().getExpiresAt();
        assertFalse(expiresAt.isBefore(before.plusMinutes(5)));
        assertFalse(expiresAt.isAfter(after.plusMinutes(5)));
    }

    @Test
    void sendPasswordResetIssuesResetTokenAndSendsMail() {
        when(mailService.isEnabled()).thenReturn(true);
        LocalDateTime before = LocalDateTime.now(ZoneOffset.UTC);

        service.sendPasswordReset(user(9L, "reset@example.com"));

        LocalDateTime after = LocalDateTime.now(ZoneOffset.UTC);
        ArgumentCaptor<EmailTokenEntity> tokenCaptor =
                ArgumentCaptor.forClass(EmailTokenEntity.class);
        ArgumentCaptor<String> rawCaptor = ArgumentCaptor.forClass(String.class);
        verify(tokenMapper).deleteExpired();
        verify(tokenMapper).insert(tokenCaptor.capture());
        verify(mailService).sendPasswordReset(eq("reset@example.com"), rawCaptor.capture());

        String raw = rawCaptor.getValue();
        EmailTokenEntity token = tokenCaptor.getValue();
        assertEquals(9L, token.getUserId());
        assertEquals(EmailTokenService.TYPE_RESET, token.getType());
        assertEquals(Hashes.sha256Hex(raw), token.getTokenHash());
        assertEquals(43, raw.length());
        assertFalse(token.getExpiresAt().isBefore(before.plusMinutes(30)));
        assertFalse(token.getExpiresAt().isAfter(after.plusMinutes(30)));
    }

    @Test
    void sendTeamInviteDelegatesToMailServiceWhenEnabled() {
        when(mailService.isEnabled()).thenReturn(true);

        service.sendTeamInvite("invite@example.com", "Core Team", "ABC234");

        verify(mailService).sendTeamInvite("invite@example.com", "Core Team", "ABC234");
        verifyNoInteractions(tokenMapper);
    }

    @Test
    void consumeRejectsNullOrBlankTokens() {
        for (String raw : new String[] { null, "", "   " }) {
            BizException error = assertThrows(BizException.class,
                    () -> service.consume(raw, EmailTokenService.TYPE_VERIFY));
            assertEquals(ErrorCode.INVALID_AUTH_CODE, error.getErrorCode());
        }
        verifyNoInteractions(tokenMapper);
    }

    @Test
    void consumeRejectsMissingOrAlreadyUsedTokens() {
        when(tokenMapper.findActive(Hashes.sha256Hex("missing"), EmailTokenService.TYPE_VERIFY))
                .thenReturn(null);

        BizException missing = assertThrows(BizException.class,
                () -> service.consume("  missing  ", EmailTokenService.TYPE_VERIFY));

        assertEquals(ErrorCode.INVALID_AUTH_CODE, missing.getErrorCode());
        verify(tokenMapper, never()).markUsed(anyLong());

        EmailTokenEntity used = new EmailTokenEntity();
        used.setId(12L);
        used.setUserId(5L);
        when(tokenMapper.findActive(Hashes.sha256Hex("used"), EmailTokenService.TYPE_RESET))
                .thenReturn(used);
        when(tokenMapper.markUsed(12L)).thenReturn(0);

        BizException raced = assertThrows(BizException.class,
                () -> service.consume("used", EmailTokenService.TYPE_RESET));

        assertEquals(ErrorCode.INVALID_AUTH_CODE, raced.getErrorCode());
        verify(tokenMapper).markUsed(12L);
    }

    @Test
    void consumeMarksTokenUsedAndReturnsUserId() {
        EmailTokenEntity active = new EmailTokenEntity();
        active.setId(21L);
        active.setUserId(77L);
        active.setType(EmailTokenService.TYPE_VERIFY);
        when(tokenMapper.findActive(Hashes.sha256Hex("raw-token"),
                EmailTokenService.TYPE_VERIFY)).thenReturn(active);
        when(tokenMapper.markUsed(21L)).thenReturn(1);

        long userId = service.consume(" \nraw-token\t ", EmailTokenService.TYPE_VERIFY);

        assertEquals(77L, userId);
        verify(tokenMapper).findActive(Hashes.sha256Hex("raw-token"),
                EmailTokenService.TYPE_VERIFY);
        verify(tokenMapper).markUsed(21L);
    }
}
