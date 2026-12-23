# Serqo Search API reference for SDKs

This reference covers the public endpoints exposed by the SDKs. Send API keys only in the `x-api-key` header; never put a key in a URL, source repository, or browser-side code.

## Search

`POST https://api.serqo.io/v1/search` consumes a JSON request body and returns the standard response envelope:

```json
{
  "success": true,
  "requestId": "req_...",
  "data": { "engine": "google", "type": "web", "results": [], "pagination": {} },
  "meta": { "cache": "miss" }
}
```

The SDK `search` method returns this full envelope. Results are in `data.results`; cache state is in `meta.cache`; the request ID can be used when contacting support.

| Field | Type | Meaning |
| --- | --- | --- |
| `q` | string, required | Search query. |
| `engine` | `google` or `bing` | Search engine; defaults to `google`. |
| `type` | `web`, `images`, `videos`, or `news` | Currently available search types. Other types are under maintenance or unsupported and return an error; check the service status page or `GET /v1/engines`. Defaults to `web`. |
| `gl` | two-letter lowercase country code | Search market, for example `us`. If omitted, the service selects an available search country. Fixed-market tracking must pass both `gl` and `hl`. |
| `hl` | string | Interface language code, for example `en`. If omitted, the request defaults to `en`. |
| `device` | `desktop` | Only `desktop` is supported; `mobile` returns `422 INVALID_PARAM`. |
| `location` | string, optional | Google location refinement, at most 256 UTF-8 bytes. It is not a general city-level targeting option. |
| `uule` | string, optional | Pre-encoded Google UULE location token, at most 512 characters. Omit it for fixed-market tracking and pass `gl` and `hl`. |
| `start` | integer, 0–1,000,000 | Pagination offset. Use `data.pagination.nextStart` from the response. |
| `cursor` | string, optional | Opaque cursor from `data.pagination.nextCursor` when present. Send the same query parameters; do not combine `cursor` with `start`. |
| `safe` | `off` or `active` | Safe search setting. |
| `tbs` | string | Time filter such as `qdr:d`, `qdr:w`, or `qdr:m`; Google and Bing map these to their time filters. |
| `fields` | string or string[] | Keep only the listed field groups. Unknown names return `422 INVALID_PARAM`; omitted returns the full response. |
| `mode` | `auto`, `fast`, or `rich` | Google web routing preference. `fast` prefers the faster response path with a shorter timeout and does not fall back to another routing tier on failure; `rich` prefers the fuller result-layout path and does not fall back to another tier on failure; `auto` uses default routing and normal fallback. Defaults to `auto`. |

Supported `fields` values are `organic`, `total_results`, `paa`, `ai_overview`, `featured_snippet`, `knowledge_graph`, `related_searches`, `people_also_search_for`, `short_videos`, `shopping`, `local_pack`, `top_stories`, `inline_images`, `discussions`, `ads`, `news`, `images`, `videos`, and `sitelinks`. `organic` controls the main `data.results` list and `total_results` controls `data.searchInformation.totalResults`. Groups not returned by the selected engine or search type are absent rather than filled from another engine or type.

Example request body:

```json
{
  "q": "espresso machines",
  "engine": "google",
  "type": "web",
  "gl": "us",
  "hl": "en"
}
```

Another example with a fixed market, richer layout, field selection and the next page offset:

```json
{
  "q": "espresso machines",
  "engine": "google",
  "type": "web",
  "gl": "de",
  "hl": "de",
  "mode": "rich",
  "fields": ["organic", "total_results"],
  "start": 10
}
```

The normalized `data` object includes `engine`, `type`, `query`, `searchInformation`, `results`, `features`, `pagination`, and `meta`. Result fields vary by search type; use the common fields when available and preserve unknown fields for forward compatibility. `data.pagination.hasNext` indicates another page; pass `data.pagination.nextStart` as the next request's `start` without changing the other query fields, or pass `data.pagination.nextCursor` as `cursor` when it is present. Do not send `start` and `cursor` together.

## Pagination, caching and billing

Each page is a separate search request and is billed separately. Three pages generally cost 3× one request at the same rate; failed pages, timeouts and cancellations are not charged. At the default rate, cache hits consume 0 credits, while the available balance must still cover the full request cost before a search starts. `POST /v1/search` has no public cache-bypass parameter, so repeated identical requests may return `meta.cache: "hit"`; change the query or parameters when you need a fresh search. The autocomplete and trends endpoints accept `noCache`.

## Idempotency

Search may consume credits when it succeeds. SDKs never retry automatically. If the connection ends before the response is known, the caller may retry the same parameters with the same `Idempotency-Key` value within 24 hours. The server then replays the first successful response. Reusing that key with different parameters returns `409 IDEMPOTENCY_KEY_REUSED`. A `429` response includes `error.retryAfterMs`; wait at least that long before retrying.

## Other endpoints

| SDK method | Endpoint | Authentication | Response data |
| --- | --- | --- | --- |
| `engines()` | `GET /v1/engines` | `x-api-key` | `data.engines`: engine IDs, display names, supported types, and pagination mode. |
| `me()` | `GET /v1/me` | `x-api-key` | `data.account` and `data.key` identifiers, `data.plan`, `data.credits`, `data.limits`, and `data.updatedAt`; never includes the secret key. |
| `health()` | `GET /v1/health` | None | Minimal product API process status; does not verify search-engine availability. |

## Account snapshot (`GET /v1/me`)

The `me` method returns the account snapshot for the key used in the request. The endpoint is free, does not consume credits, and keeps working at zero balance; it has its own rate limit of 60 requests per minute per API key (counted per service instance) and is independent of the search rate limit. Example `data` payload (example numbers):

```json
{
  "account": { "id": "6f0c2b1e-...", "email": "dev@example.com", "role": "user" },
  "key": { "id": "a1b2c3d4-...", "prefix": "a1b2c3d4e5f6" },
  "plan": { "id": "pro", "name": "Pro", "status": "active", "renewsAt": "2027-01-23T00:00:00.000Z" },
  "credits": {
    "available": 13080,
    "reserved": 20,
    "subscription": { "included": 20000, "used": null, "remaining": 5000, "expiresAt": null },
    "purchased": { "remaining": 7600 },
    "bonus": { "remaining": 500, "expiresAt": null }
  },
  "limits": { "requestsPerSecond": 20, "maxConcurrency": 50 },
  "updatedAt": "2026-12-23T10:00:00.000Z"
}
```

`data.plan` is null when the account has no subscription. `account.email` and `account.role` are deprecated fields kept for backward compatibility. `credits.available` is what can be spent right now: the authoritative balance minus active holds, including legacy balances that have no credit lots and excluding expired credits; `credits.reserved` is currently held by in-flight searches. `credits.subscription.used` is null because usage is not attributed to a credit source (0 when the plan includes no credits). `credits.purchased.remaining` includes purchased credits, refunded credits, and legacy balances without source lots. `credits.bonus` is present only when unexpired bonus credits remain; the free-plan sign-up grant is stored as bonus credits, so a new free account shows `subscription.remaining: 0` and `bonus.remaining` with the grant.

## Credit usage headers

Successful and failed `POST /v1/search`, autocomplete/suggest, and trends responses carry `X-Credits-Used` (the amount actually settled; `0` when nothing was charged), `X-Credits-Remaining` (available balance at settlement time, same meaning as `credits.available` on `GET /v1/me`; omitted when it cannot be determined), and `X-Request-Id` (same value as the JSON `requestId`). Failed requests that were not charged return `X-Credits-Used: 0`, including authenticated requests rejected before billing such as `503 SEARCH_CAPACITY`; a `402 INSUFFICIENT_CREDITS` response also reports the balance in `X-Credits-Remaining`, with `error.details.requiredCredits` and `error.details.availableCredits` in the body. Unauthenticated 401 responses carry no credit headers. SDKs return parsed JSON and do not expose response headers; to read `X-Credits-*`, call the API directly with a raw HTTP client. Browsers can only read these headers on cross-origin responses when the server exposes them, and this API does not enable CORS today.

## Errors

Error responses use the same envelope across the SDKs:

```json
{
  "success": false,
  "requestId": "req_...",
  "error": {
    "code": "SEARCH_TYPE_UNAVAILABLE",
    "message": "Search type \"maps\" for bing is temporarily unavailable due to maintenance",
    "retryable": true,
    "details": { "engine": "bing", "type": "maps" }
  }
}
```

Every SDK maps this to a language-specific exception and exposes the HTTP status, `code`, message, `requestId`, `retryable`, optional `retryAfterMs`, and optional `details`. Common status codes include 400/422 for invalid input, 401 for authentication, 402 for insufficient credits, 409 for idempotency conflicts, 429 for limits, 503 for temporarily unavailable search types, and 5xx for service or provider errors. Error text and available search types can change; branch on stable error codes rather than message text.
