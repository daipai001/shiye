package com.shiye.user.module.chat.service.impl;

import com.shiye.common.api.ErrorCode;
import com.shiye.common.exception.BizException;
import com.shiye.user.common.ai.chat.ChatCompletionResult;
import com.shiye.user.common.ai.chat.ChatException;
import com.shiye.user.common.ai.chat.DeepSeekChatClient;
import com.shiye.user.common.settings.RuntimeSystemSettingsService;
import com.shiye.user.module.chat.domain.dto.ChatStreamRequest;
import com.shiye.user.module.chat.domain.dto.MessageFeedbackRequest;
import com.shiye.user.module.chat.domain.dto.PageChatRequest;
import com.shiye.user.module.chat.domain.entity.MessageEntity;
import com.shiye.user.module.chat.domain.entity.MessageFeedbackEntity;
import com.shiye.user.module.chat.mapper.CitationMapper;
import com.shiye.user.module.chat.mapper.ConversationMapper;
import com.shiye.user.module.chat.mapper.MessageFeedbackMapper;
import com.shiye.user.module.chat.mapper.MessageMapper;
import com.shiye.user.module.chat.service.ChatStreamRegistry;
import com.shiye.user.module.chat.service.ChunkRetrievalService;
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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatServiceImplTest {

    private final ConversationMapper conversationMapper = mock(ConversationMapper.class);
    private final MessageMapper messageMapper = mock(MessageMapper.class);
    private final CitationMapper citationMapper = mock(CitationMapper.class);
    private final MessageFeedbackMapper feedbackMapper = mock(MessageFeedbackMapper.class);
    private final ChunkRetrievalService retrievalService = mock(ChunkRetrievalService.class);
    private final DeepSeekChatClient chatClient = mock(DeepSeekChatClient.class);
    private final UsageService usageService = mock(UsageService.class);
    private final RuntimeSystemSettingsService settingsService = mock(RuntimeSystemSettingsService.class);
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

    private ChatReservation reservation() {
        return new ChatReservation(1L, null, null, null);
    }

    private PageChatRequest pageRequest() {
        return new PageChatRequest("https://example.com", "Example", "page content", "question");
    }

    @SuppressWarnings("unchecked")
    private void stubStream(String delta, ChatCompletionResult result) {
        when(chatClient.stream(anyList(), any(Consumer.class), any(BooleanSupplier.class)))
                .thenAnswer((invocation) -> {
                    Consumer<String> onDelta = invocation.getArgument(1);
                    if (delta != null) {
                        onDelta.accept(delta);
                    }
                    return result;
                });
    }

    @Test
    void streamPageRecordsUsageAndCompletes() {
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();
        when(chatClient.model()).thenReturn("mock-chat");
        when(chatClient.inputPrice()).thenReturn(new BigDecimal("2"));
        when(chatClient.outputPrice()).thenReturn(new BigDecimal("8"));
        stubStream("你好", new ChatCompletionResult(10, 5, 15, false, "stop"));
        when(usageService.recordChat(
                eq(7L), anyString(), eq("EXTENSION"), eq("mock-chat"),
                eq(10), eq(5), eq(new BigDecimal("2")), eq(new BigDecimal("8")),
                anyInt(), any(), eq(false), isNull()
        )).thenReturn(new RecordedUsage(10, 5, 15, new BigDecimal("0.10"), "CNY", false));

        service.streamPage(7L, "extension", pageRequest(), emitter, reservation);

        verify(chatClient).stream(anyList(), any(Consumer.class), any(BooleanSupplier.class));
        verify(usageService).recordChat(
                eq(7L), anyString(), eq("EXTENSION"), eq("mock-chat"),
                eq(10), eq(5), eq(new BigDecimal("2")), eq(new BigDecimal("8")),
                anyInt(), any(), eq(false), isNull());
        verify(usageService).releaseChat(reservation);
        verify(streamRegistry).unregister(anyString());
        assertTrue(emitter.completed);
        assertTrue(emitter.builders.size() >= 4);
    }

    @Test
    void streamPageRecordsFailureAndErrorEvent() {
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();
        when(chatClient.model()).thenReturn("mock-chat");
        when(chatClient.stream(anyList(), any(Consumer.class), any(BooleanSupplier.class)))
                .thenThrow(new ChatException("AI_FAILED", "模型失败"));

        service.streamPage(7L, "web", pageRequest(), emitter, reservation);

        verify(usageService).recordFailedChat(
                eq(7L), anyString(), eq("WEB"), eq("mock-chat"), eq("AI_FAILED"),
                anyInt(), isNull());
        verify(usageService, never()).recordChat(
                anyLong(), anyString(), anyString(), anyString(), anyInt(), anyInt(),
                any(), any(), anyInt(), any(), anyBoolean(), any());
        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertTrue(emitter.builders.size() >= 2);
    }

    @Test
    void streamPageAbortDoesNotRecordFailure() {
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();
        when(chatClient.model()).thenReturn("mock-chat");
        when(chatClient.stream(anyList(), any(Consumer.class), any(BooleanSupplier.class)))
                .thenThrow(new ChatException("ABORTED", "客户端已断开"));

        service.streamPage(7L, "web", pageRequest(), emitter, reservation);

        verify(usageService, never()).recordFailedChat(
                anyLong(), anyString(), anyString(), anyString(), anyString(), anyInt(), any());
        verify(usageService, never()).recordChat(
                anyLong(), anyString(), anyString(), anyString(), anyInt(), anyInt(),
                any(), any(), anyInt(), any(), anyBoolean(), any());
        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertEquals(1, emitter.builders.size());
    }

    @Test
    void busyExecutorReleasesReservation() {
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();
        Executor rejecting = (command) -> {
            throw new IllegalStateException("busy");
        };
        ChatServiceImpl busyService = new ChatServiceImpl(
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
                rejecting
        );

        busyService.streamPage(7L, "web", pageRequest(), emitter, reservation);

        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertTrue(emitter.builders.size() >= 1);
    }

    @Test
    void streamBusyExecutorReleasesReservation() {
        RecordingEmitter emitter = new RecordingEmitter();
        ChatReservation reservation = reservation();
        ChatServiceImpl busyService = new ChatServiceImpl(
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
                (command) -> {
                    throw new IllegalStateException("busy");
                }
        );
        ChatStreamRequest request = new ChatStreamRequest(
                null, new ChatStreamRequest.Scope("ALL", null), "question", null);

        busyService.stream(7L, "WEB", request, emitter, reservation);

        verify(usageService).releaseChat(reservation);
        assertTrue(emitter.completed);
        assertTrue(emitter.builders.size() >= 1);
    }

    @Test
    void feedbackRejectsOtherUsersAndNonAssistantMessages() {
        when(messageMapper.findByIdAndUser(1L, 7L)).thenReturn(null);
        BizException missing = org.junit.jupiter.api.Assertions.assertThrows(
                BizException.class,
                () -> service.feedback(7L, 1L, new MessageFeedbackRequest("UP", "good")));
        assertEquals(ErrorCode.NOT_FOUND, missing.getErrorCode());

        MessageEntity userMessage = new MessageEntity();
        userMessage.setRole("USER");
        when(messageMapper.findByIdAndUser(2L, 7L)).thenReturn(userMessage);
        BizException invalid = org.junit.jupiter.api.Assertions.assertThrows(
                BizException.class,
                () -> service.feedback(7L, 2L, new MessageFeedbackRequest("UP", "good")));
        assertEquals(ErrorCode.VALIDATION_ERROR, invalid.getErrorCode());
    }

    @Test
    void feedbackUpsertsAssistantRating() {
        MessageEntity message = new MessageEntity();
        message.setRole("ASSISTANT");
        when(messageMapper.findByIdAndUser(3L, 7L)).thenReturn(message);

        service.feedback(7L, 3L, new MessageFeedbackRequest("DOWN", "not useful"));

        ArgumentCaptor<MessageFeedbackEntity> captor =
                ArgumentCaptor.forClass(MessageFeedbackEntity.class);
        verify(feedbackMapper).upsert(captor.capture());
        assertEquals(3L, captor.getValue().getMessageId());
        assertEquals(7L, captor.getValue().getUserId());
        assertEquals("DOWN", captor.getValue().getRating());
        assertEquals("not useful", captor.getValue().getComment());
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
