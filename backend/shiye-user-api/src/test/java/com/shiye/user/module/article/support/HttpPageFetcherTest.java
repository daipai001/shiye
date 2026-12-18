package com.shiye.user.module.article.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

class HttpPageFetcherTest {

    private HttpServer server;
    private int port;
    private final AtomicReference<String> lastUserAgent = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        byte[] html = "<html>ok</html>".getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                lastUserAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
                String path = exchange.getRequestURI().getPath();
                switch (path) {
                    case "/ok" -> send(exchange, 200, "text/html; charset=UTF-8", html);
                    case "/no-type" -> {
                        exchange.sendResponseHeaders(200, html.length);
                        exchange.getResponseBody().write(html);
                        exchange.close();
                    }
                    case "/xhtml" -> send(exchange, 200, "application/xhtml+xml", html);
                    case "/redirect" -> redirect(exchange, 302, "/ok");
                    case "/loop" -> redirect(exchange, 302, "/loop");
                    case "/no-location" -> exchange.sendResponseHeaders(302, -1);
                    case "/status500" -> send(exchange, 500, "text/plain", "error".getBytes());
                    case "/binary" -> send(exchange, 200, "image/png", new byte[] { 1, 2, 3 });
                    case "/large-header" -> send(exchange, 200, "text/html", new byte[2000]);
                    case "/large-stream" -> {
                        exchange.getResponseHeaders().add("Content-Type", "text/html");
                        exchange.sendResponseHeaders(200, 0);
                        for (int i = 0; i < 8; i++) {
                            exchange.getResponseBody().write(new byte[250]);
                        }
                        exchange.close();
                    }
                    default -> send(exchange, 404, "text/plain", "missing".getBytes());
                }
            } catch (IOException ignored) {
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

    private void send(HttpExchange exchange, int status, String contentType, byte[] body)
            throws IOException {
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private void redirect(HttpExchange exchange, int status, String location) throws IOException {
        exchange.getResponseHeaders().add("Location", location);
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    private FetchedPage safeFetch(String url) {
        try (MockedStatic<UrlSafetyChecker> ignored = mockStatic(UrlSafetyChecker.class)) {
            return new HttpPageFetcher(5, 5242880).fetch(url);
        }
    }

    private IngestException safeFetchError(String url) {
        try (MockedStatic<UrlSafetyChecker> ignored = mockStatic(UrlSafetyChecker.class)) {
            return assertThrows(IngestException.class,
                    () -> new HttpPageFetcher(5, 5242880).fetch(url));
        }
    }

    @Test
    void fetchReturnsHtmlPageAndFollowsRelativeRedirect() {
        FetchedPage page = safeFetch(baseUrl() + "/ok");

        assertArrayEquals("<html>ok</html>".getBytes(StandardCharsets.UTF_8), page.body());
        assertEquals("text/html; charset=utf-8", page.contentType());
        assertEquals(baseUrl() + "/ok", page.finalUrl());
        assertTrue(lastUserAgent.get().contains("ShiYeBot"));

        FetchedPage redirected = safeFetch(baseUrl() + "/redirect");
        assertEquals("<html>ok</html>", new String(redirected.body(), StandardCharsets.UTF_8));
        assertEquals(baseUrl() + "/ok", redirected.finalUrl());

        FetchedPage xhtml = safeFetch(baseUrl() + "/xhtml");
        assertEquals("application/xhtml+xml", xhtml.contentType());
    }

    @Test
    void fetchAllowsBlankContentType() {
        FetchedPage page = safeFetch(baseUrl() + "/no-type");

        assertEquals("", page.contentType());
        assertEquals("<html>ok</html>", new String(page.body(), StandardCharsets.UTF_8));
    }

    @Test
    void fetchRejectsMalformedUrlAndRealLocalhostSafely() {
        HttpPageFetcher fetcher = new HttpPageFetcher(5, 5242880);

        IngestException invalid = assertThrows(IngestException.class,
                () -> fetcher.fetch("http://[bad"));
        assertEquals("INVALID_URL", invalid.getCode());

        IngestException loopback = assertThrows(IngestException.class,
                () -> fetcher.fetch(baseUrl() + "/ok"));
        assertEquals("SSRF_BLOCKED", loopback.getCode());

        IngestException localhost = assertThrows(IngestException.class,
                () -> fetcher.fetch("http://localhost/"));
        assertEquals("SSRF_BLOCKED", localhost.getCode());
    }

    @Test
    void fetchRejectsRedirectWithoutLocationTooManyRedirectsHttpErrorsAndContentType() {
        assertEquals("FETCH_FAILED", safeFetchError(baseUrl() + "/no-location").getCode());
        assertEquals("TOO_MANY_REDIRECTS", safeFetchError(baseUrl() + "/loop").getCode());
        assertEquals("HTTP_500", safeFetchError(baseUrl() + "/status500").getCode());
        assertEquals("UNSUPPORTED_CONTENT_TYPE", safeFetchError(baseUrl() + "/binary").getCode());
    }

    @Test
    void fetchRejectsDeclaredAndStreamedOversizedPages() {
        try (MockedStatic<UrlSafetyChecker> ignored = mockStatic(UrlSafetyChecker.class)) {
            HttpPageFetcher small = new HttpPageFetcher(5, 1024);

            IngestException declared = assertThrows(IngestException.class,
                    () -> small.fetch(baseUrl() + "/large-header"));
            assertEquals("PAGE_TOO_LARGE", declared.getCode());

            IngestException streamed = assertThrows(IngestException.class,
                    () -> small.fetch(baseUrl() + "/large-stream"));
            assertEquals("PAGE_TOO_LARGE", streamed.getCode());
        }
    }

    @Test
    void fetchMapsConnectionFailureToFetchFailed() {
        try (MockedStatic<UrlSafetyChecker> ignored = mockStatic(UrlSafetyChecker.class)) {
            IngestException failed = assertThrows(IngestException.class,
                    () -> new HttpPageFetcher(5, 5242880).fetch("http://127.0.0.1:1/ok"));
            assertEquals("FETCH_FAILED", failed.getCode());
        }
    }
}
