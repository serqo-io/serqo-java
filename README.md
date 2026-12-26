# Serqo Java SDK

Official Java client for the [Serqo Search API](https://serqo.io?utm_source=github&utm_medium=readme&utm_campaign=sdk-java&utm_content=readme_signup). Retrieve clean, structured Google & Bing SERP results in JSON with zero proxy setup. New accounts get 500 one-time credits on [serqo.io](https://serqo.io?utm_source=github&utm_medium=readme&utm_campaign=sdk-java&utm_content=readme_signup).

Requires Java 11 or later. Jackson Databind is used to encode requests and preserve the flexible search response schema.

## Maven

```xml
<dependency>
  <groupId>io.serqo</groupId>
  <artifactId>serqo-java</artifactId>
  <version>1.0.0</version>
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
- Searches are not retried automatically. Reuse an idempotency key only with identical parameters within 24 hours; different parameters return `409 IDEMPOTENCY_KEY_REUSED`.
- Only `desktop` is supported for `device`, and only `web`, `images`, `videos`, and `news` search types are currently available. Pass both `gl` and `hl` for fixed-market results. Request maps may include `fields`, `mode`, `location`, `uule`, and `cursor`; do not combine `cursor` with `start`. Each page is billed separately, cache hits consume 0 credits at the default rate, and failed requests are not charged.
- See the [Serqo API Documentation](https://serqo.io/docs?utm_source=github&utm_medium=readme&utm_campaign=sdk-java&utm_content=readme_docs) and [shared API reference](API.md) for all search parameters, response fields, and pagination behavior.

---

## Documentation & Support

- **Official Website**: [https://serqo.io](https://serqo.io?utm_source=github&utm_medium=readme&utm_campaign=sdk-java&utm_content=readme_intro)
- **Web Documentation**: [https://serqo.io/docs](https://serqo.io/docs?utm_source=github&utm_medium=readme&utm_campaign=sdk-java&utm_content=readme_docs)
- **API Reference**: [API.md](API.md)
- **Pricing**: [https://serqo.io/pricing](https://serqo.io/pricing?utm_source=github&utm_medium=readme&utm_campaign=sdk-java&utm_content=readme_pricing)
- **Live API Benchmarks**: [https://serqo.io/benchmarks](https://serqo.io/benchmarks?utm_source=github&utm_medium=readme&utm_campaign=sdk-java&utm_content=readme_benchmarks)
- **Get API Key (500 one-time credits)**: [https://serqo.io/signin?mode=signup&next=%2Fconsole%2Fkeys](https://serqo.io/signin?mode=signup&next=%2Fconsole%2Fkeys&utm_source=github&utm_medium=readme&utm_campaign=sdk-java&utm_content=readme_signup)
- **License**: [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)
