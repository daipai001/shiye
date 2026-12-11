package com.shiye.user.module.bookmark.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.api.PageResult;
import com.shiye.common.web.GlobalExceptionHandler;
import com.shiye.user.common.security.UserContext;
import com.shiye.user.module.bookmark.domain.dto.BookmarkImportCreateRequest;
import com.shiye.user.module.bookmark.domain.vo.BookmarkImportCreateResponse;
import com.shiye.user.module.bookmark.domain.vo.BookmarkImportStatusResponse;
import com.shiye.user.module.bookmark.service.BookmarkImportService;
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

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class BookmarkImportControllerTest {

    @Mock
    private BookmarkImportService importService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new BookmarkImportController(importService))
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
    void createPassesIdempotencyKeyAndItems() throws Exception {
        when(importService.create(eq(7L), any(BookmarkImportCreateRequest.class), eq("key-1")))
                .thenReturn(new BookmarkImportCreateResponse("11", "RUNNING", 2));

        mockMvc.perform(post("/api/v1/bookmark-imports")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"folder":{"browser":"chrome","folderId":"f1","folderPath":"书签/技术"},
                                 "items":[{"title":"A","url":"https://a.example"},{"title":"B","url":"https://b.example"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.importId").value("11"))
                .andExpect(jsonPath("$.data.total").value(2));

        verify(importService).create(eq(7L), any(BookmarkImportCreateRequest.class), eq("key-1"));
    }

    @Test
    void createRejectsEmptyItems() throws Exception {
        mockMvc.perform(post("/api/v1/bookmark-imports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"folder":{"browser":"chrome","folderId":"f1","folderPath":"技术"},"items":[]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));

        verifyNoInteractions(importService);
    }

    @Test
    void listPassesPagination() throws Exception {
        when(importService.list(7L, 2, 10, "RUNNING")).thenReturn(PageResult.empty(2, 10));

        mockMvc.perform(get("/api/v1/bookmark-imports")
                        .param("page", "2")
                        .param("pageSize", "10")
                        .param("status", "RUNNING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(2));

        verify(importService).list(7L, 2, 10, "RUNNING");
    }

    @Test
    void pauseReturnsStatus() throws Exception {
        when(importService.pause(7L, 11L)).thenReturn(new BookmarkImportStatusResponse("PAUSED"));

        mockMvc.perform(post("/api/v1/bookmark-imports/11/pause"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"));

        verify(importService).pause(7L, 11L);
    }

    @Test
    void retryReturnsCount() throws Exception {
        when(importService.retry(7L, 11L, List.of(1L, 2L))).thenReturn(2);

        mockMvc.perform(post("/api/v1/bookmark-imports/11/retry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"itemIds":[1,2]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.retried").value(2));

        verify(importService).retry(7L, 11L, List.of(1L, 2L));
    }

    @Test
    void deleteUsesAuthenticatedUser() throws Exception {
        mockMvc.perform(delete("/api/v1/bookmark-imports/11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(importService).delete(7L, 11L);
    }
}
