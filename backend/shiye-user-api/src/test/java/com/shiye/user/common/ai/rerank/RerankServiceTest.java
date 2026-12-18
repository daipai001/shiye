package com.shiye.user.common.ai.rerank;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiye.common.ai.ModelConfig;
import com.shiye.user.common.ai.config.RuntimeModelConfigService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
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

class RerankServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RuntimeModelConfigService modelConfig = mock(RuntimeModelConfigService.class);
    private final Queue<ResponseSpec> responses = new ConcurrentLinkedQueue<>();
    private final List<CapturedRequest> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private int port;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/rerank", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8);
            requests.add(new CapturedRequest(
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    body));
            ResponseSpec spec = responses.poll();
            if (spec == null) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
                return;
            }
            if (spec.delayMs() > 0) {
                try {
                    Thread.sleep(spec.delayMs());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                byte[] bytes = spec.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(spec.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (IOException ignored) {
                // client may have timed out
            } finally {
                exchange.close();
            }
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

    private void stubConfig(boolean enabled, String apiKey) {
        stubConfig(enabled, apiKey, "http://127.0.0.1:" + port);
    }

    private void stubConfig(boolean enabled, String apiKey, String baseUrl) {
        when(modelConfig.rerank()).thenReturn(new ModelConfig.Rerank(
                enabled, baseUrl, apiKey, "bge-reranker-v2-m3"));
    }

    private RerankService service() {
        return new RerankService(objectMapper, modelConfig, 2, 5000);
    }

    private RerankService service(int topN, long timeoutMs) {
        return new RerankService(objectMapper, modelConfig, topN, timeoutMs);
    }

    private void enqueue(int status, String body) {
        responses.add(new ResponseSpec(status, body, 0));
    }

    @Test
    void enabledAndModelReflectConfiguration() {
        stubConfig(true, "sk-test");
        RerankService service = service();
        assertTrue(service.isEnabled());
        assertEquals("bge-reranker-v2-m3", service.model());

        stubConfig(false, "sk-test");
        assertFalse(service.isEnabled());
        stubConfig(true, "");
        assertFalse(service.isEnabled());
    }

    @Test
    void rerankRejectsNotConfiguredAndReturnsEmptyForNoDocuments() {
        stubConfig(false, "sk-test");
        RerankException disabled = assertThrows(RerankException.class,
                () -> service().rerank("query", List.of("doc")));
        assertEquals("RERANK_NOT_CONFIGURED", disabled.getCode());

        stubConfig(true, "");
        RerankException missingKey = assertThrows(RerankException.class,
                () -> service().rerank("query", List.of("doc")));
        assertEquals("RERANK_NOT_CONFIGURED", missingKey.getCode());

        stubConfig(true, "sk-test");
        RerankResult nullDocs = service().rerank("query", null);
        RerankResult emptyDocs = service().rerank("query", List.of());
        assertTrue(nullDocs.items().isEmpty());
        assertEquals(0, nullDocs.inputTokens());
        assertEquals(0, nullDocs.latencyMs());
        assertTrue(emptyDocs.items().isEmpty());
        assertTrue(requests.isEmpty());
    }

    @Test
    void rerankParsesSortsScoresTokensAndClampsTopN() {
        stubConfig(true, "sk-test");
        enqueue(200, "{\"results\":["
                + "{\"index\":0,\"relevance_score\":0.2},"
                + "{\"index\":2,\"relevance_score\":0.9},"
                + "{\"index\":5,\"relevance_score\":0.99},"
                + "{\"index\":-1,\"relevance_score\":0.8}"
                + "],\"meta\":{\"tokens\":{\"input_tokens\":123}}}");

        RerankResult result = service().rerank("query", List.of("doc a", "doc b", "doc c"));

        assertEquals(2, result.items().size());
        assertEquals(2, result.items().get(0).index());
        assertEquals(0.9, result.items().get(0).score(), 0.0001);
        assertEquals(0, result.items().get(1).index());
        assertEquals(0.2, result.items().get(1).score(), 0.0001);
        assertEquals(123, result.inputTokens());
        assertTrue(result.latencyMs() >= 0);
        CapturedRequest request = requests.get(0);
        assertEquals("Bearer sk-test", request.authorization());
        assertEquals("application/json", request.contentType());
        assertTrue(request.body().contains("\"model\":\"bge-reranker-v2-m3\""));
        assertTrue(request.body().contains("\"query\":\"query\""));
        assertTrue(request.body().contains("\"top_n\":2"));
        assertTrue(request.body().contains("\"return_documents\":false"));
        assertTrue(request.body().contains("doc c"));
    }

    @Test
    void rerankDefaultsMissingScoreAndTokens() {
        stubConfig(true, "sk-test");
        enqueue(200, "{\"results\":[{\"index\":0}]}");

        RerankResult result = service().rerank("query", List.of("doc"));

        assertEquals(1, result.items().size());
        assertEquals(0, result.items().get(0).index());
        assertEquals(0.0, result.items().get(0).score(), 0.0001);
        assertEquals(0, result.inputTokens());
    }

    @Test
    void rerankHandlesHttpErrorBadResponseAndMalformedJson() {
        stubConfig(true, "sk-test");
        enqueue(500, "error");
        enqueue(200, "{\"foo\":\"bar\"}");
        enqueue(200, "not json");
        RerankService service = service();

        RerankException http = assertThrows(RerankException.class,
                () -> service.rerank("query", List.of("doc")));
        assertEquals("RERANK_HTTP_ERROR", http.getCode());
        assertTrue(http.getMessage().contains("500"));

        RerankException bad = assertThrows(RerankException.class,
                () -> service.rerank("query", List.of("doc")));
        assertEquals("RERANK_BAD_RESPONSE", bad.getCode());

        RerankException malformed = assertThrows(RerankException.class,
                () -> service.rerank("query", List.of("doc")));
        assertEquals("RERANK_FAILED", malformed.getCode());
    }

    @Test
    void rerankHandlesTimeoutAndConnectionFailure() {
        stubConfig(true, "sk-test");
        responses.add(new ResponseSpec(200, "{\"results\":[]}", 1600));
        RerankException timeout = assertThrows(RerankException.class,
                () -> service(20, 1000).rerank("query", List.of("doc")));
        assertEquals("RERANK_TIMEOUT", timeout.getCode());

        stubConfig(true, "sk-test", "http://127.0.0.1:1");
        RerankException failed = assertThrows(RerankException.class,
                () -> service().rerank("query", List.of("doc")));
        assertEquals("RERANK_FAILED", failed.getCode());
    }

    private record ResponseSpec(int status, String body, long delayMs) {
    }

    private record CapturedRequest(String authorization, String contentType, String body) {
    }
}
