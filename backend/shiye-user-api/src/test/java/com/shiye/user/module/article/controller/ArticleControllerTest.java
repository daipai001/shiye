package com.shiye.user.module.article.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.api.PageResult;
import com.shiye.common.web.GlobalExceptionHandler;
import com.shiye.user.common.security.UserContext;
import com.shiye.user.module.article.domain.vo.ArticleStatsVO;
import com.shiye.user.module.article.service.ArticleIngestService;
import com.shiye.user.module.article.service.ArticleQueryService;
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

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ArticleControllerTest {

    @Mock
    private ArticleQueryService articleQueryService;
    @Mock
    private ArticleIngestService articleIngestService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ArticleController(articleQueryService, articleIngestService))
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
    void listPassesFiltersAndPagination() throws Exception {
        when(articleQueryService.list(7L, 2, 10, "java", "READY", "URL", 3L, 4L, 5L))
                .thenReturn(PageResult.empty(2, 10));

        mockMvc.perform(get("/api/v1/articles")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("q", "java")
                        .param("status", "READY")
                        .param("sourceType", "URL")
                        .param("tagId", "3")
                        .param("folderId", "4")
                        .param("teamId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.page").value(2));

        verify(articleQueryService).list(7L, 2, 10, "java", "READY", "URL", 3L, 4L, 5L);
    }

    @Test
    void statsReturnsCounters() throws Exception {
        when(articleQueryService.stats(7L, 5L)).thenReturn(new ArticleStatsVO(5, 4, 1, 0));

        mockMvc.perform(get("/api/v1/articles/stats").param("teamId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.ready").value(4));

        verify(articleQueryService).stats(7L, 5L);
    }

    @Test
    void collectUrlDelegatesToIngestService() throws Exception {
        when(articleIngestService.collectUrl(7L, "https://example.com/post", "Example"))
                .thenReturn(new ArticleIngestService.IngestOutcome(11L, false));

        mockMvc.perform(post("/api/v1/articles/collect")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"mode":"URL","url":"https://example.com/post","title":"Example"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.articleId").value("11"))
                .andExpect(jsonPath("$.data.duplicate").value(false));

        verify(articleIngestService).collectUrl(7L, "https://example.com/post", "Example");
    }

    @Test
    void collectRejectsBlankUrlWithoutCallingService() throws Exception {
        mockMvc.perform(post("/api/v1/articles/collect")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"mode":"URL","url":"  "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        verifyNoInteractions(articleIngestService);
    }

    @Test
    void deleteUsesAuthenticatedUser() throws Exception {
        mockMvc.perform(delete("/api/v1/articles/9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(articleQueryService).delete(7L, 9L);
    }
}
