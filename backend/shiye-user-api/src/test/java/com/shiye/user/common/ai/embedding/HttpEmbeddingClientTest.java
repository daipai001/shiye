package com.shiye.user.common.ai.embedding;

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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HttpEmbeddingClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RuntimeModelConfigService modelConfig = mock(RuntimeModelConfigService.class);
    private final Queue<ResponseSpec> responses = new ConcurrentLinkedQueue<>();
    private final List<CapturedRequest> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private int port;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/embeddings", exchange -> {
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
            byte[] bytes = spec.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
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

    @Test
    void rejectsMissingApiKeyAndReturnsEmptyForNoTexts() {
        stubConfig("", 3);
        EmbeddingException missing = assertThrows(EmbeddingException.class,
                () -> client().embed(List.of("hello")));
        assertEquals("EMBEDDING_NOT_CONFIGURED", missing.getCode());

        stubConfig("test-key", 3);
        assertTrue(client().embed(List.of()).isEmpty());
        assertTrue(requests.isEmpty());
    }

    @Test
    void postsBatchParsesVectorsAndDelegatesMetadata() {
        stubConfig("test-key", 3);
        responses.add(new ResponseSpec(200,
                "{\"data\":[{\"embedding\":[3.0,4.0,0.0]},{\"embedding\":[1.0,0.0,1.0]}]}"));

        List<float[]> vectors = client().embed(List.of("hello", "world"));

        assertEquals(2, vectors.size());
        assertArrayEquals(new float[]{3.0f, 4.0f, 0.0f}, vectors.get(0), 0.0001f);
        assertArrayEquals(new float[]{1.0f, 0.0f, 1.0f}, vectors.get(1), 0.0001f);
        assertEquals(1, requests.size());
        CapturedRequest request = requests.get(0);
        assertEquals("Bearer test-key", request.authorization());
        assertEquals("application/json", request.contentType());
        assertTrue(request.body().contains("\"model\":\"bge-m3\""));
        assertTrue(request.body().contains("\"encoding_format\":\"float\""));
        assertTrue(request.body().contains("\"input\":[\"hello\",\"world\"]"));
        assertEquals("bge-m3", client().model());
        assertEquals(3, client().dimension());
    }

    @Test
    void mapsHttpAndPayloadErrorsToEmbeddingExceptions() {
        stubConfig("test-key", 3);
        HttpEmbeddingClient client = client();

        responses.add(new ResponseSpec(502, "bad gateway"));
        assertEquals("EMBEDDING_HTTP_ERROR",
                assertThrows(EmbeddingException.class,
                        () -> client.embed(List.of("hello"))).getCode());

        responses.add(new ResponseSpec(200, "{\"data\":[]}"));
        assertEquals("EMBEDDING_BAD_RESPONSE",
                assertThrows(EmbeddingException.class,
                        () -> client.embed(List.of("hello"))).getCode());

        responses.add(new ResponseSpec(200, "{\"data\":[{\"embedding\":[1.0,2.0]}]}"));
        assertEquals("EMBEDDING_BAD_DIMENSION",
                assertThrows(EmbeddingException.class,
                        () -> client.embed(List.of("hello"))).getCode());

        responses.add(new ResponseSpec(200, "not-json"));
        assertEquals("EMBEDDING_FAILED",
                assertThrows(EmbeddingException.class,
                        () -> client.embed(List.of("hello"))).getCode());
    }

    @Test
    void mapsConnectionFailureToEmbeddingFailed() {
        when(modelConfig.embedding()).thenReturn(new ModelConfig.Embedding(
                "http", "http://127.0.0.1:1", "test-key", "bge-m3", 3, 16));

        EmbeddingException ex = assertThrows(EmbeddingException.class,
                () -> client().embed(List.of("hello")));

        assertEquals("EMBEDDING_FAILED", ex.getCode());
        assertNotNull(ex.getCause());
    }

    private void stubConfig(String apiKey, int dimension) {
        when(modelConfig.embedding()).thenReturn(new ModelConfig.Embedding(
                "http", "http://127.0.0.1:" + port, apiKey, "bge-m3", dimension, 16));
    }

    private HttpEmbeddingClient client() {
        return new HttpEmbeddingClient(objectMapper, modelConfig, 5000);
    }

    private record ResponseSpec(int status, String body) {
    }

    private record CapturedRequest(String authorization, String contentType, String body) {
    }
}
