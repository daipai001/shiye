package com.shiye.user.module.chat.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.api.PageResult;
import com.shiye.common.exception.BizException;
import com.shiye.common.settings.SystemSettings;
import com.shiye.user.common.ai.chat.ChatCompletionResult;
import com.shiye.user.common.ai.chat.ChatException;
import com.shiye.user.common.ai.chat.ChatMessage;
import com.shiye.user.common.ai.chat.DeepSeekChatClient;
import com.shiye.user.common.settings.RuntimeSystemSettingsService;
import com.shiye.user.module.chat.domain.dto.ChatStreamRequest;
import com.shiye.user.module.chat.domain.dto.MessageFeedbackRequest;
import com.shiye.user.module.chat.domain.entity.CitationEntity;
import com.shiye.user.module.chat.domain.entity.ConversationEntity;
import com.shiye.user.module.chat.domain.entity.MessageEntity;
import com.shiye.user.module.chat.domain.entity.MessageFeedbackRow;
import com.shiye.user.module.chat.domain.vo.ChatCancelVO;
import com.shiye.user.module.chat.domain.vo.ChatSseDone;
import com.shiye.user.module.chat.domain.vo.ChatSseError;
import com.shiye.user.module.chat.domain.vo.ConversationDetailVO;
import com.shiye.user.module.chat.domain.vo.ConversationVO;
import com.shiye.user.module.chat.domain.vo.MessageVO;
import com.shiye.user.module.chat.mapper.CitationMapper;
import com.shiye.user.module.chat.mapper.ConversationMapper;
import com.shiye.user.module.chat.mapper.MessageFeedbackMapper;
import com.shiye.user.module.chat.mapper.MessageMapper;
import com.shiye.user.module.chat.service.ChatStreamRegistry;
import com.shiye.user.module.chat.service.ChunkRetrievalService;
import com.shiye.user.module.chat.support.RetrievalResult;
import com.shiye.user.module.chat.support.RetrievedChunk;
import com.shiye.user.module.team.service.TeamTaxonomyService;
import com.shiye.user.module.usage.domain.vo.ChatReservation;
import com.shiye.user.module.usage.domain.vo.RecordedUsage;
import com.shiye.user.module.usage.service.UsageService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatServiceImplFlowTest {

    private final ConversationMapper conversationMapper = mock(ConversationMapper.class);
    private final MessageMapper messageMapper = mock(MessageMapper.class);
    private final CitationMapper citationMapper = mock(CitationMapper.class);
    private final MessageFeedbackMapper feedbackMapper = mock(MessageFeedbackMapper.class);
    private final ChunkRetrievalService retrievalService = mock(ChunkRetrievalService.class);
    private final DeepSeekChatClient chatClient = mock(DeepSeekChatClient.class);
    private final UsageService usageService = mock(UsageService.class);
    private final RuntimeSystemSettingsService settingsService =
            mock(RuntimeSystemSettingsService.class);
    private final TeamTaxonomyService teamTaxonomyService = mock(TeamTaxonomyService.class);
    private final ChatStreamRegistry streamRegistry = mock(ChatStreamRegistry.class);
    private final ChatServiceImpl service = new ChatServiceImpl(
            conversationMapper,
            messageMapper,
            citationMapper,
            feedbackMapper,
            retrievalService,
            chatClient,
            usageService,
            settingsService,
            teamTaxonomyService,
            streamRegistry,
            Runnable::run
    );

    private ConversationEntity conversation(long id, long userId, String title,
                                            String scopeType, Long scopeId) {
        ConversationEntity entity = new ConversationEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setTitle(title);
        entity.setScopeType(scopeType);
        entity.setScopeId(scopeId);
        return entity;
    }

    private MessageEntity message(long id, String role, String content) {
        MessageEntity entity = new MessageEntity();
        entity.setId(id);
        entity.setConversationId(50L);
        entity.setUserId(7L);
        entity.setRole(role);
        entity.setContent(content);
        entity.setModel("chat-model");
        entity.setStatus("SUCCESS");
        entity.setPromptTokens(1);
        entity.setCompletionTokens(2);
        return entity;
    }

    private RetrievedChunk chunk(long chunkId, long articleId, String content) {
        return new RetrievedChunk(chunkId, articleId, "Doc " + articleId,
                "https://example.com/" + articleId, content, 0.9, 0, content.length());
    }

    private ChatStreamRequest request(String conversationId, String scopeType, String scopeId,
                                      String question) {
        return new ChatStreamRequest(conversationId,
                new ChatStreamRequest.Scope(scopeType, scopeId), question, null);
    }

    private SystemSettings settings() {
        return new SystemSettings(
                true, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO, 0.8, 10, 0,
                700, 100, 8, true, true, true, false, null, false, null);
    }

    private void stubModel() {
        when(chatClient.model()).thenReturn("chat-model");
        when(chatClient.inputPrice()).thenReturn(new BigDecimal("2"));
        when(chatClient.outputPrice()).thenReturn(new BigDecimal("8"));
    }

    private void stubInserts(long conversationId) {
        when(conversationMapper.insert(any(ConversationEntity.class))).thenAnswer(invocation -> {
            ConversationEntity entity = invocation.getArgument(0);
            entity.setId(conversationId);
            return 1;
        });
        AtomicLong ids = new AtomicLong(200);
        when(messageMapper.insert(any(MessageEntity.class))).thenAnswer(invocation -> {
            MessageEntity entity = invocation.getArgument(0);
            entity.setId(ids.incrementAndGet());
            return 1;
        });
    }

    @SuppressWarnings("unchecked")
    private void stubStream(List<String> deltas, ChatCompletionResult result) {
        doAnswer(invocation -> {
            Consumer<String> onDelta = invocation.getArgument(1);
            for (String delta : deltas) {
                onDelta.accept(delta);
            }
            return result;
        }).when(chatClient).stream(anyList(), any(Consumer.class), any(BooleanSupplier.class));
    }

    @Test
    void conversationsClampsPagingAndMapsItems() {
        when(conversationMapper.count(7L)).thenReturn(0L, 1L);
        ConversationEntity item = conversation(50L, 7L, "Title", "ALL", null);
        item.setLastMessage("last message");
        when(conversationMapper.findPage(7L, 200, 100)).thenReturn(List.of(item));

        PageResult<ConversationVO> empty = service.conversations(7L, 0, 0);
        assertTrue(empty.items().isEmpty());
        assertEquals(1, empty.page());
        assertEquals(20, empty.pageSize());
        verify(conversationMapper, never()).findPage(anyLong(), anyInt(), anyInt());

        PageResult<ConversationVO> page = service.conversations(7L, 3, 500);
        assertEquals(1L, page.total());
        assertEquals(3, page.page());
        assertEquals(100, page.pageSize());
        assertEquals("50", page.items().get(0).id());
        assertEquals("last message", page.items().get(0).lastMessage());
    }

    @Test
    void conversationDetailAndMessagesMapCitationsAndFeedback() {
        when(conversationMapper.findByIdAndUser(50L, 7L))
                .thenReturn(conversation(50L, 7L, "Title", "FOLDER", 8L));
        when(messageMapper.countByConversation(50L, 7L)).thenReturn(2L);
        when(messageMapper.findPage(50L, 7L, 20, 20, true))
                .thenReturn(List.of(message(1L, "USER", "question"),
                        message(2L, "ASSISTANT", "answer")));
        CitationEntity citation = new CitationEntity();
        citation.setMessageId(2L);
        citation.setArticleId(10L);
        citation.setChunkId(100L);
        citation.setRank(1);
        citation.setTitle("Doc");
        citation.setQuote("quote");
        citation.setScore(new BigDecimal("0.900000"));
        when(citationMapper.findByMessageIds(7L, List.of(2L))).thenReturn(List.of(citation));
        MessageFeedbackRow feedback = new MessageFeedbackRow();
        feedback.setMessageId(2L);
        feedback.setRating("DOWN");
        when(feedbackMapper.findByMessageIds(7L, List.of(2L))).thenReturn(List.of(feedback));

        ConversationDetailVO detail = service.conversation(7L, 50L);
        PageResult<MessageVO> page = service.messages(7L, 50L, 2, 20, "asc");

        assertEquals("50", detail.id());
        assertEquals("8", detail.scopeId());
        assertEquals(2L, detail.messageCount());
        assertEquals(2L, page.total());
        assertEquals(2, page.page());
        assertEquals(20, page.pageSize());
        assertNull(page.items().get(0).feedback());
        assertEquals("DOWN", page.items().get(1).feedback());
        assertEquals(1, page.items().get(1).citations().size());
        assertEquals("Doc", page.items().get(1).citations().get(0).title());
        assertEquals("100", page.items().get(1).citations().get(0).chunkId());
    }

    @Test
    void messagesClampsPagingAndHandlesEmpty() {
        when(conversationMapper.findByIdAndUser(51L, 7L))
                .thenReturn(conversation(51L, 7L, "Empty", "ALL", null));
        when(messageMapper.countByConversation(51L, 7L)).thenReturn(0L);

        PageResult<MessageVO> empty = service.messages(7L, 51L, 0, 0, "asc");

        assertTrue(empty.items().isEmpty());
        assertEquals(1, empty.page());
        assertEquals(50, empty.pageSize());
        verify(messageMapper, never()).findPage(anyLong(), anyLong(), anyInt(), anyInt(),
                any(Boolean.class));

        when(conversationMapper.findByIdAndUser(53L, 7L))
                .thenReturn(conversation(53L, 7L, "Desc", "ALL", null));
        when(messageMapper.countByConversation(53L, 7L)).thenReturn(3L);
        when(messageMapper.findPage(53L, 7L, 0, 100, false))
                .thenReturn(List.of(message(10L, "USER", "only user")));

        PageResult<MessageVO> single = service.messages(7L, 53L, 0, 500, "desc");

        assertEquals(1, single.items().size());
        assertTrue(single.items().get(0).citations().isEmpty());
        verify(citationMapper, never()).findByMessageIds(anyLong(), anyList());
        verify(feedbackMapper, never()).findByMessageIds(anyLong(), anyList());
    }

    @Test
    void renameValidatesTruncatesAndDeleteSoftDeletes() {
        BizException blank = assertThrows(BizException.class,
                () -> service.rename(7L, 50L, "  "));
        assertEquals(ErrorCode.VALIDATION_ERROR, blank.getErrorCode());

        BizException missing = assertThrows(BizException.class,
                () -> service.rename(7L, 404L, "New title"));
        assertEquals(ErrorCode.CONVERSATION_NOT_FOUND, missing.getErrorCode());

        ConversationEntity existing = conversation(50L, 7L, "Old", "ALL", null);
        when(conversationMapper.findByIdAndUser(50L, 7L)).thenReturn(existing);
        String longTitle = "a".repeat(300);
        doAnswer(invocation -> {
            existing.setTitle(invocation.getArgument(2));
            return 1;
        }).when(conversationMapper).updateTitle(50L, 7L, "a".repeat(255));

        ConversationVO renamed = service.rename(7L, 50L, "  " + longTitle + "  ");

        assertEquals("a".repeat(255), renamed.title());
        verify(conversationMapper).updateTitle(50L, 7L, "a".repeat(255));

        BizException deleteMissing = assertThrows(BizException.class,
                () -> service.delete(7L, 404L));
        assertEquals(ErrorCode.CONVERSATION_NOT_FOUND, deleteMissing.getErrorCode());
        service.delete(7L, 50L);
        verify(conversationMapper).softDelete(50L, 7L);
    }

    @Test
    void resolveTeamIdHandlesScopesAndConversationOverride() {
        assertEquals(9L, service.resolveTeamId(7L, request(null, "team", "9", "q")));

        when(teamTaxonomyService.teamIdForTag(5L)).thenReturn(9L);
        assertEquals(9L, service.resolveTeamId(7L, request(null, "TEAM_TAG", "5", "q")));

        when(teamTaxonomyService.teamIdForFolder(6L)).thenReturn(9L);
        assertEquals(9L, service.resolveTeamId(7L, request(null, "TEAM_FOLDER", "6", "q")));

        when(conversationMapper.findByIdAndUser(50L, 7L))
                .thenReturn(conversation(50L, 7L, "Existing", "TEAM_TAG", 5L));
        when(teamTaxonomyService.teamIdForTag(5L)).thenReturn(9L);
        assertEquals(9L, service.resolveTeamId(7L,
                request("50", "FOLDER", "8", "q")));

        when(conversationMapper.findByIdAndUser(52L, 7L))
                .thenReturn(conversation(52L, 7L, "Legacy", null, 5L));
        assertNull(service.resolveTeamId(7L, request("52", "ALL", null, "q")));

        assertNull(service.resolveTeamId(7L, request(null, "ALL", null, "q")));

        BizException invalidType = assertThrows(BizException.class,
                () -> service.resolveTeamId(7L, request(null, "BAD", null, "q")));
        assertEquals(ErrorCode.VALIDATION_ERROR, invalidType.getErrorCode());

        BizException missingId = assertThrows(BizException.class,
                () -> service.resolveTeamId(7L, request(null, "TEAM", null, "q")));
        assertEquals(ErrorCode.VALIDATION_ERROR, missingId.getErrorCode());
    }

    @Test
    void cancelDelegatesToStreamRegistry() {
        when(streamRegistry.cancel(7L, "req-1")).thenReturn(true);
        ChatCancelVO result = service.cancel(7L, "req-1");
        assertTrue(result.cancelled());
        verify(streamRegistry).cancel(7L, "req-1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void streamSuccessPersistsConversationMessagesCitationsAndUsage() {
        String question = "Please explain retrieval augmented generation pipeline";
        stubModel();
        when(settingsService.current()).thenReturn(settings());
        stubInserts(100L);
        when(messageMapper.findRecent(100L, 7L, 4)).thenReturn(List.of());
        when(messageMapper.findRecent(100L, 7L, 9)).thenReturn(new ArrayList<>(List.of(
                message(201L, "USER", question),
                message(3L, "ASSISTANT", "previous answer"),
                message(2L, "USER", "   "),
                message(4L, "SYSTEM", "ignored"),
                message(1L, "USER", "first question"))));
        RetrievedChunk chunk = chunk(100L, 10L, "content 100");
        when(retrievalService.retrieve(eq(7L), eq(question), eq("ALL"), isNull(), isNull()))
                .thenReturn(new RetrievalResult(List.of(chunk), true, "bge-rerank", 120, 35));
        stubStream(List.of("Hello ", "world"),
                new ChatCompletionResult(10, 5, 15, false, "stop"));
        when(usageService.recordChat(eq(7L), anyString(), eq("WEB"), eq("chat-model"),
                eq(10), eq(5), eq(new BigDecimal("2")), eq(new BigDecimal("8")),
                anyInt(), any(), eq(false), eq(100L), isNull()))
                .thenReturn(new RecordedUsage(10, 5, 15,
                        new BigDecimal("0.05"), "CNY", false));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();

        service.stream(7L, "web", request(null, "ALL", null, "  " + question + "  "),
                emitter, reservation);

        ArgumentCaptor<ConversationEntity> conversationCaptor =
                ArgumentCaptor.forClass(ConversationEntity.class);
        verify(conversationMapper).insert(conversationCaptor.capture());
        ConversationEntity created = conversationCaptor.getValue();
        assertEquals(7L, created.getUserId());
        assertEquals(question, created.getTitle());
        assertEquals("ALL", created.getScopeType());
        assertNull(created.getScopeId());
        assertEquals("chat-model", created.getModel());

        verify(messageMapper).updateAssistant(eq(202L), eq(7L), eq("Hello world"),
                eq("chat-model"), eq(10), eq(5), eq("SUCCESS"), isNull(),
                any(), anyInt());
        ArgumentCaptor<CitationEntity> citationCaptor =
                ArgumentCaptor.forClass(CitationEntity.class);
        verify(citationMapper).insert(citationCaptor.capture());
        CitationEntity citation = citationCaptor.getValue();
        assertEquals(202L, citation.getMessageId());
        assertEquals(7L, citation.getUserId());
        assertEquals(10L, citation.getArticleId());
        assertEquals(100L, citation.getChunkId());
        assertEquals(1, citation.getRank());
        assertEquals(0, citation.getScore().compareTo(new BigDecimal("0.9")));
        assertEquals("content 100", citation.getQuote());
        verify(conversationMapper).touch(100L, 7L);
        verify(usageService).recordRerank(eq(7L), anyString(), eq("WEB"),
                eq("bge-rerank"), eq(120), eq(35), eq(100L), isNull());
        verify(usageService).recordChat(eq(7L), anyString(), eq("WEB"), eq("chat-model"),
                eq(10), eq(5), eq(new BigDecimal("2")), eq(new BigDecimal("8")),
                anyInt(), any(), eq(false), eq(100L), isNull());
        verify(usageService).releaseChat(reservation);
        verify(streamRegistry).unregister(anyString());
        assertTrue(emitter.completed);
        assertEquals(6, emitter.builders.size());

        ArgumentCaptor<List<ChatMessage>> messagesCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(chatClient).stream(messagesCaptor.capture(), any(Consumer.class),
                any(BooleanSupplier.class));
        List<ChatMessage> sent = messagesCaptor.getValue();
        assertEquals(4, sent.size());
        assertEquals("system", sent.get(0).role());
        assertTrue(sent.get(0).content().contains("拾页"));
        assertEquals("first question", sent.get(1).content());
        assertEquals("assistant", sent.get(2).role());
        assertEquals("previous answer", sent.get(2).content());
        assertEquals("user", sent.get(3).role());
        assertEquals(question, sent.get(3).content());
    }

    @Test
    @SuppressWarnings("unchecked")
    void streamGeneralScopeSkipsRetrieval() {
        stubModel();
        stubInserts(100L);
        when(messageMapper.findRecent(100L, 7L, 4)).thenReturn(List.of());
        when(messageMapper.findRecent(100L, 7L, 9))
                .thenReturn(new ArrayList<>(List.of(message(201L, "USER", "hi"))));
        stubStream(List.of("ok"), new ChatCompletionResult(3, 2, 5, false, null));
        when(usageService.recordChat(eq(7L), anyString(), eq("WEB"), eq("chat-model"),
                eq(3), eq(2), eq(new BigDecimal("2")), eq(new BigDecimal("8")),
                anyInt(), any(), eq(false), eq(100L), isNull()))
                .thenReturn(new RecordedUsage(3, 2, 5,
                        new BigDecimal("0.01"), "CNY", false));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();

        service.stream(7L, "web", request(null, "GENERAL", null, "hi"), emitter, reservation);

        verify(retrievalService, never()).retrieve(
                anyLong(), anyString(), anyString(), any(), any());
        ArgumentCaptor<List<ChatMessage>> messagesCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(chatClient).stream(messagesCaptor.capture(), any(Consumer.class),
                any(BooleanSupplier.class));
        assertEquals(2, messagesCaptor.getValue().size());
        assertTrue(messagesCaptor.getValue().get(0).content().contains("通用问答"));
        assertEquals("hi", messagesCaptor.getValue().get(1).content());
        verify(usageService).recordChat(eq(7L), anyString(), eq("WEB"), eq("chat-model"),
                eq(3), eq(2), eq(new BigDecimal("2")), eq(new BigDecimal("8")),
                anyInt(), any(), eq(false), eq(100L), isNull());
        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertEquals(4, emitter.builders.size());
    }

    @Test
    void streamNoChunksSendsCannedAnswerWithoutModelCall() {
        stubModel();
        stubInserts(100L);
        when(messageMapper.findRecent(100L, 7L, 4)).thenReturn(List.of());
        when(retrievalService.retrieve(eq(7L), anyString(), eq("ALL"), isNull(), isNull()))
                .thenReturn(RetrievalResult.withoutRerank(List.of()));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();

        service.stream(7L, "web", request(null, "ALL", null, "unknown topic"),
                emitter, reservation);

        verify(chatClient, never()).stream(anyList(), any(Consumer.class),
                any(BooleanSupplier.class));
        verify(messageMapper).updateAssistant(eq(202L), eq(7L),
                eq("资料库里没有找到相关内容。可以换个问法，或者先导入更多书签后再试。"),
                eq("chat-model"), eq(0), eq(0), eq("SUCCESS"), isNull(), isNull(), anyInt());
        verify(conversationMapper).touch(100L, 7L);
        verify(usageService, never()).recordChat(anyLong(), anyString(), anyString(),
                anyString(), anyInt(), anyInt(), any(), any(), anyInt(), any(),
                any(Boolean.class), any(), any());
        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertEquals(4, emitter.builders.size());
    }

    @Test
    void streamFailureUpdatesAssistantAndRecordsFailedUsage() {
        stubModel();
        when(settingsService.current()).thenReturn(settings());
        when(conversationMapper.findByIdAndUser(50L, 7L))
                .thenReturn(conversation(50L, 7L, "Existing", "ALL", null));
        AtomicLong ids = new AtomicLong(200);
        when(messageMapper.insert(any(MessageEntity.class))).thenAnswer(invocation -> {
            MessageEntity entity = invocation.getArgument(0);
            entity.setId(ids.incrementAndGet());
            return 1;
        });
        when(messageMapper.findRecent(50L, 7L, 4)).thenReturn(List.of());
        when(messageMapper.findRecent(50L, 7L, 9)).thenReturn(new ArrayList<>());
        when(retrievalService.retrieve(eq(7L), anyString(), eq("ALL"), isNull(), isNull()))
                .thenReturn(RetrievalResult.withoutRerank(List.of(
                        chunk(100L, 10L, "content 100"))));
        when(chatClient.stream(anyList(), any(Consumer.class), any(BooleanSupplier.class)))
                .thenThrow(new ChatException("AI_FAILED", "model down"));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();

        service.stream(7L, "web", request("50", "ALL", null, "question"),
                emitter, reservation);

        verify(conversationMapper, never()).insert(any(ConversationEntity.class));
        verify(messageMapper).updateAssistant(eq(202L), eq(7L), eq(""),
                eq("chat-model"), eq(0), eq(0), eq("FAILED"), eq("AI_FAILED"),
                any(), anyInt());
        verify(usageService).recordFailedChat(eq(7L), anyString(), eq("WEB"),
                eq("chat-model"), eq("AI_FAILED"), anyInt(), eq(50L), isNull());
        verify(usageService, never()).recordChat(anyLong(), anyString(), anyString(),
                anyString(), anyInt(), anyInt(), any(), any(), anyInt(), any(),
                any(Boolean.class), any(), any());
        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertEquals(3, emitter.builders.size());
    }

    @Test
    void streamAbortUpdatesAssistantWithoutFailedUsage() {
        stubModel();
        when(settingsService.current()).thenReturn(settings());
        when(conversationMapper.findByIdAndUser(50L, 7L))
                .thenReturn(conversation(50L, 7L, "Existing", "ALL", null));
        AtomicLong ids = new AtomicLong(200);
        when(messageMapper.insert(any(MessageEntity.class))).thenAnswer(invocation -> {
            MessageEntity entity = invocation.getArgument(0);
            entity.setId(ids.incrementAndGet());
            return 1;
        });
        when(messageMapper.findRecent(50L, 7L, 4)).thenReturn(List.of());
        when(messageMapper.findRecent(50L, 7L, 9)).thenReturn(new ArrayList<>());
        when(retrievalService.retrieve(eq(7L), anyString(), eq("ALL"), isNull(), isNull()))
                .thenReturn(RetrievalResult.withoutRerank(List.of(
                        chunk(100L, 10L, "content 100"))));
        when(chatClient.stream(anyList(), any(Consumer.class), any(BooleanSupplier.class)))
                .thenThrow(new ChatException("ABORTED", "client closed"));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();

        service.stream(7L, "web", request("50", "ALL", null, "question"),
                emitter, reservation);

        verify(messageMapper).updateAssistant(eq(202L), eq(7L), eq(""),
                eq("chat-model"), eq(0), eq(0), eq("ABORTED"), eq("ABORTED"),
                any(), anyInt());
        verify(usageService, never()).recordFailedChat(anyLong(), anyString(),
                anyString(), anyString(), anyString(), anyInt(), any(), any());
        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertEquals(2, emitter.builders.size());
    }

    @Test
    void streamBizFailureBeforeAssistantRecordsFailedUsage() {
        stubModel();
        when(conversationMapper.findByIdAndUser(50L, 7L))
                .thenReturn(conversation(50L, 7L, "Existing", "ALL", null));
        when(messageMapper.insert(any(MessageEntity.class))).thenAnswer(invocation -> {
            MessageEntity entity = invocation.getArgument(0);
            entity.setId(201L);
            return 1;
        });
        when(messageMapper.findRecent(50L, 7L, 4)).thenReturn(List.of());
        when(retrievalService.retrieve(eq(7L), anyString(), eq("ALL"), isNull(), isNull()))
                .thenThrow(new BizException(ErrorCode.USER_QUOTA_EXCEEDED, "quota"));
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();

        service.stream(7L, "web", request("50", "ALL", null, "question"),
                emitter, reservation);

        verify(messageMapper, never()).updateAssistant(anyLong(), anyLong(), anyString(),
                anyString(), anyInt(), anyInt(), anyString(), any(), any(), any());
        verify(usageService).recordFailedChat(eq(7L), anyString(), eq("WEB"),
                eq("chat-model"), eq("USER_QUOTA_EXCEEDED"), anyInt(), eq(50L), isNull());
        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertEquals(1, emitter.builders.size());
    }

    @Test
    void streamMissingConversationSendsErrorWithoutFailedUsage() {
        stubModel();
        when(conversationMapper.findByIdAndUser(404L, 7L)).thenReturn(null);
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();

        service.stream(7L, "web", request("404", "ALL", null, "question"),
                emitter, reservation);

        verify(conversationMapper, never()).insert(any(ConversationEntity.class));
        verify(usageService, never()).recordFailedChat(anyLong(), anyString(),
                anyString(), anyString(), anyString(), anyInt(), any(), any());
        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertEquals(1, emitter.builders.size());
    }

    private ChatReservation reservation() {
        return new ChatReservation(1L, null, null, null);
    }

    private static final class RecordingEmitter extends SseEmitter {
        private final List<SseEventBuilder> builders = new ArrayList<>();
        private boolean completed;

        @Override
        public void send(SseEventBuilder builder) {
            builders.add(builder);
        }

        @Override
        public void complete() {
            completed = true;
        }
    }
}
