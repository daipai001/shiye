package com.shiye.user.module.team.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.web.GlobalExceptionHandler;
import com.shiye.user.common.security.UserContext;
import com.shiye.user.module.team.domain.dto.TeamCreateRequest;
import com.shiye.user.module.team.domain.vo.TeamDetailVO;
import com.shiye.user.module.team.domain.vo.TeamVO;
import com.shiye.user.module.team.service.TeamDissolveService;
import com.shiye.user.module.team.service.TeamService;
import com.shiye.user.module.team.service.TeamTaxonomyService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class TeamControllerTest {

    @Mock
    private TeamService teamService;
    @Mock
    private TeamDissolveService dissolveService;
    @Mock
    private TeamTaxonomyService taxonomyService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new TeamController(teamService, dissolveService, taxonomyService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(validator)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(
                        new ObjectMapper().findAndRegisterModules()))
                .build();
        UserContext.set(new UserContext.UserPrincipal(7L, "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void listReturnsCurrentUserTeams() throws Exception {
        when(teamService.myTeams(7L)).thenReturn(List.of(new TeamVO(
                "3", "Team A", "7", "OWNER", "ACTIVE", 2, 100_000,
                new BigDecimal("5.00"), LocalDateTime.of(2026, 12, 1, 10, 0))));

        mockMvc.perform(get("/api/v1/teams"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("3"))
                .andExpect(jsonPath("$.data[0].myRole").value("OWNER"));

        verify(teamService).myTeams(7L);
    }

    @Test
    void createTeamDelegatesWithAuthenticatedUser() throws Exception {
        when(teamService.create(7L, new TeamCreateRequest("Team A"))).thenReturn(new TeamDetailVO(
                "3", "Team A", "7", "OWNER", "ACTIVE", 1, 100_000,
                new BigDecimal("5.00"), LocalDateTime.of(2026, 12, 1, 10, 0), List.of()));

        mockMvc.perform(post("/api/v1/teams")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Team A"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("3"))
                .andExpect(jsonPath("$.data.name").value("Team A"));

        verify(teamService).create(7L, new TeamCreateRequest("Team A"));
    }

    @Test
    void createRejectsBlankName() throws Exception {
        mockMvc.perform(post("/api/v1/teams")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":" "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        verifyNoInteractions(teamService);
    }

    @Test
    void dissolveUsesAuthenticatedUser() throws Exception {
        mockMvc.perform(delete("/api/v1/teams/3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(dissolveService).dissolve(7L, 3L);
    }

    @Test
    void updateMemberRoleDelegates() throws Exception {
        mockMvc.perform(put("/api/v1/teams/3/members/9")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role":"ADMIN"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(teamService).updateMember(eq(7L), eq(3L), eq(9L), any());
    }

    @Test
    void updateMemberRejectsInvalidRole() throws Exception {
        mockMvc.perform(put("/api/v1/teams/3/members/9")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role":"OWNER"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        verifyNoInteractions(teamService);
    }

    @Test
    void removeMemberDelegates() throws Exception {
        mockMvc.perform(delete("/api/v1/teams/3/members/9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(teamService).removeMember(7L, 3L, 9L);
    }

    @Test
    void transferOwnershipDelegates() throws Exception {
        mockMvc.perform(post("/api/v1/teams/3/transfer")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userId":9}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(teamService).transferOwner(7L, 3L, 9L);
    }

    @Test
    void leaveTeamDelegates() throws Exception {
        mockMvc.perform(post("/api/v1/teams/3/leave"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(teamService).leave(7L, 3L);
    }
}
