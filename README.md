# Serqo Java SDK

Official Java client for the [Serqo Search API](https://serqo.io). Serqo provides real-time, low-latency Google, Bing, Baidu, and multi-engine SERP data. New accounts get 100 free requests on [serqo.io](https://serqo.io).

Requires Java 11 or later. Jackson Databind is used to encode requests and preserve the flexible search response schema.

## Maven

```xml
<dependency>
  <groupId>io.serqo</groupId>
  <artifactId>serqo-java</artifactId>
  <version>0.1.1</version>
</dependency>
```

## Quick start

```java
import io.serqo.sdk.SerqoClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

SerqoClient client = new SerqoClient(System.getenv("SERQO_API_KEY"));

// Web Search
JsonNode response = client.search(Map.of(
    "q", "espresso machines",
    "engine", "google",
    "type", "web",
    "gl", "us",
    "hl", "en"
));

JsonNode results = response.path("data").path("results");
System.out.println("Request ID: " + response.path("requestId").asText());

// Autocomplete / Search Suggestions
JsonNode suggestions = client.autocomplete(Map.of(
    "q", "artificial intell",
    "engine", "google",
    "gl", "us",
    "hl", "en"
));

for (JsonNode item : suggestions.path("data").path("suggestions")) {
    System.out.println(item.path("text").asText());
}
```

The returned `JsonNode` is the full response envelope. Keep the API key in server-side configuration.

## Methods and errors

- `search(query)` and `search(query, idempotencyKey)` send `POST /v1/search`.
- `autocomplete(query)` and `autocomplete(query, idempotencyKey)` send `POST /v1/autocomplete` for real-time query suggestions.
- `engines()`, `me()`, and `health()` call the corresponding public endpoints.
- API failures throw `SerqoException` with status, code, request ID, retryability, retry delay, and details.
- Searches are not retried automatically. Reuse an idempotency key only with identical parameters.
- See the [Serqo API Documentation](https://serqo.io/docs) and [shared API reference](API.md) for all search parameters, response fields, and pagination behavior.
