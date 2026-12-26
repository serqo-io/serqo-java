/*
 * Offline unit tests for SerqoClient and SerqoException. Each test starts a
 * local loopback HttpServer (com.sun.net.httpserver) that records requests and
 * replays queued stub responses, so no external network or real API access is
 * involved.
 */
package io.serqo.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SerqoClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String API_KEY = "test-api-key";

    private HttpServer server;
    private String baseUrl;
    private final List<RecordedRequest> requests = new ArrayList<>();
    private final Queue<StubResponse> responses = new ConcurrentLinkedQueue<>();

    /** Runnable body for the loopback server handler that records every request. */
    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name, List.copyOf(values)));
        requests.add(new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), body, headers));

        StubResponse response = responses.poll();
        if (response == null) {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
            return;
        }
        response.headers.forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
        if (response.body == null || response.body.isEmpty()) {
            exchange.sendResponseHeaders(response.status, -1);
            exchange.close();
            return;
        }
        byte[] bytes = response.body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(response.status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
        exchange.close();
    }

    private void enqueue(int status, String body) {
        enqueue(status, body, Map.of());
    }

    private void enqueue(int status, String body, Map<String, String> headers) {
        responses.add(new StubResponse(status, body, headers));
    }

    private SerqoClient client() {
        return new SerqoClient(API_KEY, baseUrl, Duration.ofSeconds(5));
    }

    private static final class StubResponse {
        final int status;
        final String body;
        final Map<String, String> headers;

        StubResponse(int status, String body, Map<String, String> headers) {
            this.status = status;
            this.body = body;
            this.headers = headers;
        }
    }

    private static final class RecordedRequest {
        final String method;
        final String path;
        final String body;
        final Map<String, List<String>> headers;

        RecordedRequest(String method, String path, String body, Map<String, List<String>> headers) {
            this.method = method;
            this.path = path;
            this.body = body;
            this.headers = headers;
        }

        String header(String name) {
            List<String> values = headers.get(name);
            return values == null || values.isEmpty() ? null : values.get(0);
        }
    }

    @Test
    void searchPostsJsonWithApiKeyAndIdempotencyKey() throws Exception {
        enqueue(200, "{\"success\":true,\"requestId\":\"req_search\",\"data\":{\"results\":[{\"title\":\"Serqo\"}]}}");
        enqueue(200, "{\"success\":true,\"requestId\":\"req_search_2\",\"data\":{\"results\":[]}}");

        // Include a trailing slash to verify the base URL is normalized.
        SerqoClient client = new SerqoClient(API_KEY, baseUrl + "/", Duration.ofSeconds(5));
        JsonNode response = client.search(Map.of("q", "espresso machines", "engine", "google"), "idem-1");

        assertEquals("req_search", response.path("requestId").asText());
        assertEquals("Serqo", response.path("data").path("results").get(0).path("title").asText());

        RecordedRequest first = requests.get(0);
        assertEquals("POST", first.method);
        assertEquals("/v1/search", first.path);
        assertEquals(API_KEY, first.header("x-api-key"));
        assertEquals("idem-1", first.header("Idempotency-Key"));
        assertEquals("application/json", first.header("Content-Type"));
        assertEquals("application/json", first.header("Accept"));
        JsonNode sent = JSON.readTree(first.body);
        assertEquals("espresso machines", sent.path("q").asText());
        assertEquals("google", sent.path("engine").asText());

        // The overload without an idempotency key must not send the header.
        client.search(Map.of("q", "second query"));
        RecordedRequest second = requests.get(1);
        assertEquals("POST", second.method);
        assertEquals("/v1/search", second.path);
        assertNull(second.header("Idempotency-Key"));
        assertEquals(API_KEY, second.header("x-api-key"));
        assertEquals("second query", JSON.readTree(second.body).path("q").asText());
    }

    @Test
    void autocompletePostsToAutocompleteEndpoint() throws Exception {
        enqueue(200, "{\"success\":true,\"requestId\":\"req_ac\",\"data\":{\"suggestions\":[{\"text\":\"artificial intelligence\"}]}}");

        JsonNode response = client().autocomplete(Map.of("q", "artificial intell", "engine", "google"), "idem-ac");

        assertEquals("artificial intelligence", response.path("data").path("suggestions").get(0).path("text").asText());
        RecordedRequest request = requests.get(0);
        assertEquals("POST", request.method);
        assertEquals("/v1/autocomplete", request.path);
        assertEquals(API_KEY, request.header("x-api-key"));
        assertEquals("idem-ac", request.header("Idempotency-Key"));
        assertEquals("application/json", request.header("Content-Type"));
        JsonNode sent = JSON.readTree(request.body);
        assertEquals("artificial intell", sent.path("q").asText());
        assertEquals("google", sent.path("engine").asText());
    }

    @Test
    void enginesAndMeAuthenticateWhileHealthDoesNot() {
        enqueue(200, "{\"success\":true,\"requestId\":\"req_engines\",\"data\":{\"engines\":[]}}");
        enqueue(200, "{\"success\":true,\"requestId\":\"req_me\",\"data\":{\"plan\":\"free\"}}");
        enqueue(200, "{\"success\":true,\"requestId\":\"req_health\",\"data\":{\"status\":\"ok\"}}");

        SerqoClient client = client();
        assertEquals("req_engines", client.engines().path("requestId").asText());
        assertEquals("req_me", client.me().path("requestId").asText());
        assertEquals("req_health", client.health().path("requestId").asText());

        RecordedRequest engines = requests.get(0);
        assertEquals("GET", engines.method);
        assertEquals("/v1/engines", engines.path);
        assertEquals(API_KEY, engines.header("x-api-key"));

        RecordedRequest me = requests.get(1);
        assertEquals("GET", me.method);
        assertEquals("/v1/me", me.path);
        assertEquals(API_KEY, me.header("x-api-key"));

        RecordedRequest health = requests.get(2);
        assertEquals("GET", health.method);
        assertEquals("/v1/health", health.path);
        assertNull(health.header("x-api-key"));
    }

    @Test
    void successfulStatusWithFalseSuccessThrowsIllegalStateException() {
        enqueue(200, "{\"success\":false,\"requestId\":\"req_false\"}");

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> client().engines());
        assertEquals("Serqo API returned an unsuccessful response", error.getMessage());
    }

    @Test
    void errorEnvelopeMapsAllFieldsAndPrefersBodyRequestId() {
        enqueue(429, "{\"success\":false,\"requestId\":\"req_body\","
                + "\"error\":{\"code\":\"RATE_LIMITED\",\"message\":\"Too many requests\","
                + "\"retryable\":true,\"retryAfterMs\":1500,\"details\":{\"limit\":10}}}",
                Map.of("x-request-id", "req_header"));

        SerqoException error = assertThrows(SerqoException.class, () -> client().search(Map.of("q", "x")));

        assertEquals(429, error.getStatus());
        assertEquals("RATE_LIMITED", error.getCode());
        assertEquals("Too many requests", error.getMessage());
        assertEquals("req_body", error.getRequestId());
        assertTrue(error.isRetryable());
        assertEquals(1500, error.getRetryAfterMs());
        assertNotNull(error.getDetails());
        assertEquals(10, error.getDetails().path("limit").asInt());
    }

    @Test
    void errorEnvelopeFallsBackToHeaderRequestId() {
        enqueue(400, "{\"success\":false,\"error\":{\"code\":\"INVALID_ARGUMENT\",\"message\":\"q is required\"}}",
                Map.of("x-request-id", "req_header_fallback"));

        SerqoException error = assertThrows(SerqoException.class, () -> client().search(Map.of()));

        assertEquals(400, error.getStatus());
        assertEquals("INVALID_ARGUMENT", error.getCode());
        assertEquals("q is required", error.getMessage());
        assertEquals("req_header_fallback", error.getRequestId());
        assertFalse(error.isRetryable());
        assertNull(error.getRetryAfterMs());
        assertNull(error.getDetails());
    }

    @Test
    void nonJsonErrorResponseKeepsHttpStatusAndRequestIdWithoutLeakingBody() {
        enqueue(502, "<html><body>Bad Gateway internal-token</body></html>", Map.of("x-request-id", "req_gateway"));
        enqueue(503, "", Map.of());

        SerqoClient client = client();
        SerqoException gateway = assertThrows(SerqoException.class, () -> client.search(Map.of("q", "x")));

        assertEquals(502, gateway.getStatus());
        assertEquals(SerqoClient.FALLBACK_ERROR_CODE, gateway.getCode());
        assertEquals("req_gateway", gateway.getRequestId());
        assertFalse(gateway.isRetryable());
        assertNull(gateway.getRetryAfterMs());
        assertNull(gateway.getDetails());
        assertTrue(gateway.getMessage().contains("502"));
        assertFalse(gateway.getMessage().contains("internal-token"));

        SerqoException empty = assertThrows(SerqoException.class, () -> client.search(Map.of("q", "x")));

        assertEquals(503, empty.getStatus());
        assertEquals(SerqoClient.FALLBACK_ERROR_CODE, empty.getCode());
        assertNull(empty.getRequestId());
        assertFalse(empty.isRetryable());
        assertNull(empty.getRetryAfterMs());
        assertNull(empty.getDetails());
        assertTrue(empty.getMessage().contains("503"));
    }

    @Test
    void nonJsonOrEmptySuccessResponseThrowsIllegalStateException() {
        enqueue(200, "<html><body>Gateway OK</body></html>");
        enqueue(200, "");
        enqueue(200, "[1,2,3]");

        SerqoClient client = client();
        assertThrows(IllegalStateException.class, () -> client.search(Map.of("q", "x")));
        assertThrows(IllegalStateException.class, () -> client.search(Map.of("q", "x")));
        assertThrows(IllegalStateException.class, () -> client.search(Map.of("q", "x")));
    }

    @Test
    void constructorRejectsInvalidArguments() {
        Duration timeout = Duration.ofSeconds(5);

        assertThrows(IllegalArgumentException.class, () -> new SerqoClient(null));
        assertThrows(IllegalArgumentException.class, () -> new SerqoClient("   "));
        assertThrows(IllegalArgumentException.class, () -> new SerqoClient(API_KEY, "", timeout));
        assertThrows(IllegalArgumentException.class, () -> new SerqoClient(API_KEY, "   ", timeout));
        assertThrows(IllegalArgumentException.class, () -> new SerqoClient(API_KEY, "ftp://example.com", timeout));
        assertThrows(IllegalArgumentException.class, () -> new SerqoClient(API_KEY, "not a url", timeout));
        assertThrows(IllegalArgumentException.class, () -> new SerqoClient(API_KEY, baseUrl, null));
        assertThrows(IllegalArgumentException.class, () -> new SerqoClient(API_KEY, baseUrl, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new SerqoClient(API_KEY, baseUrl, Duration.ofSeconds(-1)));
    }
}
