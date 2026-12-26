/*
 * SerqoClient is the public entry point of the Serqo Java SDK. It wraps the
 * Serqo REST endpoints (`/v1/search`, `/v1/autocomplete`, `/v1/engines`,
 * `/v1/me`, `/v1/health`) over java.net.http.HttpClient and maps JSON
 * responses and errors through Jackson. Transport failures are wrapped in
 * IllegalStateException, while structured API failures become SerqoException.
 */
package io.serqo.sdk;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/** Small Java client for the public Serqo Search API. */
public final class SerqoClient {
    private static final String DEFAULT_BASE_URL = "https://api.serqo.io";
    /** Error code used when the API returns a non-2xx response without a Serqo error envelope. */
    static final String FALLBACK_ERROR_CODE = "UNKNOWN_ERROR";

    private final String apiKey;
    private final String baseUrl;
    private final Duration timeout;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    /** Create a client with a 60-second request timeout. Keep the key server-side. */
    public SerqoClient(String apiKey) {
        this(apiKey, DEFAULT_BASE_URL, Duration.ofSeconds(60));
    }

    /**
     * Create a client with a custom API origin and per-request timeout.
     *
     * @param apiKey Serqo API key; must not be null or blank
     * @param baseUrl HTTP or HTTPS origin of the Serqo API; trailing slashes are ignored
     * @param timeout per-request timeout; must be non-null and positive
     * @throws IllegalArgumentException when any argument is invalid
     */
    public SerqoClient(String apiKey, String baseUrl, Duration timeout) {
        if (apiKey == null || apiKey.isBlank()) throw new IllegalArgumentException("apiKey is required");
        this.apiKey = apiKey;
        this.baseUrl = normalizeBaseUrl(baseUrl);
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.timeout = timeout;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        this.mapper = new ObjectMapper();
    }

    /**
     * Validate that the configured base URL is a usable HTTP(S) origin and
     * strip trailing slashes so endpoint paths can be appended directly.
     */
    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("baseUrl is required");
        }
        String trimmed = baseUrl.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("baseUrl must be a valid http or https URL", error);
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null) {
            throw new IllegalArgumentException("baseUrl must be a valid http or https URL");
        }
        return trimmed.replaceAll("/+$", "");
    }

    /** Run one search. Pass an idempotency key only when retrying the same query. */
    public JsonNode search(Map<String, ?> query) {
        return search(query, null);
    }

    /** Run one search with an optional idempotency key for a safe retry. */
    public JsonNode search(Map<String, ?> query, String idempotencyKey) {
        return request("POST", "/v1/search", query, true, idempotencyKey);
    }

    /** Fetch real-time search suggestions or run multi-round keyword expansion. */
    public JsonNode autocomplete(Map<String, ?> query) {
        return autocomplete(query, null);
    }

    /** Fetch real-time search suggestions with an optional idempotency key. */
    public JsonNode autocomplete(Map<String, ?> query, String idempotencyKey) {
        return request("POST", "/v1/autocomplete", query, true, idempotencyKey);
    }

    /** Return the current engine and search-type capability list. */
    public JsonNode engines() { return request("GET", "/v1/engines", null, true, null); }

    /**
     * Return the account snapshot associated with this API key: plan, credit
     * balances, and API limits (`GET /v1/me`). The request is free and does not
     * consume credits. This client returns parsed JSON and does not expose
     * response headers; to read X-Credits-* headers, call the API directly with
     * a raw HTTP client.
     */
    public JsonNode me() { return request("GET", "/v1/me", null, true, null); }

    /** Check the product API process without sending an API key. */
    public JsonNode health() { return request("GET", "/v1/health", null, false, null); }

    /**
     * Execute one HTTP request and decode its response.
     *
     * <p>Flow: build the request headers/body, send it, parse the body as JSON
     * only when possible, and then map the outcome. Non-2xx responses always
     * surface as {@link SerqoException} so callers keep the HTTP status and
     * request ID even when the body is HTML or empty. Successful responses
     * must be JSON objects with {@code success == true}.
     */
    private JsonNode request(String method, String path, Object body, boolean authenticated, String idempotencyKey) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                    .timeout(timeout).header("Accept", "application/json");
            if (authenticated) builder.header("x-api-key", apiKey);
            if (idempotencyKey != null && !idempotencyKey.isBlank()) builder.header("Idempotency-Key", idempotencyKey);
            if (body == null) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            String responseBody = response.body();
            String headerRequestId = response.headers().firstValue("x-request-id").orElse(null);
            JsonNode payload = parseJson(responseBody);
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                throw toApiException(status, payload, headerRequestId);
            }
            // A 2xx response must be a JSON object with success=true; otherwise
            // the gateway answered with an unexpected page or empty payload.
            if (payload == null) {
                throw new IllegalStateException("Serqo API returned an empty or non-JSON response (HTTP " + status + ")");
            }
            if (!payload.isObject()) {
                throw new IllegalStateException("Serqo API returned an unexpected response body (HTTP " + status + ")");
            }
            if (!payload.path("success").asBoolean(false)) {
                throw new IllegalStateException("Serqo API returned an unsuccessful response");
            }
            return payload;
        } catch (IOException error) {
            throw new IllegalStateException("Could not read the Serqo API response", error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Serqo API request was interrupted", error);
        }
    }

    /**
     * Parse a response body as JSON. Empty bodies and non-JSON payloads (for
     * example HTML from a gateway error page) yield null so the HTTP layer
     * details are never lost because of a parse failure.
     */
    private JsonNode parseJson(String body) {
        if (body == null || body.isBlank()) return null;
        try {
            JsonNode node = mapper.readTree(body);
            return node == null || node.isMissingNode() ? null : node;
        } catch (JsonProcessingException error) {
            return null;
        }
    }

    /**
     * Build the exception for a non-2xx response. A Serqo error envelope keeps
     * its structured fields; any other body falls back to an HTTP-only error
     * that never echoes response content.
     */
    private static SerqoException toApiException(int status, JsonNode payload, String headerRequestId) {
        if (payload != null && payload.path("error").isObject()) {
            JsonNode error = payload.path("error");
            String requestId = payload.path("requestId").asText(headerRequestId);
            Integer retryAfter = error.has("retryAfterMs") ? error.path("retryAfterMs").asInt() : null;
            return new SerqoException(status, error.path("code").asText(FALLBACK_ERROR_CODE),
                    error.path("message").asText("Serqo API request failed"), requestId,
                    error.path("retryable").asBoolean(false), retryAfter,
                    error.has("details") ? error.path("details") : null);
        }
        String requestId = payload != null && payload.isObject()
                ? payload.path("requestId").asText(headerRequestId)
                : headerRequestId;
        return new SerqoException(status, FALLBACK_ERROR_CODE,
                "Serqo API request failed with HTTP status " + status,
                requestId, false, null, null);
    }
}
