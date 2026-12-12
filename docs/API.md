# Prism API Reference

Base URL (local): `http://localhost:8080`

All JSON bodies produced by Prism's own endpoints use **snake_case**. Timestamps are ISO-8601 UTC strings (`2026-12-12T10:42:01.123Z`). Money values are JSON numbers in USD (never scientific notation).

## Authentication

| Plane | Header | Who |
|---|---|---|
| Data plane `/v1/chat/completions`, `/v1/models` | `Authorization: Bearer <virtual key>` | team's application |
| Team portal `/v1/me/**` | `Authorization: Bearer <virtual key>` | team members (portal login) |
| Admin plane `/admin/**` | `X-Admin-Token: <admin token>` | platform admin |

Errors from every endpoint use the OpenAI error shape:

```json
{ "error": { "message": "Monthly budget of $0.00001 exhausted for this key", "type": "budget_exceeded", "code": "budget_exceeded" } }
```

| Case | HTTP | `type` |
|---|---|---|
| missing / invalid / disabled virtual key | 401 | `authentication_error` |
| missing / wrong admin token | 401 | `admin_auth_error` |
| malformed body, empty `messages` | 400 | `invalid_request_error` |
| unknown model or alias | 404 | `not_found_error` |
| model not on the key's allowlist | 403 | `model_not_allowed` |
| requests-per-minute limit exceeded | 429 | `rate_limit_exceeded` (+ `Retry-After` seconds) |
| monthly budget exhausted | 402 | `budget_exceeded` |
| every provider in the chain failed | 502 | `upstream_error` |
| upstream timed out on every provider | 504 | `upstream_timeout` |
| no provider for the model is configured (e.g. OpenRouter key not set) | 503 | `provider_not_configured` |
| gateway overloaded (database pool exhausted) | 503 | `gateway_overloaded` (+ `Retry-After`) |
| resource not found (admin) | 404 | `not_found_error` |
| conflict, e.g. duplicate team (admin) | 409 | `conflict` |

---

## 1. Data plane

### `POST /v1/chat/completions`
OpenAI-compatible. Request fields are passed through to the provider (except `model`, which is resolved by Prism).

```json
{ "model": "fast", "messages": [{"role": "user", "content": "What is a message queue?"}], "stream": false }
```

`model` may be an alias the key allows: `fast`, `smart`, `auto` (mock providers) or `real-fast`, `real-smart`, `real-auto` (real models via OpenRouter, when configured). Raw provider model names (`alpha-small`, …) are accepted only if the key's allowlist contains them.

**Response headers (every response, including errors):**

| Header | Example | Notes |
|---|---|---|
| `x-prism-provider` | `alpha/alpha-small` | `cache` on cache hit, `none` on rejection |
| `x-prism-cache` | `hit` / `miss` | |
| `x-prism-fallback` | `true` / `false` | `true` only when a non-primary model served it |
| `x-prism-cost-usd` | `0.0000165000` | `0` on cache hits and rejections; **absent on streaming responses** |
| `x-prism-request-id` | UUID | matches the request log |
| `x-prism-route` | `smart` | only for `model: "auto"` |
| `x-prism-cache-similarity` | `0.9412` | only on cache hits |
| `x-prism-cache-origin` | `alpha/alpha-small` | only on cache hits |
| `x-ratelimit-limit`, `x-ratelimit-remaining` | `60`, `57` | after the rate-limit check |

**Non-streaming body:** OpenAI `chat.completion` object with `usage`. On a cache hit the body is the cached completion and `usage` is all zeros (no tokens were billed).

**Streaming (`"stream": true`):** `Content-Type: text/event-stream`. Upstream `data:` chunks are forwarded as they arrive; the final upstream chunk carries `usage`; the stream ends with `data: [DONE]`.
If the upstream fails mid-stream, Prism emits `data: {"error":{"message":"…","type":"upstream_stream_error","code":"upstream_stream_error"}}` followed by `data: [DONE]` (never splices another provider's output).
A streaming cache hit is replayed as SSE chunks followed by `data: [DONE]`.

### `GET /v1/models`
```json
{ "object": "list", "data": [ { "id": "fast", "object": "model", "owned_by": "prism" } ] }
```

---

## 2. Team portal (`Authorization: Bearer <virtual key>`)

Every response is scoped to the calling key. Portal calls are not rate-limited by the key's RPM and are not written to the request log.

### `GET /v1/me`
```json
{
  "id": "5d1c…", "team": "search", "key_hint": "prism-sk-search…1a2b3c", "status": "active",
  "description": null,
  "monthly_budget_usd": 50, "month_spend_usd": 0.0141,
  "rpm_limit": 60, "model_allowlist": ["fast"],
  "cache_enabled": true, "cache_threshold": 0.92, "cache_ttl_seconds": 86400,
  "created_at": "…", "rotated_at": null
}
```
(This is the **KeyView** object, also used by the admin keys API.)

### `GET /v1/me/usage?from=&to=`
`from` / `to` optional ISO dates or datetimes; default = current UTC month. Returns a **UsageSummary**:
```json
{
  "key_id": "5d1c…", "team": "search", "key_hint": "prism-sk-search…1a2b3c",
  "from": "2026-12-01T00:00:00Z", "to": "2026-12-12T10:45:00Z",
  "requests": 412, "cache_hits": 96, "rejected": 3, "errors": 0,
  "prompt_tokens": 18734, "completion_tokens": 9211, "tokens_saved": 2210,
  "cost_usd": 0.0141, "cache_hit_rate": 0.233,
  "monthly_budget_usd": 50, "month_spend_usd": 0.0141
}
```
- `requests` = served requests (status `ok` or `cache_hit`, including streams). `rejected` = 4xx rejections. `errors` = upstream / stream failures.
- `cache_hit_rate` = cache_hits / requests (0 when no requests).
- Totals reconcile with the sum of `x-prism-cost-usd` headers and response `usage` for the same window.

### `GET /v1/me/logs?limit=50&before=`
Returns `{ "items": [LogEntry…], "next_before": "<ISO timestamp or null>" }`, newest first. `before` = cursor (return entries strictly older than it). `limit` max 200.

**LogEntry**
```json
{
  "request_id": "…", "created_at": "…",
  "team": "search", "key_hint": "prism-sk-search…1a2b3c",
  "requested_model": "auto", "route_tier": "smart",
  "route_reason": { "tier": "smart", "score": 0.81, "layer": 1, "signals": ["proof_request"], "knn": {"fast": 1, "smart": 4}, "reason": "…" },
  "resolved_provider": "beta", "resolved_model": "beta-large",
  "status": "ok", "http_status": 200, "error_type": null, "stream": false,
  "prompt_tokens": 9, "completion_tokens": 30, "tokens_saved": 0, "cost_usd": 0.0003225,
  "cache": "miss", "cache_similarity": null, "cache_bypass_reason": null,
  "fallback": true, "retries": 0,
  "attempts": [ {"provider": "alpha", "model": "alpha-large", "status": 503, "error": "provider down", "latency_ms": 4},
                {"provider": "beta",  "model": "beta-large",  "status": 200, "error": null, "latency_ms": 38} ],
  "latency_ms": 47, "upstream_latency_ms": 42, "prompt_preview": "Prove that the square root of 2 is irrational."
}
```
`status` values: `ok`, `cache_hit`, `rejected_auth`, `rejected_validation`, `rejected_not_found`, `rejected_allowlist`, `rejected_rate_limit`, `rejected_budget`, `upstream_error`, `stream_error`, `client_disconnected`.
`route_reason` and `attempts` may be `null`.

### `GET /v1/me/models`
Returns `{ "items": [AliasView…] }` restricted to the key's allowlist.

**AliasView**
```json
{
  "alias": "fast", "kind": "chain",
  "targets": [ {"position": 0, "model": "alpha-small", "provider": "alpha", "input_per_1m": 0.15, "output_per_1m": 0.6},
               {"position": 1, "model": "beta-small",  "provider": "beta",  "input_per_1m": 0.1,  "output_per_1m": 0.4} ],
  "router_config": null
}
```
For `auto`: `"kind": "router"`, `"targets": []`, `"router_config": {"simple": "fast", "complex": "smart"}`.

---

## 3. Admin plane (`X-Admin-Token`)

### `GET /admin/whoami` → `{ "role": "admin" }` (used to validate admin login)

### `GET /admin/overview?from=&to=`
Default window: last 24 hours. `bucket` = `hour` when the window ≤ 48 h, else `day`.
```json
{
  "from": "…", "to": "…", "bucket": "hour",
  "requests": 1284, "cost_usd": 0.0421, "cache_hits": 401, "cache_hit_rate": 0.312,
  "fallbacks": 14, "rejected": 57, "errors": 2,
  "avg_latency_ms": 41, "p95_latency_ms": 120, "avg_overhead_ms": 6,
  "series": [ {"bucket": "2026-12-12T09:00:00Z", "requests": 40, "cost_usd": 0.0012, "cache_hits": 9, "rejected": 2} ]
}
```
`requests`, `cache_hits`, `cache_hit_rate` use the same definitions as UsageSummary.

### `GET /admin/usage?key=&from=&to=`
- With `key` (raw virtual key, team name, or key id): one **UsageSummary**.
- Without `key`: `{ "items": [UsageSummary per team…] }`.
Default window = current UTC month.

### `GET /admin/logs?key=&status=&limit=50&before=`
Same shape as `/v1/me/logs`, across all teams; optional filters `key` (raw key, team or id) and `status`.

### `GET /admin/cache/stats?key=`
```json
{
  "overall": { "hits": 401, "lookups": 900, "hit_rate": 0.445, "entries": 120, "tokens_saved": 9120 },
  "per_key": [ { "key_id": "…", "team": "search", "key_hint": "…", "cache_enabled": true, "cache_threshold": 0.92,
                 "hits": 96, "lookups": 300, "hit_rate": 0.32, "entries": 40, "tokens_saved": 2210 } ],
  "top_entries": [ { "id": "…", "team": "search", "model": "fast", "prompt_text": "How do I reset my password on the dashboard?",
                     "hit_count": 12, "created_at": "…", "last_hit_at": "…", "expires_at": "…" } ]
}
```
`lookups` = served requests for which the cache was consulted (cache enabled and prompt cacheable).

### `DELETE /admin/cache?key=` → `{ "deleted": 42 }` (all teams when `key` omitted)

### Keys / teams
| Method | Path | Body | Response |
|---|---|---|---|
| GET | `/admin/keys` | — | `{ "items": [KeyView…] }` |
| POST | `/admin/keys` | `{ "team", "description"?, "monthly_budget_usd", "rpm_limit", "model_allowlist": [], "cache_enabled", "cache_threshold"?, "cache_ttl_seconds"? }` | `201 { "key": KeyView, "virtual_key": "prism-sk-…" }` (key shown once) |
| PATCH | `/admin/keys/{id}` | any subset of the create fields except `team` | `KeyView` |
| POST | `/admin/keys/{id}/rotate` | — | `{ "key": KeyView, "virtual_key": "prism-sk-…" }` |
| POST | `/admin/keys/{id}/disable` | — | `KeyView` |
| POST | `/admin/keys/{id}/enable` | — | `KeyView` |
| POST | `/admin/keys/{id}/reset-usage` | — | `KeyView` (resets the current month's budget counter to 0; request logs are kept. Lets the budget-demo key be demoed again) |

Validation: `team` matches `^[a-z0-9][a-z0-9-]{1,40}$` and is unique (409 otherwise); `monthly_budget_usd` ≥ 0; `rpm_limit` 1–100000; `model_allowlist` non-empty, every entry a known alias/model; `cache_threshold` in (0, 1]. Changes take effect within ~30 s.

### Providers / chaos
`GET /admin/providers`
```json
{ "items": [ {
  "name": "alpha", "base_url": "http://127.0.0.1:9001/v1", "timeout_ms": 2000, "enabled": true,
  "models": ["alpha-small", "alpha-large"], "chaos_supported": true,
  "chaos": { "mode": "ok", "fail_rate": 0.0, "latency_ms": 0 },
  "stats": { "window_seconds": 60, "attempts": 25, "successes": 20, "failures": 5, "success_rate": 0.8, "avg_latency_ms": 31 }
} ] }
```
`chaos` is `null` if the mock's admin endpoint is unreachable. `stats` come from the request-log attempts in the last 60 s.

`POST /admin/providers/{name}/chaos` body `{ "mode"?: "ok"|"down"|"rate_limited", "latency_ms"?: int, "fail_rate"?: 0..1 }` → the provider's new chaos config `{ "mode", "fail_rate", "latency_ms" }`.

### `GET /admin/aliases` → `{ "items": [AliasView…] }` (all aliases)

### Routing
`POST /admin/route/classify` body `{ "prompt": "…" }` → **RouteDecision**
```json
{ "tier": "smart", "score": 0.81, "layer": 1, "signals": ["proof_request"], "knn": {"fast": 1, "smart": 4}, "reason": "…" }
```
`POST /admin/route/eval` (no body) → runs `data/routing_eval.jsonl`
```json
{
  "total": 20, "correct": 19, "accuracy": 0.95, "baseline_correct": 12, "baseline_accuracy": 0.6,
  "baseline_method": "length-only: smart if prompt > N words",
  "cases": [ { "id": "route_011", "prompt": "…", "note": "…", "expected": "smart", "actual": "smart",
               "correct": true, "baseline": "fast", "score": 0.81, "reason": "…" } ]
}
```

---

## 4. Health
- `GET /health` → `{ "status": "ok" }` (no database access; used for keep-alive)
- `GET /health/ready` → `{ "status": "ok"|"degraded", "db": "up"|"down", "embedder": "<id>", "providers": { "alpha": "up", "beta": "up" } }`
