package com.shiye.user.module.team.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.common.security.Hashes;
import com.shiye.user.module.auth.domain.vo.UserSummary;
import com.shiye.user.module.auth.service.AuthService;
import com.shiye.user.module.auth.service.EmailTokenService;
import com.shiye.user.module.team.domain.dto.TeamCreateRequest;
import com.shiye.user.module.team.domain.dto.TeamInviteCreateRequest;
import com.shiye.user.module.team.domain.dto.TeamJoinRequest;
import com.shiye.user.module.team.domain.dto.TeamMemberAddRequest;
import com.shiye.user.module.team.domain.dto.TeamMemberUpdateRequest;
import com.shiye.user.module.team.domain.dto.TeamUpdateRequest;
import com.shiye.user.module.team.domain.entity.TeamEntity;
import com.shiye.user.module.team.domain.entity.TeamInviteEntity;
import com.shiye.user.module.team.domain.entity.TeamMemberEntity;
import com.shiye.user.module.team.domain.vo.TeamDetailVO;
import com.shiye.user.module.team.domain.vo.TeamInviteVO;
import com.shiye.user.module.team.domain.vo.TeamMemberVO;
import com.shiye.user.module.team.domain.vo.TeamQuota;
import com.shiye.user.module.team.domain.vo.TeamVO;
import com.shiye.user.module.team.mapper.TeamAuditLogMapper;
import com.shiye.user.module.team.mapper.TeamInviteMapper;
import com.shiye.user.module.team.mapper.TeamMapper;
import com.shiye.user.module.team.mapper.TeamMemberMapper;
import com.shiye.user.module.team.service.TeamAuditService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TeamServiceImplBranchesTest {

    private final TeamMapper teamMapper = mock(TeamMapper.class);
    private final TeamMemberMapper memberMapper = mock(TeamMemberMapper.class);
    private final TeamInviteMapper inviteMapper = mock(TeamInviteMapper.class);
    private final TeamAuditLogMapper auditLogMapper = mock(TeamAuditLogMapper.class);
    private final AuthService authService = mock(AuthService.class);
    private final EmailTokenService emailTokenService = mock(EmailTokenService.class);
    private final TeamAuditService auditService = mock(TeamAuditService.class);
    private final TeamServiceImpl service = new TeamServiceImpl(
            teamMapper, memberMapper, inviteMapper, auditLogMapper,
            authService, emailTokenService, auditService);

    private TeamEntity team(long id, long ownerUserId, String status) {
        TeamEntity team = new TeamEntity();
        team.setId(id);
        team.setName("团队");
        team.setOwnerUserId(ownerUserId);
        team.setStatus(status);
        team.setMonthlyTokenQuota(1000L);
        team.setMonthlyCostQuota(new BigDecimal("10.00"));
        team.setMemberCount(2L);
        return team;
    }

    private TeamMemberEntity member(long userId, String role) {
        TeamMemberEntity member = new TeamMemberEntity();
        member.setTeamId(1L);
        member.setUserId(userId);
        member.setRole(role);
        member.setStatus("ACTIVE");
        member.setEmail("user" + userId + "@example.com");
        member.setDisplayName("User " + userId);
        return member;
    }

    private UserSummary user(String id, String status) {
        return new UserSummary(id, "new@example.com", "New User", null, status, true, null);
    }

    private void stubTeamMember(long userId, String role) {
        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "ACTIVE"));
        when(memberMapper.findActive(1L, userId)).thenReturn(member(userId, role));
    }

    @Test
    void mapsMyTeamsAndHelpers() {
        TeamEntity first = team(1L, 10L, "ACTIVE");
        first.setMyRole("OWNER");
        TeamEntity second = team(2L, 20L, "ACTIVE");
        second.setMyRole("MEMBER");
        when(teamMapper.findByUser(10L)).thenReturn(List.of(first, second));

        List<TeamVO> teams = service.myTeams(10L);
        Set<Long> ids = service.teamIdsForUser(10L);

        assertEquals(2, teams.size());
        assertEquals("1", teams.get(0).id());
        assertEquals("OWNER", teams.get(0).myRole());
        assertEquals(2L, teams.get(0).memberCount());
        assertEquals(Set.of(1L, 2L), ids);

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "OWNER"));
        assertTrue(service.isMember(10L, 1L));
        assertFalse(service.isMember(11L, 1L));

        when(teamMapper.countActiveOwnedByUser(10L)).thenReturn(1L);
        when(teamMapper.countActiveOwnedByUser(11L)).thenReturn(0L);
        assertTrue(service.ownsAnyTeam(10L));
        assertFalse(service.ownsAnyTeam(11L));

        service.removeAllMemberships(10L);
        verify(inviteMapper).deleteByInviter(10L);
        verify(auditLogMapper).deleteByOperator(10L);
        verify(memberMapper).deleteByUser(10L);

        when(memberMapper.countActive(1L)).thenReturn(3L);
        assertEquals(3L, service.countMembers(1L));
    }

    @Test
    void quotaReturnsConfiguredOrFallbackValues() {
        TeamEntity configured = team(1L, 10L, "ACTIVE");
        configured.setMonthlyTokenQuota(5000L);
        configured.setMonthlyCostQuota(new BigDecimal("12.50"));
        when(teamMapper.findById(1L)).thenReturn(configured);
        TeamQuota quota = service.quota(1L);
        assertEquals(5000L, quota.tokenQuota());
        assertEquals(new BigDecimal("12.50"), quota.costQuota());

        TeamEntity empty = team(2L, 10L, "ACTIVE");
        empty.setMonthlyTokenQuota(null);
        empty.setMonthlyCostQuota(null);
        when(teamMapper.findById(2L)).thenReturn(empty);
        TeamQuota defaults = service.quota(2L);
        assertEquals(0L, defaults.tokenQuota());
        assertEquals(BigDecimal.ZERO, defaults.costQuota());

        BizException missing = assertThrows(BizException.class, () -> service.quota(404L));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());
    }

    @Test
    void createInsertsOwnerAuditsAndReturnsDetail() {
        AtomicReference<TeamEntity> saved = new AtomicReference<>();
        doAnswer(invocation -> {
            TeamEntity entity = invocation.getArgument(0);
            entity.setId(5L);
            saved.set(entity);
            return 1;
        }).when(teamMapper).insert(any(TeamEntity.class));
        when(teamMapper.findById(5L)).thenAnswer(invocation -> saved.get());
        TeamMemberEntity owner = member(10L, "OWNER");
        owner.setTeamId(5L);
        when(memberMapper.findActive(5L, 10L)).thenReturn(owner);
        when(memberMapper.findByTeam(5L)).thenReturn(List.of(owner));

        TeamDetailVO detail = service.create(10L, new TeamCreateRequest("  Team A  "));

        assertEquals("5", detail.id());
        assertEquals("Team A", detail.name());
        assertEquals("OWNER", detail.myRole());
        assertEquals(1, detail.members().size());
        ArgumentCaptor<TeamEntity> teamCaptor = ArgumentCaptor.forClass(TeamEntity.class);
        verify(teamMapper).insert(teamCaptor.capture());
        assertEquals("Team A", teamCaptor.getValue().getName());
        assertEquals(10L, teamCaptor.getValue().getOwnerUserId());
        assertEquals("ACTIVE", teamCaptor.getValue().getStatus());
        assertEquals(1_000_000L, teamCaptor.getValue().getMonthlyTokenQuota());
        assertEquals(0, teamCaptor.getValue().getMonthlyCostQuota()
                .compareTo(new BigDecimal("20")));
        ArgumentCaptor<TeamMemberEntity> memberCaptor =
                ArgumentCaptor.forClass(TeamMemberEntity.class);
        verify(memberMapper).insert(memberCaptor.capture());
        assertEquals(5L, memberCaptor.getValue().getTeamId());
        assertEquals(10L, memberCaptor.getValue().getUserId());
        assertEquals("OWNER", memberCaptor.getValue().getRole());
        verify(auditService).record(eq(5L), eq(10L), eq("TEAM_CREATE"), eq("TEAM"),
                eq(5L), any());
    }

    @Test
    void detailAndMembersValidateMembershipAndMapMembers() {
        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "ACTIVE"));
        when(memberMapper.findActive(1L, 10L)).thenReturn(null);

        BizException forbidden = assertThrows(BizException.class, () -> service.detail(10L, 1L));
        assertEquals(ErrorCode.FORBIDDEN, forbidden.getErrorCode());
        assertThrows(BizException.class, () -> service.members(10L, 1L));

        when(teamMapper.findById(404L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class, () -> service.detail(10L, 404L));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(teamMapper.findById(2L)).thenReturn(team(2L, 10L, "DISABLED"));
        BizException disabled = assertThrows(BizException.class, () -> service.detail(10L, 2L));
        assertEquals(ErrorCode.NOT_FOUND, disabled.getErrorCode());

        stubTeamMember(10L, "ADMIN");
        when(memberMapper.findByTeam(1L))
                .thenReturn(List.of(member(10L, "ADMIN"), member(11L, "MEMBER")));

        TeamDetailVO detail = service.detail(10L, 1L);
        List<TeamMemberVO> members = service.members(10L, 1L);

        assertEquals("ADMIN", detail.myRole());
        assertEquals(2, detail.members().size());
        assertEquals("user11@example.com", members.get(1).email());
        assertEquals("User 11", members.get(1).displayName());
    }

    @Test
    void updateRequiresOwnerAndHandlesMissingUpdatedRow() {
        TeamEntity active = team(1L, 10L, "ACTIVE");
        when(teamMapper.findById(1L)).thenReturn(active);
        when(memberMapper.findActive(1L, 11L)).thenReturn(member(11L, "ADMIN"));
        BizException forbidden = assertThrows(BizException.class,
                () -> service.update(11L, 1L,
                        new TeamUpdateRequest("New", 1000L, BigDecimal.ONE)));
        assertEquals(ErrorCode.FORBIDDEN, forbidden.getErrorCode());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "OWNER"));
        TeamUpdateRequest request = new TeamUpdateRequest("  Updated  ", 5000L,
                new BigDecimal("15.00"));
        TeamEntity updated = team(1L, 10L, "ACTIVE");
        updated.setName("Updated");
        updated.setMonthlyTokenQuota(5000L);
        updated.setMonthlyCostQuota(new BigDecimal("15.00"));
        when(teamMapper.findById(1L)).thenReturn(active, updated);

        TeamVO result = service.update(10L, 1L, request);

        assertEquals("Updated", result.name());
        assertEquals("OWNER", result.myRole());
        verify(teamMapper).update(1L, "Updated", 5000L, new BigDecimal("15.00"));
        verify(auditService).record(eq(1L), eq(10L), eq("TEAM_UPDATE"), eq("TEAM"),
                eq(1L), any());

        when(teamMapper.findById(1L)).thenReturn(active, (TeamEntity) null);
        BizException missing = assertThrows(BizException.class,
                () -> service.update(10L, 1L, request));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());
    }

    @Test
    void addMemberValidatesRoleUserStatusDuplicateAndSuccess() {
        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "ACTIVE"));
        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "ADMIN"));

        BizException adminRole = assertThrows(BizException.class,
                () -> service.addMember(10L, 1L,
                        new TeamMemberAddRequest("new@example.com", "ADMIN")));
        assertEquals(ErrorCode.FORBIDDEN, adminRole.getErrorCode());

        BizException invalidRole = assertThrows(BizException.class,
                () -> service.addMember(10L, 1L,
                        new TeamMemberAddRequest("new@example.com", "OWNER")));
        assertEquals(ErrorCode.VALIDATION_ERROR, invalidRole.getErrorCode());

        BizException nullRole = assertThrows(BizException.class,
                () -> service.addMember(10L, 1L,
                        new TeamMemberAddRequest("new@example.com", null)));
        assertEquals(ErrorCode.VALIDATION_ERROR, nullRole.getErrorCode());
        verify(authService, never()).findByEmail(anyString());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "OWNER"));
        when(authService.findByEmail("missing@example.com")).thenReturn(null);
        BizException userMissing = assertThrows(BizException.class,
                () -> service.addMember(10L, 1L,
                        new TeamMemberAddRequest("missing@example.com", "MEMBER")));
        assertEquals(ErrorCode.NOT_FOUND, userMissing.getErrorCode());

        when(authService.findByEmail("disabled@example.com"))
                .thenReturn(user("11", "DISABLED"));
        BizException disabled = assertThrows(BizException.class,
                () -> service.addMember(10L, 1L,
                        new TeamMemberAddRequest("disabled@example.com", "MEMBER")));
        assertEquals(ErrorCode.VALIDATION_ERROR, disabled.getErrorCode());

        when(authService.findByEmail("existing@example.com"))
                .thenReturn(user("11", "ACTIVE"));
        when(memberMapper.findActive(1L, 11L)).thenReturn(member(11L, "MEMBER"));
        BizException duplicate = assertThrows(BizException.class,
                () -> service.addMember(10L, 1L,
                        new TeamMemberAddRequest("existing@example.com", "MEMBER")));
        assertEquals(ErrorCode.CONFLICT, duplicate.getErrorCode());

        when(authService.findByEmail("ghost@example.com"))
                .thenReturn(user("12", "ACTIVE"));
        BizException internal = assertThrows(BizException.class,
                () -> service.addMember(10L, 1L,
                        new TeamMemberAddRequest("ghost@example.com", "MEMBER")));
        assertEquals(ErrorCode.INTERNAL_ERROR, internal.getErrorCode());

        when(authService.findByEmail("new@example.com"))
                .thenReturn(user("13", "ACTIVE"));
        TeamMemberEntity saved = member(13L, "ADMIN");
        when(memberMapper.findActive(1L, 13L)).thenReturn(null, saved);
        TeamMemberVO added = service.addMember(10L, 1L,
                new TeamMemberAddRequest("new@example.com", " admin "));

        assertEquals("13", added.userId());
        assertEquals("ADMIN", added.role());
        ArgumentCaptor<TeamMemberEntity> captor =
                ArgumentCaptor.forClass(TeamMemberEntity.class);
        verify(memberMapper, times(2)).insert(captor.capture());
        TeamMemberEntity inserted = captor.getAllValues().get(1);
        assertEquals(1L, inserted.getTeamId());
        assertEquals(13L, inserted.getUserId());
        assertEquals("ADMIN", inserted.getRole());
        assertEquals("ACTIVE", inserted.getStatus());
        verify(auditService).record(eq(1L), eq(10L), eq("MEMBER_ADD"), eq("USER"),
                eq(13L), any());
    }

    @Test
    void createInviteValidatesRoleAndSwallowsMailFailure() {
        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "ACTIVE"));
        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "ADMIN"));

        BizException adminInvite = assertThrows(BizException.class,
                () -> service.createInvite(10L, 1L,
                        new TeamInviteCreateRequest("ADMIN", null)));
        assertEquals(ErrorCode.FORBIDDEN, adminInvite.getErrorCode());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "OWNER"));
        BizException invalidRole = assertThrows(BizException.class,
                () -> service.createInvite(10L, 1L,
                        new TeamInviteCreateRequest("OWNER", null)));
        assertEquals(ErrorCode.VALIDATION_ERROR, invalidRole.getErrorCode());

        doAnswer(invocation -> {
            TeamInviteEntity invite = invocation.getArgument(0);
            invite.setId(77L);
            return 1;
        }).when(inviteMapper).insert(any(TeamInviteEntity.class));
        doThrow(new RuntimeException("mail down")).when(emailTokenService)
                .sendTeamInvite(eq("invitee@example.com"), eq("团队"), anyString());

        TeamInviteVO invite = service.createInvite(10L, 1L,
                new TeamInviteCreateRequest("admin", " invitee@example.com "));

        assertEquals("ADMIN", invite.role());
        assertNotNull(invite.code());
        assertTrue(invite.expiresAt().isAfter(
                LocalDateTime.now(ZoneOffset.UTC).plusDays(6)));
        ArgumentCaptor<TeamInviteEntity> captor =
                ArgumentCaptor.forClass(TeamInviteEntity.class);
        verify(inviteMapper, times(1)).insert(captor.capture());
        TeamInviteEntity stored = captor.getValue();
        assertEquals(1L, stored.getTeamId());
        assertEquals(10L, stored.getInviterUserId());
        assertEquals("ADMIN", stored.getRole());
        assertEquals(64, stored.getTokenHash().length());
        ArgumentCaptor<String> codeCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailTokenService).sendTeamInvite(eq("invitee@example.com"), eq("团队"),
                codeCaptor.capture());
        assertEquals(Hashes.sha256Hex(codeCaptor.getValue()), stored.getTokenHash());
        verify(auditService).record(eq(1L), eq(10L), eq("MEMBER_INVITE"), eq("INVITE"),
                eq(77L), any());

        TeamInviteVO plain = service.createInvite(10L, 1L,
                new TeamInviteCreateRequest("member", "   "));
        assertEquals("MEMBER", plain.role());
        assertNotEquals(plain.code(), invite.code());
        verify(emailTokenService, times(1)).sendTeamInvite(anyString(), anyString(),
                anyString());
    }

    @Test
    void joinValidatesInviteTeamMembershipAndMarkUsed() {
        String code = "ABC123";
        String hash = Hashes.sha256Hex(code);
        when(inviteMapper.findActiveByHash(hash)).thenReturn(null);
        BizException invalid = assertThrows(BizException.class,
                () -> service.join(11L, new TeamJoinRequest("  abc123 ")));
        assertEquals(ErrorCode.INVALID_AUTH_CODE, invalid.getErrorCode());

        TeamInviteEntity invite = new TeamInviteEntity();
        invite.setId(77L);
        invite.setTeamId(1L);
        invite.setRole("ADMIN");
        when(inviteMapper.findActiveByHash(hash)).thenReturn(invite);

        when(teamMapper.findById(1L)).thenReturn(null);
        BizException teamMissing = assertThrows(BizException.class,
                () -> service.join(11L, new TeamJoinRequest("abc123")));
        assertEquals(ErrorCode.NOT_FOUND, teamMissing.getErrorCode());

        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "DISABLED"));
        BizException disabled = assertThrows(BizException.class,
                () -> service.join(11L, new TeamJoinRequest("abc123")));
        assertEquals(ErrorCode.NOT_FOUND, disabled.getErrorCode());

        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "ACTIVE"));
        when(memberMapper.findActive(1L, 11L)).thenReturn(member(11L, "MEMBER"));
        BizException already = assertThrows(BizException.class,
                () -> service.join(11L, new TeamJoinRequest("abc123")));
        assertEquals(ErrorCode.CONFLICT, already.getErrorCode());
        verify(memberMapper, never()).insert(any());

        when(memberMapper.findActive(1L, 11L)).thenReturn(null);
        when(inviteMapper.markUsed(77L)).thenReturn(0);
        BizException used = assertThrows(BizException.class,
                () -> service.join(11L, new TeamJoinRequest("abc123")));
        assertEquals(ErrorCode.INVALID_AUTH_CODE, used.getErrorCode());

        TeamMemberEntity joined = member(11L, "ADMIN");
        when(memberMapper.findActive(1L, 11L)).thenReturn(null, joined);
        when(memberMapper.findByTeam(1L)).thenReturn(List.of(member(10L, "OWNER"), joined));
        when(inviteMapper.markUsed(77L)).thenReturn(1);

        TeamDetailVO detail = service.join(11L, new TeamJoinRequest("abc123"));

        assertEquals("1", detail.id());
        assertEquals("ADMIN", detail.myRole());
        verify(memberMapper, times(2)).insert(any(TeamMemberEntity.class));
        verify(inviteMapper, times(2)).markUsed(77L);
        verify(auditService).record(eq(1L), eq(11L), eq("MEMBER_JOIN"), eq("USER"),
                eq(11L), any());
    }

    @Test
    void updateMemberEnforcesOwnerAdminAndSelfRules() {
        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "ACTIVE"));
        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "ADMIN"));
        when(memberMapper.findActive(1L, 11L)).thenReturn(member(11L, "MEMBER"));
        when(memberMapper.findActive(1L, 12L)).thenReturn(member(12L, "ADMIN"));

        BizException promoteAdmin = assertThrows(BizException.class,
                () -> service.updateMember(10L, 1L, 11L,
                        new TeamMemberUpdateRequest("ADMIN")));
        assertEquals(ErrorCode.FORBIDDEN, promoteAdmin.getErrorCode());
        BizException modifyAdmin = assertThrows(BizException.class,
                () -> service.updateMember(10L, 1L, 12L,
                        new TeamMemberUpdateRequest("MEMBER")));
        assertEquals(ErrorCode.FORBIDDEN, modifyAdmin.getErrorCode());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "OWNER"));
        when(memberMapper.findActive(1L, 13L)).thenReturn(null);
        BizException missingTarget = assertThrows(BizException.class,
                () -> service.updateMember(10L, 1L, 13L,
                        new TeamMemberUpdateRequest("MEMBER")));
        assertEquals(ErrorCode.NOT_FOUND, missingTarget.getErrorCode());

        when(memberMapper.findActive(1L, 14L)).thenReturn(member(14L, "OWNER"));
        BizException targetOwner = assertThrows(BizException.class,
                () -> service.updateMember(10L, 1L, 14L,
                        new TeamMemberUpdateRequest("MEMBER")));
        assertEquals(ErrorCode.FORBIDDEN, targetOwner.getErrorCode());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "ADMIN"));
        BizException self = assertThrows(BizException.class,
                () -> service.updateMember(10L, 1L, 10L,
                        new TeamMemberUpdateRequest("MEMBER")));
        assertEquals(ErrorCode.CONFLICT, self.getErrorCode());

        BizException invalidRole = assertThrows(BizException.class,
                () -> service.updateMember(10L, 1L, 11L,
                        new TeamMemberUpdateRequest("OWNER")));
        assertEquals(ErrorCode.VALIDATION_ERROR, invalidRole.getErrorCode());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "OWNER"));
        TeamMemberVO updated = service.updateMember(10L, 1L, 11L,
                new TeamMemberUpdateRequest("ADMIN"));
        assertEquals("ADMIN", updated.role());
        verify(memberMapper).updateRole(1L, 11L, "ADMIN");
        verify(auditService).record(eq(1L), eq(10L), eq("MEMBER_ROLE_UPDATE"), eq("USER"),
                eq(11L), any());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "ADMIN"));
        when(memberMapper.findActive(1L, 11L)).thenReturn(member(11L, "MEMBER"));
        TeamMemberVO unchanged = service.updateMember(10L, 1L, 11L,
                new TeamMemberUpdateRequest("MEMBER"));
        assertEquals("MEMBER", unchanged.role());
    }

    @Test
    void removeMemberValidatesTargetOwnerAndSelf() {
        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "ACTIVE"));
        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "OWNER"));

        when(memberMapper.findActive(1L, 13L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class,
                () -> service.removeMember(10L, 1L, 13L));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(memberMapper.findActive(1L, 14L)).thenReturn(member(14L, "OWNER"));
        BizException owner = assertThrows(BizException.class,
                () -> service.removeMember(10L, 1L, 14L));
        assertEquals(ErrorCode.FORBIDDEN, owner.getErrorCode());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "ADMIN"));
        BizException self = assertThrows(BizException.class,
                () -> service.removeMember(10L, 1L, 10L));
        assertEquals(ErrorCode.CONFLICT, self.getErrorCode());

        when(memberMapper.findActive(1L, 11L)).thenReturn(member(11L, "MEMBER"));
        service.removeMember(10L, 1L, 11L);
        verify(memberMapper).delete(1L, 11L);
        verify(inviteMapper).deleteUnusedByInviter(1L, 11L);
        verify(auditService).record(eq(1L), eq(10L), eq("MEMBER_REMOVE"), eq("USER"),
                eq(11L), any());
    }

    @Test
    void transferOwnerValidatesCallerSelfAndTargetOwner() {
        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "ACTIVE"));
        when(memberMapper.findActive(1L, 11L)).thenReturn(member(11L, "MEMBER"));

        BizException nonOwner = assertThrows(BizException.class,
                () -> service.transferOwner(11L, 1L, 12L));
        assertEquals(ErrorCode.FORBIDDEN, nonOwner.getErrorCode());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "OWNER"));
        BizException self = assertThrows(BizException.class,
                () -> service.transferOwner(10L, 1L, 10L));
        assertEquals(ErrorCode.CONFLICT, self.getErrorCode());

        when(memberMapper.findActive(1L, 13L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class,
                () -> service.transferOwner(10L, 1L, 13L));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(memberMapper.findActive(1L, 14L)).thenReturn(member(14L, "OWNER"));
        BizException targetOwner = assertThrows(BizException.class,
                () -> service.transferOwner(10L, 1L, 14L));
        assertEquals(ErrorCode.CONFLICT, targetOwner.getErrorCode());
    }

    @Test
    void leaveRejectsMissingMemberAndRemovesInvites() {
        when(memberMapper.findActive(1L, 12L)).thenReturn(null);
        BizException missing = assertThrows(BizException.class, () -> service.leave(12L, 1L));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        when(memberMapper.findActive(1L, 11L)).thenReturn(member(11L, "MEMBER"));
        service.leave(11L, 1L);
        verify(memberMapper).delete(1L, 11L);
        verify(inviteMapper).deleteUnusedByInviter(1L, 11L);
    }

    @Test
    void requireManagerAndOwnerRejectNonPrivilegedRoles() {
        when(teamMapper.findById(1L)).thenReturn(team(1L, 10L, "ACTIVE"));
        when(memberMapper.findActive(1L, 11L)).thenReturn(member(11L, "MEMBER"));

        assertEquals("MEMBER", service.requireMember(11L, 1L).role());
        BizException manager = assertThrows(BizException.class,
                () -> service.requireManager(11L, 1L));
        assertEquals(ErrorCode.FORBIDDEN, manager.getErrorCode());
        BizException owner = assertThrows(BizException.class,
                () -> service.requireOwner(11L, 1L));
        assertEquals(ErrorCode.FORBIDDEN, owner.getErrorCode());

        when(memberMapper.findActive(1L, 10L)).thenReturn(member(10L, "ADMIN"));
        assertEquals("ADMIN", service.requireManager(10L, 1L).role());
        BizException adminOwner = assertThrows(BizException.class,
                () -> service.requireOwner(10L, 1L));
        assertEquals(ErrorCode.FORBIDDEN, adminOwner.getErrorCode());

        when(memberMapper.findActive(1L, 15L)).thenReturn(member(15L, "OWNER"));
        assertEquals("OWNER", service.requireOwner(15L, 1L).role());
    }
}
