package com.shiye.user.common.ai.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.ai.ModelConfig;
import com.shiye.user.common.ai.config.RuntimeModelConfigService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeepSeekChatClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RuntimeModelConfigService modelConfig = mock(RuntimeModelConfigService.class);
    private final Queue<ResponseSpec> responses = new ConcurrentLinkedQueue<>();
    private final List<CapturedRequest> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private int port;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8);
            requests.add(new CapturedRequest(
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Accept"), body));
            ResponseSpec spec = responses.poll();
            if (spec == null) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
                return;
            }
            byte[] bytes = spec.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", spec.contentType());
            exchange.sendResponseHeaders(spec.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void stubConfig(String apiKey) {
        when(modelConfig.chat()).thenReturn(new ModelConfig.Chat(
                "http://127.0.0.1:" + port,
                apiKey,
                "deepseek-chat",
                2000,
                0.25,
                new BigDecimal("2.0"),
                new BigDecimal("8.0")
        ));
    }

    private DeepSeekChatClient client() {
        return new DeepSeekChatClient(objectMapper, modelConfig, 5000);
    }

    private void enqueue(int status, String contentType, String body) {
        responses.add(new ResponseSpec(status, contentType, body));
    }

    private List<ChatMessage> messages() {
        return List.of(
                new ChatMessage("system", "you are helpful"),
                new ChatMessage("user", "你好 world"));
    }

    @Test
    void readsModelConfigurationAndResolvesOverrides() {
        stubConfig("sk-test");

        DeepSeekChatClient client = client();

        assertEquals("deepseek-chat", client.model());
        assertEquals("deepseek-chat", client.resolveModel(null));
        assertEquals("deepseek-chat", client.resolveModel("   "));
        assertEquals("override", client.resolveModel(" override "));
        assertTrue(client.isConfigured());
        assertEquals(new BigDecimal("2.0"), client.inputPrice());
        assertEquals(new BigDecimal("8.0"), client.outputPrice());

        stubConfig("");
        assertFalse(client.isConfigured());
    }

    @Test
    void streamSendsRequestAndParsesDeltasUsageAndFinishReason() {
        stubConfig("sk-test");
        enqueue(200, "text/event-stream", String.join("\n",
                "data: {\"choices\":[{\"delta\":{\"content\":\"你\"},\"finish_reason\":null}]}",
                "",
                "data: {\"choices\":[{\"delta\":{\"content\":\"好\"},\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}",
                "",
                "data: [DONE]",
                ""));
        List<String> deltas = new ArrayList<>();

        ChatCompletionResult result = client().stream(messages(), deltas::add, () -> false);

        assertEquals(List.of("你", "好"), deltas);
        assertEquals(10, result.promptTokens());
        assertEquals(5, result.completionTokens());
        assertEquals(15, result.totalTokens());
        assertFalse(result.estimated());
        assertEquals("stop", result.finishReason());
        CapturedRequest request = requests.get(0);
        assertEquals("Bearer sk-test", request.authorization());
        assertEquals("text/event-stream", request.accept());
        assertTrue(request.body().contains("\"model\":\"deepseek-chat\""));
        assertTrue(request.body().contains("\"stream\":true"));
        assertTrue(request.body().contains("\"stream_options\":{\"include_usage\":true}"));
        assertTrue(request.body().contains("\"role\":\"system\""));
        assertTrue(request.body().contains("你好 world"));
    }

    @Test
    void streamRetriesWithoutStreamOptionsOnBadRequestAndEstimatesTokens() {
        stubConfig("sk-test");
        enqueue(400, "application/json", "{}");
        enqueue(200, "text/event-stream",
                "data: {\"choices\":[{\"delta\":{\"content\":\"hi\"},\"finish_reason\":\"stop\"}]}\n\n"
                        + "data: [DONE]\n\n");

        ChatCompletionResult result = client().stream(messages(), delta -> { }, () -> false);

        assertEquals(2, requests.size());
        assertTrue(requests.get(0).body().contains("stream_options"));
        assertFalse(requests.get(1).body().contains("stream_options"));
        assertTrue(result.estimated());
        assertEquals(result.promptTokens() + result.completionTokens(), result.totalTokens());
        assertEquals("stop", result.finishReason());
    }

    @Test
    void streamRejectsMissingKeyNonOkCancelledAndMalformedFrames() {
        stubConfig("");
        ChatException missing = assertThrows(ChatException.class,
                () -> client().stream(messages(), delta -> { }, () -> false));
        assertEquals("AI_NOT_CONFIGURED", missing.getCode());
        assertTrue(requests.isEmpty());

        stubConfig("sk-test");
        enqueue(503, "text/plain", "unavailable");
        ChatException unavailable = assertThrows(ChatException.class,
                () -> client().stream(messages(), delta -> { }, () -> false));
        assertEquals("AI_UNAVAILABLE", unavailable.getCode());
        assertTrue(unavailable.getMessage().contains("503"));

        enqueue(200, "text/event-stream",
                "data: {\"choices\":[{\"delta\":{\"content\":\"x\"}}]}\n\n");
        ChatException aborted = assertThrows(ChatException.class,
                () -> client().stream(messages(), delta -> { }, () -> true));
        assertEquals("ABORTED", aborted.getCode());

        enqueue(200, "text/event-stream", "data: {bad json\n\n");
        ChatException broken = assertThrows(ChatException.class,
                () -> client().stream(messages(), delta -> { }, () -> false));
        assertEquals("AI_UNAVAILABLE", broken.getCode());
    }

    @Test
    void completeParsesContentUsageAndClampsTokens() {
        stubConfig("sk-test");
        enqueue(200, "application/json",
                "{\"choices\":[{\"message\":{\"content\":\"summary\"},\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":20,\"completion_tokens\":10,"
                        + "\"total_tokens\":30}}");

        ChatCompletion completion = client().complete(messages(), 10, false, " override ");

        assertEquals("summary", completion.content());
        assertEquals(20, completion.promptTokens());
        assertEquals(10, completion.completionTokens());
        assertEquals(30, completion.totalTokens());
        assertFalse(completion.estimated());
        assertEquals("stop", completion.finishReason());
        CapturedRequest request = requests.get(0);
        assertTrue(request.body().contains("\"model\":\"override\""));
        assertTrue(request.body().contains("\"max_tokens\":64"));
        assertTrue(request.body().contains("\"stream\":false"));
        assertFalse(request.body().contains("response_format"));
    }

    @Test
    void completeWithoutModelOverrideUsesConfiguredModelAndRetriesJsonMode() {
        stubConfig("sk-test");
        enqueue(200, "application/json",
                "{\"choices\":[{\"message\":{\"content\":\"plain\"},\"finish_reason\":\"stop\"}]}");
        enqueue(400, "application/json", "{}");
        enqueue(200, "application/json",
                "{\"choices\":[{\"message\":{\"content\":\"{\\\"a\\\":1}\"},"
                        + "\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":3,\"total_tokens\":8}}");

        DeepSeekChatClient client = client();
        ChatCompletion plain = client.complete(messages(), 128, false);
        ChatCompletion json = client.complete(messages(), 256, true, null);

        assertTrue(plain.estimated());
        assertEquals("plain", plain.content());
        assertTrue(plain.totalTokens() > 0);
        assertTrue(requests.get(0).body().contains("\"model\":\"deepseek-chat\""));
        assertTrue(requests.get(1).body().contains("\"response_format\":{\"type\":\"json_object\"}"));
        assertFalse(requests.get(2).body().contains("response_format"));
        assertEquals("{\"a\":1}", json.content());
        assertEquals(8, json.totalTokens());
        assertFalse(json.estimated());
    }

    @Test
    void completeRejectsMissingKeyNonOkAndBadJson() {
        stubConfig("");
        ChatException missing = assertThrows(ChatException.class,
                () -> client().complete(messages(), 100, false));
        assertEquals("AI_NOT_CONFIGURED", missing.getCode());

        stubConfig("sk-test");
        enqueue(401, "application/json", "{\"error\":\"unauthorized\"}");
        ChatException status = assertThrows(ChatException.class,
                () -> client().complete(messages(), 100, false, null));
        assertEquals("AI_UNAVAILABLE", status.getCode());

        enqueue(200, "application/json", "not json");
        ChatException badJson = assertThrows(ChatException.class,
                () -> client().complete(messages(), 100, false, null));
        assertEquals("AI_BAD_RESPONSE", badJson.getCode());
    }

    private record ResponseSpec(int status, String contentType, String body) {
    }

    private record CapturedRequest(String authorization, String accept, String body) {
    }
}
