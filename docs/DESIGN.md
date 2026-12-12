# Prism: LLM Gateway & Semantic Cache — End-to-End Solution Design

> Status: **DRAFT v2 for discussion.** Stack: **Spring Boot (Java) backend + Angular frontend + PostgreSQL (Neon)**. No code until this doc is agreed.
> Sources: Airtribe pack (problem statement, API contract, data model, evaluation guide, implementation guide, seed data, scripts), Prism PDF, one-pager, the session transcript, and the OpenRouter note.

---

## 0. What we are building, in one paragraph

An **OpenAI-compatible LLM gateway** (`POST /v1/chat/completions`) built on Spring Boot. It sits in front of two providers: the provided mocks `alpha` and `beta`, plus an optional real provider through OpenRouter. On every request it does the following:
- authenticates a virtual key
- enforces the allowlist, a race-safe RPM limit and the monthly budget
- for `model: "auto"`, judges how hard the prompt is and picks the `fast` or `smart` tier
- answers paraphrased repeats from a **per-tenant semantic cache**
- streams tokens without buffering
- retries and fails over between providers
- meters exact cost from provider-reported usage
- logs every request, including rejections

One **Angular app with two logins**, modelled on OpenRouter:
- **Team portal**: a team (tenant) logs in with its virtual key and sees only its own usage, budget, requests, models, limits and a playground.
- **Admin console**: the platform admin logs in with the admin token and sees every team's usage, logs and cache stats. The admin also manages team keys (create, rotate, disable, edit) and runs the chaos drill and routing eval.

The tutor can try the whole demo from a browser.

**Grading weights (from the problem statement):** Must Have 60% · Correctness under pressure 25% · Code quality, docs and demo 15%. Good To Have work **does not compensate** for missing Must Have.

---

## 1. Requirement inventory and scope tiers

### P0 — Must Have (graded; go-live is blocked until all are done)

| # | Requirement | How we prove it |
|---|---|---|
| M1 | Load pricing, seed keys and gateway config into Postgres (idempotent seeding at startup) | Startup log, `/admin/keys`, console |
| M2 | `POST /v1/chat/completions`, OpenAI-compatible, ≥ 2 providers | smoke test [1] |
| M3 | Header contract on **every** response: `x-prism-provider`, `x-prism-cache`, `x-prism-fallback`, `x-prism-cost-usd` (cost is optional on streams) | smoke test [1], load test |
| M4 | Streaming pass-through, `data: [DONE]`, usage recorded for streams | smoke test [2], visual pacing |
| M5 | Virtual-key auth, allowlist, RPM limit (race-safe), monthly budget, and a **distinct error for each** | demo steps 6 and 7, load test |
| M6 | Aliases → primary + ordered fallbacks; retries with exponential backoff; failover; `x-prism-fallback` | chaos drill |
| M7 | `auto` alias: difficulty classifier + routing reason logged + **one-command eval** | eval report ≥ 80% (target 90%+) |
| M8 | Semantic cache: per key, per-key on/off and threshold, hit/miss header, hit-rate stats | smoke tests [5], [6] and [7] |
| M9 | Cost from provider usage × price table; a request log for every request; usage API that reconciles under concurrency | load test reconciliation |
| M10 | Ops console: usage by key, recent requests, cache hit rate | demo |
| M11 | Tests for cost math, the limiter, the cache decision, the allowlist and the router; smoke test passes; load test shows zero over-admission | CI + verification report |
| M12 | Timeouts on every upstream call; documented mid-stream failure behaviour; provider adapter interface | chaos drill (slow) |
| M13 | Deliverables: public GitHub repo, README, verification report, demo video, deployed link | submission |

### P1 — "Go-live enablers" (not graded as features, but needed for a **deployed** demo the tutor can actually use)

| # | Item | Why it matters for a deployed link |
|---|---|---|
| L1 | Mock providers run **inside the deployed container** | the scripts and demo need alpha and beta; there's no localhost on the tutor's machine |
| L2 | **Chaos proxy**: `POST /admin/providers/{name}/chaos` → the mock's `/admin/config` | the failover drill has to work on the deployed URL |
| L3 | **Playground page** in the console (pick a seed key and model, stream live, see the `x-prism-*` headers) | the tutor can verify without curl |
| L4 | Keep-alive pinger (Render sleeps after 15 min) | the link has to load when the tutor clicks it |
| L5 | CORS, including `exposedHeaders(x-prism-*)` | without it the browser cannot read the headers |
| L6 | Routing-eval page (button → per-case table + accuracy) | shows the AI decision on the live link |
| L7 | **Team portal** (login with virtual key → own dashboard, activity, models, limits, playground) via key-scoped `/v1/me/*` endpoints | OpenRouter-style user experience; teams see their own usage |
| L8 | **Key management** (admin: create, rotate, disable, edit team; key shown once, stored hashed) | the team-login flow needs the admin to issue keys |

### P2 — Good To Have (only after P0 and P1 are green and deployed). Ordered by value ÷ effort

1. **Response-quality escalation**: a `-small` model refusal (`[refuse]`) → retry on the `-large` tier, logged as an escalation. The mocks support this directly and it's cheap.
2. **Provider health + degradation routing**: rolling error rate and p95 per provider, a circuit breaker (Resilience4j), and `GET /admin/providers/health`.
3. **Cached streaming replay as paced SSE**, plus per-key TTL.
4. **Usage by model and by day**, with charts in the console.
5. **LLM judge for the router's gray zone** (OpenRouter, cheap model, tight timeout).
6. **Real provider adapter through OpenRouter** (a separate alias, gated to one key with a tiny budget).
8. TPM (tokens-per-minute) limits.
9. Latency percentiles and routing-decision breakdown dashboards (Micrometer).
10. Guardrails (PII redaction, prompt-injection flagging).

### P3 — Stretch (only if time allows)
Postgres- or Redis-backed distributed limiter · least-latency routing · Anthropic wire-format adapter · cost-anomaly webhook · orgs.

> **Rule:** nothing in P2 or P3 may block go-live. Every P2 item sits behind a feature flag (`prism.features.*`), so a half-done item can be switched off.

---

## 2. Technology choices

### 2.1 Backend — **Java 25 (LTS) + Spring Boot 4.2** (Maven Wrapper; Jackson 3)

| Need | Choice | Why |
|---|---|---|
| Web layer | **Spring MVC (Tomcat) + virtual threads** (`spring.threads.virtual.enabled=true`) | Plain imperative code that's easy to read and explain. Virtual threads make a long stream cost almost nothing, so long upstream calls don't block unrelated requests. We avoid WebFlux's reactive complexity |
| SSE out | `StreamingResponseBody` (write + `flush()` per event) | Full control of headers before the first byte, then raw pass-through of each `data:` line |
| Upstream HTTP | **OkHttp** behind our `ProviderAdapter` | Per-read timeout (`readTimeout`) gives us first-byte and **inter-chunk idle** timeouts for free; `callTimeout` gives a total deadline; streaming via `ResponseBody.source()`; `Call.cancel()` on client disconnect. Its `MockWebServer` is great for tests |
| DB access | **`JdbcTemplate` only** (no JPA/Hibernate), with small repository classes per table | Explicit SQL for atomic upserts and vector queries. Skipping Hibernate saves ~50–80 MB RAM and startup time, which matters on Render's 512 MB / 0.1 CPU |
| Migrations | **Flyway** | Versioned SQL, runs at startup |
| Connection pool | HikariCP (max 10, `connectionTimeout` 5 s) | Virtual threads queue on the pool instead of overloading Neon |
| Vectors | `pgvector` extension + `com.pgvector:pgvector` Java type | Cache persists in Postgres and is shared across instances |
| Embeddings | **In-process ONNX via LangChain4j embedding module**: `langchain4j-embeddings-bge-small-en-v15-q` (quantized, 384-dim, model bundled in the jar). **Plan B**: `all-minilm-l6-v2-q`. **Plan C**: bag-of-words cosine (pure Java, documented substitute) | No network hop, no per-request cost, offline. One vector feeds both the cache and the router. We only use the embedding class, not the LangChain4j framework |
| JSON | Jackson (records for DTOs); pass unknown request fields through untouched | OpenAI compatibility |
| Config | `@ConfigurationProperties` records + `application.yml` + env vars | 12-factor config for Render |
| Validation | Jakarta Bean Validation | 400 on malformed bodies |
| Resilience | **Our own retry/failover executor** (explicit, testable, explainable). Resilience4j circuit breaker only in P2 | The tutor grades understanding, and a hand-written policy table is easier to defend |
| Observability | Spring Boot Actuator + Micrometer (P2 dashboards) | |
| API docs | `springdoc-openapi` → `/swagger-ui` (also lets us generate a TypeScript client for Angular) | Docs deliverable |
| Tests | JUnit 5, AssertJ, Mockito, **Testcontainers** (`pgvector/pgvector:pg16`), OkHttp `MockWebServer`, plus the real Python mocks in integration tests | |
| Build / quality | Maven (wrapper), Spotless (google-java-format), records instead of Lombok | Code-quality signal |

### 2.2 Frontend — **Angular (latest, standalone components + signals)**
- UI kit: Angular Material. Charts (P2): `ng2-charts` / Chart.js.
- `HttpClient` for admin APIs. Optionally a typed client generated from springdoc's OpenAPI spec (`openapi-generator`).
- **Native `fetch` + `ReadableStream`** for playground streaming, because `HttpClient` and `EventSource` can't stream a POST response properly. Response headers are read from the `fetch` Response.
- Admin token typed into a login screen and kept in `sessionStorage`, sent as `X-Admin-Token` by an HTTP interceptor. **Never baked into the bundle.**
- API base URL comes from `environment.prod.ts`, generated at Netlify build time from an env var.

### 2.3 Data stores
| Data | Store | Notes |
|---|---|---|
| Keys, providers, models, prices, aliases | Postgres (Neon) | Seeded from `data/*.json` at startup (upsert) |
| Request logs | Postgres | Append-only, indexed by `(key_id, created_at desc)` |
| Usage aggregates (budget source) | Postgres `usage_monthly` | Atomic `INSERT … ON CONFLICT DO UPDATE SET cost = cost + ?` |
| Semantic cache | Postgres + pgvector | Per-key scope, TTL, hit counts |
| Rate-limit state | **In JVM memory** (sliding-window log, per-key lock) | Must Have allows single-instance; P3 swaps in a Postgres or Redis implementation behind the same interface |
| Key / price lookup cache | Caffeine (30 s TTL) | Skips DB lookups on the hot path |

No Redis in P0, which means one less free service that could fail.

### 2.4 Hosting (all free)
| Piece | Host | Free-tier facts that matter |
|---|---|---|
| Gateway + 2 Python mocks (one Docker container) | **Render** web service (Docker) | 512 MB RAM, **0.1 CPU**, sleeps after 15 min idle (~1 min cold start), 750 instance-hours per month, ephemeral disk |
| Postgres + pgvector | **Neon** | Scale-to-zero after 5 min idle (can't be disabled), 100 CU-hours per month, ~0.5–1 GB storage, pgvector supported |
| Angular console | **Netlify** | Static hosting, SPA redirects |
| Keep-alive | cron-job.org or UptimeRobot | Pings `/health` every 10 min |
| **Plan B backend host** | Hugging Face Spaces (Docker) | 2 vCPU / 16 GB free, sleeps after ~48 h idle. Strongly consider it, because the JVM + ONNX + mocks on 512 MB / 0.1 CPU is tight (see B3) |

**Region:** put Render and Neon in the **same region** (for example Singapore + AWS ap-southeast-1, or Frankfurt + eu-central-1). Every request makes 2–3 DB round trips, so cross-region would add ~150 ms or more per request.

---

## 3. High-Level Design (HLD)

### 3.1 Component diagram

```
                ┌────────────────────────── Netlify ───────────────────────────┐
                │  Angular Ops Console                                          │
                │  Overview · Requests · Cache · Routing Eval · Providers/Chaos │
                │  · Playground                                                 │
                └───────────────┬──────────────────────────────┬────────────────┘
                   admin APIs (X-Admin-Token)     data plane (Bearer virtual key)
                                │                              │
  Client apps / smoke & load ───┼──────────────────────────────┤
  test scripts                  ▼                              ▼
┌──────────────────────────── Render: one Docker container ───────────────────────────┐
│  Spring Boot gateway (Tomcat, virtual threads)                    :$PORT (public)    │
│                                                                                      │
│  ChatCompletionController → GatewayService (pipeline):                               │
│  Auth → Validate → Resolve model → Allowlist → RateLimit → Budget                    │
│     → Embed (once) → Cacheability → SemanticCache lookup                             │
│        ├─ HIT  → respond (JSON or SSE replay), cost 0                                │
│        └─ MISS → [auto? DifficultyRouter] → FailoverExecutor (retry/backoff/         │
│                   failover, timeouts) → ProviderAdapter(OkHttp) → stream/forward     │
│                   → CostCalculator → SemanticCache.store                             │
│  Every path → RequestLogWriter (log row + usage_monthly upsert, one transaction)     │
│                                                                                      │
│  Admin controllers: /admin/usage /admin/logs /admin/cache/stats /admin/route/eval    │
│               /admin/providers(/health) /admin/providers/{name}/chaos /admin/keys    │
│  AdminTokenFilter · CORS config · GlobalExceptionHandler (OpenAI error JSON)         │
│                                                                                      │
│  In-JVM: RateLimiter · Embedder (ONNX in jar) · ProviderRegistry · Caffeine caches   │
│                                                                                      │
│  Sidecar processes (localhost only, started by entrypoint):                          │
│     mock alpha :9001      mock beta :9002   (the provided mock_provider.py, unchanged)│
└───────────────┬───────────────────────────────────────────────┬──────────────────────┘
                │ JDBC/TLS (HikariCP)                            │ HTTPS (optional, P2)
                ▼                                                ▼
        ┌──── Neon Postgres ────┐                     ┌──── OpenRouter ────┐
        │ keys, models, aliases │                     │ LLM judge (gray    │
        │ request_logs          │                     │ zone) + real       │
        │ usage_monthly         │                     │ provider adapter   │
        │ cache_entries(vector) │                     └────────────────────┘
        └───────────────────────┘
```

### 3.2 Request lifecycle (non-streaming, cache miss, `auto`)

```
client → POST /v1/chat/completions {model:"auto", messages:[…]}
 1. AuthN       sha256(key) → key row (Caffeine cache, 30 s)           ✗ 401 authentication_error
 2. Validate    Bean Validation: model, messages non-empty …           ✗ 400 invalid_request_error
 3. Resolve     "auto"/"fast"/"smart"/raw name known?                  ✗ 404 not_found_error
 4. Allowlist   requested model ∈ key.modelAllowlist                   ✗ 403 model_not_allowed
 5. RateLimit   sliding-window log, atomic check-and-add under lock    ✗ 429 rate_limit_exceeded (+Retry-After)
 6. Budget      usage_monthly.cost < key.monthlyBudget                 ✗ 402 budget_exceeded
 7. Embed       embedding of cache text (local ONNX)
 8. Cache       eligible? → nearest neighbour in (key, model, context_hash) → sim ≥ threshold AND guard tokens equal?
                  HIT → return cached body, usage 0, cost 0, x-prism-cache: hit
 9. Route       (auto only) DifficultyClassifier(prompt, embedding) → tier=smart, reason={score, signals}
10. Execute     chain = [alpha-large, beta-large]; per attempt: timeout; retry transient with backoff;
                fail over on down / rate-limited / timeout                 ✗ 502 upstream_error
11. Meter       cost = pt×in/1e6 + ct×out/1e6 in BigDecimal (provider usage only)
12. Persist     @Transactional: INSERT request_logs + UPSERT usage_monthly
13. Cache store (if cacheable and successful) INSERT cache_entries
14. Respond     body + x-prism-provider: alpha/alpha-large, x-prism-cache: miss,
                x-prism-fallback: false, x-prism-cost-usd: 0.0001234500, x-prism-request-id, x-prism-route: smart
```

**Why this check order (documented decision):**
- Cheap checks run first.
- We authenticate before revealing anything.
- Unknown model (404) comes before allowlist (403), so the error stays honest.
- The rate limit counts every authenticated, well-formed request, cache hits included. This protects the gateway, and it's what the load test expects.
- Budget comes before cache, so an exhausted key is rejected even if a $0 hit was possible.

**Implementation note:** the pipeline lives in one orchestrating `GatewayService` with a `RequestContext` object, **not** spread across servlet filters. A single `try/finally` then guarantees that every outcome, rejections included, is logged exactly once.

### 3.3 Streaming lifecycle (Spring MVC)
1. Steps 1–9 are the same. If the cache hits, replay the cached text as SSE: one content chunk + a final chunk + `[DONE]` for P0 (paced replay is P2).
2. **In the controller thread, before returning**, `FailoverExecutor` opens the upstream stream. Retries and failover happen here only, **before the first byte goes to the client**. Once upstream answers 200, we know the provider, so we set `x-prism-provider`, `x-prism-cache: miss` and `x-prism-fallback`, then return `ResponseEntity<StreamingResponseBody>` with `Content-Type: text/event-stream`.
3. The `StreamingResponseBody` (running on a virtual thread) reads the upstream `BufferedSource` line by line. Each `data:` line is **written and `flush()`ed immediately**.
   - No compression on `text/event-stream`; `Cache-Control: no-cache`; `X-Accel-Buffering: no`.
   - `spring.mvc.async.request-timeout` = 120 s.
4. We tap the stream as it passes: accumulate the completion text (for the cache) and capture `usage` from the final chunk.
5. After `[DONE]` (in a `finally` block), compute the cost, then log, update usage and store the cache entry.
6. **Mid-stream upstream failure (documented):** an OkHttp read timeout or IOException → send `data: {"error":{"type":"upstream_stream_error",…}}` then `data: [DONE]` and close. **No splicing with another provider.** Log status `stream_error`. The cost uses provider usage if we got it; otherwise it uses server-side token estimates (prompt words + delivered words, the same counting as the mock), flagged `usage_estimated=true`. These are never client-declared counts.
7. **Client disconnects mid-stream:** our `write` throws `IOException`, so we `call.cancel()` upstream and log `client_disconnected` with the partial tokens.
8. **Idle timeout between chunks** = OkHttp `readTimeout` (for example 10 s), treated as a mid-stream failure.

### 3.4 Routing, retries and failover policy

```
alias "fast"  → [alpha-small, beta-small]
alias "smart" → [alpha-large, beta-large]
alias "auto"  → DifficultyClassifier → "fast" | "smart" → the chain above
```

| Upstream outcome | Action |
|---|---|
| 200 | done |
| 500, 502, 504, connection reset, malformed JSON | **retry same provider** with backoff 200 ms → 400 ms (max_attempts = 3 total per provider), then move to the next provider |
| 503 (down) | **fail over immediately** (retrying a dead provider wastes the client's time) |
| 429 (provider rate-limited) | fail over immediately |
| timeout (per-provider; mocks **2.0 s**, real providers 20 s) | fail over immediately |
| 4xx other than 429 (bad request) | don't retry; map to a gateway 4xx/502 with a clean message |
| chain exhausted | 502 `upstream_error`, list of attempts in the log |

- **Total deadline** per request (for example 12 s for mocks), so retries plus failover can never hang the client.
- `x-prism-fallback: true` only when a **non-primary** model served the request. A same-provider retry that succeeds is not a fallback, but `retries` is logged.
- Restore alpha → the next request goes to alpha again (P0 is stateless). The P2 circuit breaker adds half-open probing.
- Why a 2 s mock timeout: the evaluation drill sets `latency_ms: 3000` and expects "your timeout fires". The timeout is per provider in config, so real models get longer timeouts.
- Backoff sleep uses `Thread.sleep` on a virtual thread, which is cheap and doesn't hold a platform thread.

### 3.5 The `auto` difficulty router (the "AI decision #1")

The tutor's concern: *"an LLM call to classify every request doubles the API calls and latency."* Our answer is a **cascade**:

```
          prompt ─► extract INSTRUCTION (last question/imperative sentence; context body down-weighted)
                         │
   Layer 1 (local, ~1–5 ms, always on)
     a) signal scorer: weighted cues on the instruction
        smart cues: prove/disprove, derive, design…schema/system, compare…recommend, trade-offs,
                    justify, "why can/does", estimate…reasoning, debug/likely causes/root cause,
                    migration plan/rollback, algorithm + complexity (O(n), "better than"),
                    distributed-systems depth terms (quorum, partition, consistency, p99),
                    "give N mechanisms", multi-requirement instructions
        fast cues:  what is / who is / capital of, convert, translate, extract, timestamp of,
                    "is X divisible", define / what does X mean, one-line, rewrite/rephrase politely,
                    lookup over provided context
     b) embedding kNN vs OUR OWN exemplar bank (~30 simple + ~30 complex prompts we write;
        disjoint from routing_eval.jsonl, so the eval labels are never used)
     → combined score s ∈ [0,1]; s ≥ 0.5 → smart
                         │
   Layer 2 (P2, only when 0.40 < s < 0.60, the "gray zone")
     cheap LLM judge via OpenRouter (e.g. gpt-4.1-nano / gemini flash), 1.5 s timeout,
     JSON output {"tier":…, "why":…}; on timeout/error → Layer-1 decision (tie → smart)
                         │
   Decision cache: Caffeine LRU keyed by normalized-instruction hash → repeats skip classification
```

- **The classifier is a plain Java class with no Spring dependency.** Unit tests and the eval CLI run it directly.
- **Logged reason** (in `request_logs.route_reason` jsonb), for example `{"tier":"smart","score":0.81,"signals":["proof_request"],"knn":{"smart":4,"fast":1},"layer":1}`.
- **Eval command (one command):**
  - `make eval-routing` runs `java -jar prism-gateway.jar --prism.mode=eval-routing --prism.eval.file=data/routing_eval.jsonl`. A `CommandLineRunner` runs with the web server off, prints a per-case expected-vs-actual table, accuracy and a **length-only baseline** (~60%) for comparison, writes `docs/reports/routing_eval.json`, and exits.
  - The same logic is exposed as `POST /admin/route/eval` for the console.
- **Anti-overfitting:** we tune on our own dev set and report the given 20 cases honestly, explaining any misses.
- **Target:** ≥ 90% on the provided set with Layer 1 alone. The router then works **fully offline**, so OpenRouter is never a go-live blocker.
- Ordering optimisation: for `auto`, the cache lookup happens **before** classification (the entry is keyed by the requested model `auto`), so a cache hit skips routing entirely.

### 3.6 The semantic cache (the "AI decision #2")

**What gets embedded:** the **last user message**, normalized (lowercase, collapse whitespace, strip punctuation).

**Scope of a cache bucket:** `(virtual_key_id, requested_model, context_hash)`.
- `context_hash` = sha256 of the system prompt + all earlier turns.
- Multi-turn decision: a paraphrased follow-up in the **same** conversation context can hit, but a different history never does. This is documented, and `req_multiturn` exists to make us think about it.
- Per-key scope means **no cross-tenant leakage**. That's an automatic fail if we get it wrong.

**Match rule (hybrid):**
1. **Exact fast path**: same `prompt_norm_hash` → hit, with no vector search.
2. Otherwise **nearest neighbour** by cosine (pgvector `<=>`) within the bucket, plus all of these:
   - `similarity ≥ key.similarity_threshold` (0.92 for search, 0.85 for free-tier, from seed)
   - **guard tokens equal**: the set of "specific tokens" in the prompt must match. That means numbers, hex/IDs, quoted strings, emails/URLs and code identifiers.
     - Why: "What is 2+2" and "What is 2+3" embed almost identically, as do "order #1234" and "order #5678". Serving one for the other is a correctness bug.
     - **This also protects the smoke test.** It prefixes every prompt with a random salt like `(3fa9c2d1)`. Pure embeddings would treat the 2nd run's "What is a load balancer?" as a hit from the 1st run, and the smoke test would **fail** "first request is a cache miss". Guard tokens make different salts miss and same-salt paraphrases hit. The same applies to the load test's salts.
   - not expired (`expires_at`)

**Cacheability (store and lookup are both skipped when any of these is true; the header stays `miss` and the log says `cache_bypass_reason`):**
- the key has the cache disabled
- the response was an error or truncated (`finish_reason != "stop"`)
- **time-sensitive prompt** (`current`, `now`, `today`, `latest`, `status of`, `right now`, `this week`, …), for example `req_no_cache`
- the request asks for `n > 1`, `tools` or functions, or `temperature > 1.0` (non-deterministic intent)
- the request header `Cache-Control: no-cache`

**Cache-hit response:**
- the stored body with **`usage` zeroed**
- `x-prism-cost-usd: 0`, `x-prism-cache: hit`
- `x-prism-provider: cache`, plus `x-prism-cache-origin: alpha/alpha-small` and `x-prism-cache-similarity: 0.94`

Zeroing usage keeps the load-test token sums reconciling exactly with the usage API (billed tokens = 0 on hits). The saved tokens are logged as `tokens_saved`.

**Eviction:**
- TTL (default 24 h, per key)
- max 1,000 entries per key (oldest by `last_hit_at` evicted)
- a `@Scheduled` cleanup every 10 minutes

**Threshold calibration:**
- Thresholds are relative to the embedding model.
- Before we fix the model, a calibration runner (`--prism.mode=cache-calibration`) computes the similarities for the a1/a2 (should hit), a3 (should **not** hit) and b1/b2 (ideally hit) pairs and records them in the verification report.
- If bge-small's paraphrase scores sit below the seeded 0.92, we document a calibration and keep the seed values unchanged where possible.

### 3.7 Metering and budgets
- Price table: `models.input_per_1m`, `output_per_1m`, `NUMERIC(20,10)`, cached in memory.
- `cost = pt × in / 1,000,000 + ct × out / 1,000,000` in **`BigDecimal`** (scale 10, `HALF_UP`), never `double`.
- Header `x-prism-cost-usd` = `cost.setScale(10).toPlainString()` (never scientific notation like `1.6E-5`, which could confuse parsers). The same value is stored in the log, so the sum of the headers equals the usage API.
- Budget: admit if `spent_this_month < budget`. After completion, run an atomic `INSERT … ON CONFLICT (key_id, period) DO UPDATE SET cost_usd = usage_monthly.cost_usd + EXCLUDED.cost_usd …` (no read-then-write).
  - **Documented overshoot:** concurrent in-flight requests (and streams) admitted while budget remains can overshoot by at most their own cost.
  - The budget-demo key ($0.00001) therefore lets exactly one request through (~$0.000016) and rejects the next. That's the demo.
- Month window: `period = first day of the current UTC month`. A new month means a new row (this is "reset-on-read").
- Usage API (`/admin/usage?key=&from=&to=`) aggregates **from `request_logs`** over any window.
  - Accepts ISO datetimes, not just dates, so the load-test window can be isolated exactly.
  - Returns `requests` (served), `cache_hits`, `rejected`, tokens and `cost_usd`.

### 3.8 Rate limiter (correctness under pressure)
- **Algorithm: sliding-window log** per key. An `ArrayDeque<Long>` of admit timestamps.
  - On each request: drop entries older than 60 s; if `size < rpm`, add and admit; otherwise reject with `Retry-After = oldest + 60 − now`.
- **Atomicity (real threads now, unlike asyncio):**
  - `ConcurrentHashMap<keyId, Window>`; each `Window` holds its own `ReentrantLock`.
  - The whole evict-check-add sequence runs inside `lock()`/`unlock()`, so the read-then-write race is impossible.
  - We use `ReentrantLock` rather than `synchronized` to stay virtual-thread-friendly on any JDK.
  - The clock is injected (`java.time.Clock`) for deterministic tests.
- **Proof:** a unit test fires 200 concurrent attempts from a virtual-thread executor, gated by a `CountDownLatch`, and asserts exactly `limit` are admitted.
- **Why not a fixed window:** a 30-request burst that crosses a minute boundary would admit up to 20 with limit 10, and the **load test would fail**. A sliding log is exact.
- **Single instance:** one Render instance. Several instances would each keep their own counters and over-admit. Scaling out goes through the `RateLimiter` interface (P3: a Postgres token bucket in one atomic `UPDATE … RETURNING`, or Redis).
- Response headers: `x-ratelimit-limit`, `x-ratelimit-remaining`.

### 3.9 Security and hygiene
- Provider secrets come from **environment variables only**. The DB stores `api_key_env` (the variable's name), not the secret. Secrets are never logged and never appear in errors; upstream error bodies are replaced with clean gateway messages.
- Virtual keys are stored as **sha256 hashes** plus a display prefix and last 4 characters. Seed keys still work, because the hash is computed at seed time.
- The admin plane needs `X-Admin-Token` (env `ADMIN_TOKEN`), checked by a `OncePerRequestFilter` on `/admin/**`. Spring Security isn't needed for P0.
- CORS (`WebMvcConfigurer`):
  - `/admin/**` only from the Netlify origin.
  - `/v1/**` from the Netlify origin, so the playground works.
  - `exposedHeaders("x-prism-provider","x-prism-cache","x-prism-fallback","x-prism-cost-usd","x-prism-request-id","x-prism-route")`.
- Mock `/admin/config` endpoints are not public. Only `$PORT` is exposed, and they're reached through the admin-protected chaos proxy.
- Actuator: only `health` is exposed publicly.
- Privacy: request logs store a **prompt preview** (first 120 characters) by default, not full bodies. The cache stores the prompt text (it needs it for guard tokens and debugging), scoped to the tenant with a TTL. This is documented.
- **Abuse:** the seed keys are public (they're in the public repo). With mocks, abuse costs nothing. Anything that spends OpenRouter credit (judge, real provider) is gated:
  - gray-zone only
  - a global daily cap
  - `max_tokens` cap
  - real-provider alias allowed for one key only, with a tiny budget

### 3.10 Scalability story (the tutor explicitly grades "10 → 1M requests")
- The gateway is **stateless** except the in-memory limiter, which sits behind an interface. Swapping in a Postgres or Redis limiter gives N instances behind a load balancer.
- **Virtual threads:** thousands of concurrent long streams cost KB each, not MB. Tomcat isn't capped by a 200-thread pool, so long upstream calls don't block unrelated requests. That's the problem statement's "keep long upstream calls from blocking" requirement.
- The OkHttp connection pool to providers is shared. HikariCP bounds DB concurrency.
- Hot-path DB work is minimal:
  - the key lookup is Caffeine-cached
  - the budget check reads 1 row by primary key
  - the cache uses 1 indexed vector query (HNSW at scale)
  - logging and usage share 1 transaction
- Scale path, documented:
  - Redis for limiter and budget counters
  - log writes through a queue with batching
  - time-partitioned `request_logs`
  - read replica for the admin plane
  - HNSW index per key bucket
  - embedder as a separate service or GPU
  - provider-side prompt caching (the "KV cache" idea from the session)
- Gateway added-latency is measured on every request (`total − upstream`) and reported (p50/p95 in the console; percentiles are P2).

---

## 4. Low-Level Design (LLD)

### 4.1 Repository layout (monorepo)
```
prism/
├── backend/                                   # Spring Boot (Maven)
│   ├── pom.xml   mvnw   Dockerfile   docker/entrypoint.sh
│   └── src/
│       ├── main/java/com/prism/gateway/
│       │   ├── PrismApplication.java
│       │   ├── config/        # PrismProperties (records), WebConfig (CORS), HttpClientConfig (OkHttp),
│       │   │                  # VirtualThreadConfig, CacheConfig (Caffeine), OpenApiConfig
│       │   ├── api/
│       │   │   ├── v1/        # ChatCompletionController, ModelsController, dto/ (ChatRequest, ChatResponse, …)
│       │   │   ├── admin/     # UsageController, LogsController, CacheAdminController, ProvidersController,
│       │   │   │              # ChaosController, RoutingController, KeysController(P2)
│       │   │   ├── HealthController   (/health – no DB)
│       │   │   └── error/     # PrismException hierarchy, ErrorType enum, GlobalExceptionHandler
│       │   ├── security/      # AdminTokenFilter, VirtualKeyAuthenticator (hash + Caffeine)
│       │   ├── pipeline/      # GatewayService (orchestrator), RequestContext, PrismHeaders, StreamRelay
│       │   ├── limits/        # RateLimiter (interface), SlidingWindowRateLimiter, BudgetGuard
│       │   ├── routing/       # AliasResolver, ModelTarget, FailoverExecutor, RetryPolicy, AttemptRecord
│       │   ├── routerai/      # DifficultyClassifier, InstructionExtractor, SignalScorer, ExemplarKnn,
│       │   │                  # RouteDecision, LlmJudge (P2)
│       │   ├── cache/         # Embedder (interface), OnnxEmbedder, BagOfWordsEmbedder, SemanticCache,
│       │   │                  # CacheabilityPolicy, GuardTokenExtractor, PromptNormalizer
│       │   ├── provider/      # ProviderAdapter (interface), OpenAiCompatAdapter (OkHttp), ProviderRegistry,
│       │   │                  # SseLineReader, UpstreamResult, UpstreamException
│       │   ├── metering/      # PriceTable, CostCalculator (BigDecimal), UsageService
│       │   ├── logstore/      # RequestLogWriter, RequestLogRepository (JdbcTemplate)
│       │   ├── persistence/   # JdbcTemplate repositories (VirtualKeyRepo, ProviderRepo, ModelRepo, AliasRepo)
│       │   ├── portal/        # MeController (/v1/me/*): team-scoped usage, logs, models, limits
│       │   ├── seed/          # SeedLoader (ApplicationRunner, reads data/*.json, idempotent upsert)
│       │   └── cli/           # RoutingEvalRunner, CacheCalibrationRunner (CommandLineRunner, profile-gated)
│       ├── main/resources/
│       │   ├── application.yml   application-local.yml   application-prod.yml
│       │   ├── db/migration/     V1__init.sql  V2__cache.sql …   (Flyway)
│       │   └── router/exemplars.jsonl                            (OUR exemplars, not the eval set)
│       └── test/java/com/prism/gateway/   unit/ integration/ (Testcontainers) e2e/
├── frontend/                                  # Angular app
│   ├── src/app/ core/ (auth, interceptors, api) features/ (overview, requests, cache, playground,
│   │            providers, routing) shared/
│   ├── src/_redirects   netlify.toml
├── mock/        mock_provider.py              # copied unchanged from pack
├── data/        model_pricing.json seed_keys.json gateway_config.json sample_requests.jsonl routing_eval.jsonl
├── scripts/     smoke_test.py load_test.py validate_pack.py (from pack)  verify.sh
├── docs/        DESIGN.md  API.md  VERIFICATION.md  reports/
├── docker-compose.yml   # local: postgres(pgvector) + gateway(with mocks)
├── render.yaml          # Render blueprint
├── Makefile             # dev, test, eval-routing, smoke, load, verify
└── .github/workflows/ci.yml
```

### 4.2 Key interfaces (Java signatures, not implementation)
```java
interface ProviderAdapter {
  String name();
  UpstreamResult complete(ModelTarget target, JsonNode body, Duration timeout);      // throws UpstreamException
  UpstreamStream openStream(ModelTarget target, JsonNode body, Duration timeout);    // throws before first byte
}
// OpenAiCompatAdapter(baseUrl, apiKey, timeouts) — the mocks AND OpenRouter use this one class

record AttemptRecord(String provider, String model, int status, String error, long latencyMs) {}
interface FailoverExecutor {
  ExecutionResult execute(List<ModelTarget> chain, JsonNode body, Instant deadline);
  StreamExecution executeStream(List<ModelTarget> chain, JsonNode body, Instant deadline);
}   // results carry: servedBy, isFallback, retries, attempts

interface RateLimiter { RateDecision tryAcquire(UUID keyId, int limitPerMinute); }  // allowed, remaining, retryAfter
interface BudgetGuard { void check(VirtualKey key); }                                // throws BudgetExceededException
interface Embedder    { float[] embed(String text); int dimension(); String id(); }  // L2-normalized
interface SemanticCache {
  Optional<CacheHit> lookup(CacheQuery q);        // key, model, contextHash, normHash, guardTokens, vector
  void store(CacheWrite w);
  CacheStats stats(Optional<UUID> keyId);
}
interface DifficultyClassifier { RouteDecision classify(String prompt, float[] vector); }
interface CostCalculator { BigDecimal cost(String model, int promptTokens, int completionTokens); }
interface RequestLogWriter { void write(RequestContext ctx); }   // @Transactional: log + usage upsert
```

### 4.3 PostgreSQL schema (Neon) — Flyway `V1__init.sql`

```sql
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pgcrypto;   -- gen_random_uuid()

-- Tenants / virtual keys
CREATE TABLE virtual_keys (
  id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  team                TEXT NOT NULL UNIQUE,
  key_hash            CHAR(64) NOT NULL UNIQUE,          -- sha256(virtual_key)
  key_prefix          TEXT NOT NULL,                     -- 'prism-sk-search' (display)
  key_last4           TEXT NOT NULL,
  status              TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
  monthly_budget_usd  NUMERIC(20,10) NOT NULL,
  rpm_limit           INT NOT NULL,
  tpm_limit           INT,                               -- P2
  model_allowlist     TEXT[] NOT NULL,
  cache_enabled       BOOLEAN NOT NULL DEFAULT FALSE,
  cache_threshold     NUMERIC(4,3),
  cache_ttl_seconds   INT NOT NULL DEFAULT 86400,
  created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Providers (secret NOT stored; only the env var name)
CREATE TABLE providers (
  name          TEXT PRIMARY KEY,                       -- 'alpha','beta','openrouter'
  base_url      TEXT NOT NULL,
  api_key_env   TEXT NOT NULL,                          -- e.g. 'PROVIDER_ALPHA_KEY'
  adapter       TEXT NOT NULL DEFAULT 'openai_compat',
  timeout_ms    INT  NOT NULL DEFAULT 2000,
  enabled       BOOLEAN NOT NULL DEFAULT TRUE,
  chaos_url     TEXT                                     -- mock admin URL (localhost) for chaos proxy
);

-- Models + price table
CREATE TABLE models (
  name           TEXT PRIMARY KEY,                       -- 'alpha-small'
  provider_name  TEXT NOT NULL REFERENCES providers(name),
  upstream_model TEXT NOT NULL,                          -- name sent upstream (e.g. 'openai/gpt-4.1-nano')
  input_per_1m   NUMERIC(20,10) NOT NULL,
  output_per_1m  NUMERIC(20,10) NOT NULL
);

-- Aliases and ordered chains
CREATE TABLE model_aliases (
  alias         TEXT PRIMARY KEY,                        -- 'fast','smart','auto'
  kind          TEXT NOT NULL CHECK (kind IN ('chain','router')),
  router_config JSONB                                    -- auto: {"simple":"fast","complex":"smart"}
);
CREATE TABLE alias_targets (
  alias     TEXT REFERENCES model_aliases(alias) ON DELETE CASCADE,
  position  SMALLINT NOT NULL,                           -- 0 = primary, 1.. = fallbacks
  model     TEXT NOT NULL REFERENCES models(name),
  PRIMARY KEY (alias, position)
);

-- Request log (one row per data-plane request, incl. rejections)
CREATE TABLE request_logs (
  request_id          UUID PRIMARY KEY,
  key_id              UUID REFERENCES virtual_keys(id),  -- NULL for invalid-key attempts
  key_hint            TEXT,                              -- prefix…last4 of presented key
  requested_model     TEXT,
  route_tier          TEXT,                              -- auto: 'fast'|'smart'
  route_reason        JSONB,
  resolved_provider   TEXT,                              -- NULL for rejections & cache hits
  resolved_model      TEXT,
  status              TEXT NOT NULL,   -- ok|cache_hit|rejected_auth|rejected_validation|rejected_not_found|
                                       -- rejected_allowlist|rejected_rate_limit|rejected_budget|
                                       -- upstream_error|stream_error|client_disconnected
  http_status         SMALLINT NOT NULL,
  error_type          TEXT,
  stream              BOOLEAN NOT NULL DEFAULT FALSE,
  prompt_tokens       INT NOT NULL DEFAULT 0,
  completion_tokens   INT NOT NULL DEFAULT 0,
  tokens_saved        INT NOT NULL DEFAULT 0,            -- cache hits
  usage_estimated     BOOLEAN NOT NULL DEFAULT FALSE,
  cost_usd            NUMERIC(20,10) NOT NULL DEFAULT 0,
  cache               TEXT NOT NULL DEFAULT 'miss' CHECK (cache IN ('hit','miss')),
  cache_similarity    REAL,
  cache_bypass_reason TEXT,
  fallback            BOOLEAN NOT NULL DEFAULT FALSE,
  retries             SMALLINT NOT NULL DEFAULT 0,
  attempts            JSONB,                             -- [{provider,model,status,error,latency_ms}]
  escalated           BOOLEAN NOT NULL DEFAULT FALSE,    -- P2
  latency_ms          INT NOT NULL,
  upstream_latency_ms INT,
  prompt_preview      TEXT,
  created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_logs_key_time ON request_logs (key_id, created_at DESC);
CREATE INDEX ix_logs_time     ON request_logs (created_at DESC);

-- Monthly usage aggregate (budget source of truth, atomic increments)
CREATE TABLE usage_monthly (
  key_id            UUID REFERENCES virtual_keys(id),
  period            DATE NOT NULL,                       -- first day of month (UTC)
  requests          INT NOT NULL DEFAULT 0,
  cache_hits        INT NOT NULL DEFAULT 0,
  rejected          INT NOT NULL DEFAULT 0,
  prompt_tokens     BIGINT NOT NULL DEFAULT 0,
  completion_tokens BIGINT NOT NULL DEFAULT 0,
  cost_usd          NUMERIC(20,10) NOT NULL DEFAULT 0,
  PRIMARY KEY (key_id, period)
);
-- settle:  INSERT … ON CONFLICT (key_id, period) DO UPDATE SET cost_usd = usage_monthly.cost_usd + EXCLUDED.cost_usd, …

-- Semantic cache
CREATE TABLE cache_entries (
  id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  key_id            UUID NOT NULL REFERENCES virtual_keys(id) ON DELETE CASCADE,
  model             TEXT NOT NULL,                       -- requested model/alias
  context_hash      CHAR(64) NOT NULL,
  prompt_text       TEXT NOT NULL,
  prompt_norm_hash  CHAR(64) NOT NULL,
  guard_tokens      TEXT[] NOT NULL DEFAULT '{}',
  embedding         VECTOR(384) NOT NULL,
  embedder          TEXT NOT NULL,                       -- model id; invalidates on embedder change
  response          JSONB NOT NULL,
  origin_provider   TEXT NOT NULL,
  origin_model      TEXT NOT NULL,
  prompt_tokens     INT NOT NULL,
  completion_tokens INT NOT NULL,
  hit_count         INT NOT NULL DEFAULT 0,
  created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_hit_at       TIMESTAMPTZ,
  expires_at        TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_cache_bucket ON cache_entries (key_id, model, context_hash);
CREATE UNIQUE INDEX ux_cache_exact ON cache_entries (key_id, model, context_hash, prompt_norm_hash);
-- P2 at scale: CREATE INDEX … USING hnsw (embedding vector_cosine_ops);
```

Cache stats come from `request_logs` (hits ÷ eligible requests per key), with `cache_entries` providing entry counts and hit counts.

**Persistence:** all tables are accessed through `JdbcTemplate` repositories. `TEXT[]` and `VECTOR` map cleanly with JDBC (`PGvector`, `createArrayOf`), with no Hibernate custom types.

**Key lifecycle columns** (added to `virtual_keys`): `description TEXT`, `rotated_at TIMESTAMPTZ`. Keys are generated as `prism-sk-<team>-<random>` with `SecureRandom`, **returned once** in the create/rotate response, and stored only as a sha256 hash.

### 4.4 API surface

**Data plane**
| Method | Path | Auth |
|---|---|---|
| POST | `/v1/chat/completions` | `Bearer <virtual key>` |
| GET | `/v1/models` | `Bearer <virtual key>`. Lists the aliases this key may use (nice OpenAI-compat touch) |

**Team portal** (`Bearer <virtual key>`; every query is filtered by the calling key, so cross-team reads are impossible)
| Method | Path | Purpose |
|---|---|---|
| GET | `/v1/me` | team profile + limits: team, masked key, budget, RPM, allowed models, cache settings (also used to validate login) |
| GET | `/v1/me/usage?from=&to=` | own spend vs budget, requests, tokens, cache hit rate, rejections |
| GET | `/v1/me/logs?limit=&before=` | own recent requests |
| GET | `/v1/me/models` | own allowed aliases → resolved chain + prices |

Portal calls are **not** counted against the team's RPM limit or logged as data-plane requests.

**Health**
- `GET /health`: liveness only, **no DB call**. This is the keep-alive target, so Neon stays asleep and saves CU-hours.
- `GET /health/ready`: DB, mocks and embedder status.

**Admin** (`X-Admin-Token`)
| Method | Path | Purpose |
|---|---|---|
| GET | `/admin/usage?key=&from=&to=` | one key, or all keys when `key` is omitted |
| GET | `/admin/logs?key=&status=&limit=&before=` | newest first, cursor pagination |
| GET | `/admin/cache/stats?key=` | |
| DELETE | `/admin/cache?key=` | flush (demo reset) |
| GET | `/admin/keys` | all teams, masked keys, limits, status |
| POST | `/admin/keys` | create team `{team, monthly_budget_usd, rpm_limit, model_allowlist, cache_enabled, cache_threshold}` → returns the key **once** |
| PATCH | `/admin/keys/{id}` | edit budget, RPM, models, cache settings |
| POST | `/admin/keys/{id}/rotate` | new key returned once; old key stops working immediately |
| POST | `/admin/keys/{id}/disable` · `/enable` | disabled key → 401 on API and portal |
| GET | `/admin/whoami` | validates the admin token (login) |
| GET | `/admin/providers` | config without secrets |
| GET | `/admin/providers/health` | P2 |
| POST | `/admin/providers/{name}/chaos` | body `{mode, latency_ms, fail_rate}` → mock |
| POST | `/admin/route/classify` | `{prompt}` → decision (playground) |
| POST | `/admin/route/eval` | runs the eval set → report |

The API is also documented at `/swagger-ui` (springdoc).

**Error contract** (OpenAI shape `{"error":{"message","type","code"}}`, produced by `GlobalExceptionHandler`)
| Case | HTTP | type |
|---|---|---|
| missing/invalid key, disabled key | 401 | `authentication_error` |
| malformed body / empty messages | 400 | `invalid_request_error` |
| unknown model/alias | 404 | `not_found_error` |
| model not in allowlist | 403 | `model_not_allowed` |
| RPM exceeded | 429 | `rate_limit_exceeded` (+`Retry-After`) |
| budget exhausted | 402 | `budget_exceeded` |
| all providers failed / timeout | 502 / 504 | `upstream_error` / `upstream_timeout` |
| mid-stream failure | SSE error event | `upstream_stream_error` |

All responses, errors included, carry the `x-prism-*` headers (defaults: provider `none`, cache `miss`, fallback `false`, cost `0`), plus `x-prism-request-id`.

### 4.5 Configuration (environment variables → `application-prod.yml`)
```
SPRING_PROFILES_ACTIVE  prod
DATABASE_URL            jdbc:postgresql://<neon-host>/<db>?sslmode=require   (+ &prepareThreshold=0 if using the pooled host)
DATABASE_USER / DATABASE_PASSWORD
ADMIN_TOKEN             long random string
CORS_ORIGINS            https://<site>.netlify.app,http://localhost:4200
PROVIDER_ALPHA_KEY=mock-key-alpha   PROVIDER_BETA_KEY=mock-key-beta
OPENROUTER_API_KEY      (P2; Render secret only — NEVER in git)
PRISM_EMBEDDER          onnx-bge-small | onnx-minilm | bow
PRISM_FEATURES_JUDGE    false (P2)
JAVA_TOOL_OPTIONS       -XX:MaxRAMPercentage=55 -XX:+UseSerialGC -Xss512k -XX:TieredStopAtLevel=1 (tuned in spike)
PORT                    (Render injects → server.port=${PORT:8080})
```

### 4.6 Screens (one Angular app, two roles)

**Login** (P0): two tabs, **Team** (virtual key → `GET /v1/me`) and **Admin** (admin token → `GET /admin/whoami`). The credential is kept in `sessionStorage` and dropped on logout. Route guards keep teams out of admin pages.

**Team portal screens (P1):**
| Screen | Content |
|---|---|
| Dashboard | spent vs monthly budget (progress bar), requests, tokens in/out, cache hit rate, rejections (this month) |
| Activity | own recent requests: time, model → served by, status, tokens, cost, cache, fallback, latency; row drawer with route reason |
| Models | own allowed aliases (`fast`, `smart`, `auto`) → primary + fallbacks + price per 1M tokens |
| Playground | chat with own key; streaming toggle; live tokens; `x-prism-*` headers panel |
| My Limits | RPM, budget, allowed models, cache on/off + threshold (read-only); "contact your platform admin to change" |

**Admin console screens:**
| Screen | Tier | Content |
|---|---|---|
| Overview | P0 | KPI tiles (requests, spend, cache hit rate, fallback rate, error rate, avg gateway overhead) + **usage by key** table (spend vs budget bar, tokens, requests, rejections) |
| Requests | P0 | **recent requests** table: time, key, requested→resolved, status chip, tokens, cost, cache, fallback, retries, latency. Filters by key and status. Auto-refresh every 5 s (RxJS `timer`). Row drawer shows route_reason and attempts |
| Cache | P0 | **hit rate** overall and per key, entries, top hit entries, flush button |
| Playground | P1 | choose a seed key, model and stream toggle, then send. Live tokens via `fetch` stream, response headers panel, sample prompts from `sample_requests.jsonl` and the eval set |
| Providers & Chaos | P1 | alpha and beta cards with Down / Slow 3 s / Flaky 30% / Restore buttons, current mode, last-minute success rate |
| Routing | P1 | Run eval → accuracy + per-case table (expected, actual, ✓/✗, reason), baseline comparison, single-prompt classifier |
| Keys | P1 | teams table (masked key, budget, RPM, models, cache, status); Create team (key shown once with copy button); Edit; Rotate; Disable/Enable |
| Charts | P2 | spend by day and model, latency percentiles |

### 4.6.1 Personas and flows
- **Team (tenant), the actual user.** For example, the Search team building a search feature. It has no signup: the **platform admin creates the team and issues its virtual key**. The same key is used by the team's app to call the API and by the team's people to log into the team portal (as with OpenRouter keys). Several people in one team share the team's key; separate environments become separate teams (`search-prod`, `search-dev`).
- **Platform admin.** Logs in with the admin token. Manages teams and keys, watches all usage, runs the chaos drill and the routing eval. The tutor uses this role for the demo.
- **Application caller.** The team's service, calling `POST /v1/chat/completions` with the key and reading the `x-prism-*` headers. The Playground simulates it in the browser.

**Key lifecycle**
```
 Admin: Keys → Create team (budget, RPM, models, cache)
   → Prism generates prism-sk-<team>-<random>, stores sha256 only, shows the key ONCE
   → Admin sends it to the team lead (Slack DM / email / vault)
 Team: puts key in app .env → app calls /v1/chat/completions
       logs into Team portal with the key → sees only its own data
 Leaked/lost → Admin "Rotate": old key dies immediately, new key shown once
 Offboarded  → Admin "Disable": API + portal return 401
 Change limits → Admin "Edit": effective within ~30 s (key cache TTL)
```
The 4 teams from `seed_keys.json` (search, research, free-tier, budget-demo) are created automatically at startup with their given key values.

**Flows**
```
Team flow:   Login (Team tab, virtual key) → Dashboard ─┬→ Activity → row drawer
                                                        ├→ Models
                                                        ├→ Playground (own key)
                                                        └→ My Limits
Admin flow:  Login (Admin tab, admin token) → Overview ─┬→ Requests → row drawer (route reason, attempts)
                                                        ├→ Cache (hit rate per team, flush)
                                                        ├→ Keys (create / edit / rotate / disable)
                                                        ├→ Providers & Chaos (down/slow/flaky/restore)
                                                        ├→ Routing (run eval, classify one prompt)
                                                        └→ Playground (pick any team's key)
Caller flow: app/curl → /v1/chat/completions (Bearer key) → response + x-prism-* headers
             → appears in Activity (team) and Requests (admin) within ≤5 s
```

Layout: left side-nav (items depend on role) and a top bar (role badge + team name, gateway health dot, auto-refresh toggle, logout). Plain Angular Material tables and cards; polish isn't graded.

### 4.7 Testing strategy
- **Unit (JUnit 5 + AssertJ):**
  - `CostCalculator` (BigDecimal, scale, unknown model, budget-demo math)
  - `SlidingWindowRateLimiter`: 200 concurrent virtual threads + `CountDownLatch` → exactly `limit` admitted; window slide with a fixed/mutable `Clock`
  - allowlist and `AliasResolver`
  - `CacheabilityPolicy`, `GuardTokenExtractor`, `PromptNormalizer`
  - `SignalScorer` and `DifficultyClassifier`
  - `RetryPolicy` decision table
  - error mapping
- **Integration (`@SpringBootTest` + Testcontainers `pgvector/pgvector:pg16`):**
  - Upstreams are OkHttp `MockWebServer` (scripted 503, 500, slow, mid-stream cut) **and** the real Python mocks started as processes.
  - Covers:
    - header contract
    - stream pass-through and pacing
    - failover, timeout, retries
    - mid-stream behaviour
    - budget-demo flow
    - **cache isolation across keys**
    - concurrent reconciliation (log sums == usage table)
- **E2E:** the provided `smoke_test.py` and `load_test.py` against docker-compose locally **and** against the deployed URL. `make verify` writes the outputs to `docs/reports/`.
- **Eval:** `make eval-routing` + `make cache-calibration`.
- **CI (GitHub Actions):** `./mvnw verify` (unit + Testcontainers) + Angular build + smoke test against the compose stack on every push.

---

## 5. Deployment (end to end, free)

### 5.1 Container (Render)
- **Multi-stage `Dockerfile`:**
  1. `maven:3-eclipse-temurin-25`: `./mvnw -DskipTests package`. Optionally a **CDS/AOT-cache training run**, which cuts JVM startup by roughly 30–50% (important on 0.1 CPU).
  2. `eclipse-temurin:25-jre` + `python3` (stdlib only, for the mocks): copy the jar, `mock/`, `data/`.
- `docker/entrypoint.sh`:
  1. `python3 /app/mock/mock_provider.py --port 9001 --name alpha &`
  2. `python3 /app/mock/mock_provider.py --port 9002 --name beta &`
  3. `exec java $JAVA_TOOL_OPTIONS -jar /app/prism-gateway.jar` (Flyway migrations and `SeedLoader` run at startup, idempotently)
  - (Upgrade: a tiny supervisor such as `tini` + a restart loop, so a crashed mock restarts.)
- Render settings:
  - health check path `/health`
  - environment variables from §4.5
  - region = the same region as Neon
  - auto-deploy from `main`
- Provider URLs point at `http://127.0.0.1:9001/v1` and `:9002`. Splitting the mocks into separate services later only means changing config.

### 5.2 Database (Neon)
- Create a project in the matching region. Postgres 16+.
- Flyway runs `CREATE EXTENSION vector`.
- Use the **direct** (non-pooled) host. HikariCP is already our pool. If we ever use the pooled host, add `prepareThreshold=0` (pgJDBC prepared statements vs PgBouncer transaction mode).
- HikariCP:
  - `maximumPoolSize` 5–10
  - `minimumIdle` 0, so idle connections don't keep Neon awake
  - `connectionTimeout` 10 s, to absorb Neon's wake-up time
  - `keepaliveTime` off

### 5.3 Frontend (Netlify)
- Base dir `frontend/`, build `npm ci && npm run build`, publish `dist/<app>/browser`.
- `_redirects`: `/*  /index.html  200` (Angular deep links).
- Env `PRISM_API_URL` → written into `environment.prod.ts` at build time by a small pre-build script.

### 5.4 Keep-alive
- cron-job.org or UptimeRobot hits `https://<render>/health` every 10 minutes. 24/7 is ~720 hours, inside the 750-hour allowance (only if this is the **only** free Render service).
- `/health` doesn't touch the DB, and Hikari keeps no idle connections, so Neon still scales to zero.
- Before recording the video or sending the link, warm up both by opening the console.

### 5.5 Local development
- `docker-compose up`: `pgvector/pgvector:pg16` + gateway with mocks.
- Or `./mvnw spring-boot:run -Dspring-boot.run.profiles=local` with the mocks started via `make mocks`.
- `ng serve` with a `proxy.conf.json` to `localhost:8080`.
- The same image runs locally and on Render.

### 5.6 Release checklist (go-live gate)
1. All P0 rows in §1 are checked.
2. Smoke test passes against the **deployed** URL (paste the output).
3. Load test against the deployed URL: zero over-admission, totals == `/admin/usage` for the window.
4. Routing eval report committed.
5. Chaos drill works from the console on the deployed link.
6. README, DESIGN, VERIFICATION and API docs are complete. Secrets are scanned (no `sk-or-` in git history).
7. Video recorded. Submit the repo link, console link, API base URL, admin token (sent privately) and the seed keys.

---

## 6. Risks and go-live blockers (flagged)

| # | Risk | Severity | Mitigation (built into the design) |
|---|---|---|---|
| B1 | **OpenRouter key sits in plaintext** in `openrouterdetails.txt`, and the repo must be public | 🔴 | Build the repo in a separate folder; never copy that folder in; `.gitignore` `.env`; key only in Render secrets; run a secret scan before pushing; rotate it if it ever leaks |
| B2 | Mocks and their chaos endpoints must exist in the deployed environment | 🔴 | Python mocks inside the container + admin chaos proxy (L1, L2) |
| B3 | **Render free tier = 0.1 CPU / 512 MB vs JVM + ONNX embedder + 2 Python mocks.** Spring Boot heap and metaspace (~200–300 MB) + quantized model (~30–130 MB) + mocks (~40 MB) is tight. **JVM startup on 0.1 CPU can take 60–120 s** | 🔴 | **Day-1 spike** to measure RSS, startup and embed latency. Tune flags (SerialGC, `MaxRAMPercentage`, small stacks), use the quantized model, CDS/AOT cache, no unused starters. **Plan B: HF Spaces (2 vCPU / 16 GB)**. Plan C: bag-of-words embedder |
| B4 | Smoke test salts vs semantic cache: a 2nd run fails "first request is a miss" | 🔴 | Guard-token rule (§3.6) |
| B5 | Load test reconciliation broken by cache hits returning the original `usage`, by `double` rounding, or by scientific notation in the cost header | 🟠 | Zero usage on hits; BigDecimal; `toPlainString()` with 10 decimals; usage API accepts datetime windows |
| B6 | Fixed-window limiter over-admits across a minute boundary | 🟠 | Sliding-window log (§3.8) |
| B7 | Limiter race with real threads (virtual threads run in parallel) | 🟠 | Per-key `ReentrantLock` around evict-check-add; concurrency unit test |
| B8 | Render sleeps after 15 min, plus JVM boot → the tutor sees a long cold start | 🟠 | Keep-alive pinger; warm up before demo; CDS |
| B9 | Keep-alive or idle DB connections would burn Neon's 100 CU-hours | 🟠 | `/health` makes no DB call; Hikari `minimumIdle=0` |
| B10 | Browser can't read `x-prism-*` headers; Angular deep links 404 on Netlify | 🟠 | CORS `exposedHeaders`; `_redirects` |
| B11 | pgJDBC prepared statements vs Neon's pooled (PgBouncer) endpoint | 🟡 | Direct host, or `prepareThreshold=0` |
| B12 | SSE buffered by Tomcat or compression; async request timeout cuts long streams | 🟡 | `flush()` per event; no compression for `text/event-stream`; `spring.mvc.async.request-timeout=120s`; verify pacing on the deployed URL in phase 3 |
| B13 | Slow-mock drill (3 s) doesn't fire the timeout if it's set to 5 s+ | 🟡 | Per-provider OkHttp timeouts, 2 s for mocks |
| B14 | Public seed keys + real LLM calls = credit burn | 🟡 | Judge gray-zone only + daily cap; real-provider alias gated |
| B15 | Thresholds 0.92/0.85 assume a certain embedding scale | 🟡 | Calibration runner; document similarities; pick the embedder that clears a1/a2 and rejects a3 |
| B16 | pgvector extension not enabled on Neon | 🟡 | `CREATE EXTENSION` in `V1__init.sql` |
| B17 | Neon cold wake-up (~seconds) on the first query after idle | 🟡 | Hikari `connectionTimeout` 10 s; warm-up before demo |
| B18 | Library compatibility on Spring Boot 4 / Java 25 (LangChain4j embeddings, pgvector, springdoc) | 🟡 | Verify in phase 0; fall back to Boot 3.5 + Java 21 (both LTS-grade, same design) |
| B19 | "Deploy at the end" surprises | 🟠 | **Walking-skeleton deploy in phase 0** (hello-world through Netlify → Render → Neon), then continuous deploys |

**Not blockers (by design):** OpenRouter outages or limits (the router's Layer 1 and the mocks are fully offline) · UI polish (not graded) · P2 features (flagged off).

---

## 7. Build plan (phases with exit criteria)

| Phase | Scope | Exit criteria |
|---|---|---|
| **0. Skeleton + deploy + spike** | Monorepo, Spring Boot `/health`, multi-stage Dockerfile with mocks, Neon + Flyway V1, Angular shell on Netlify, CORS, keep-alive. **Spike on Render: RSS, startup time, ONNX embed latency** (decide Render vs HF Spaces) | Netlify page calls the API, which reads Neon. Memory and startup are acceptable |
| 1. Core pass-through | SeedLoader, schema, `/v1/chat/completions` non-stream via `OpenAiCompatAdapter`, header contract, error contract, request log | curl to the deployed URL shows the headers; log rows appear |
| 2. Keys & money | Hashed-key auth, allowlist, sliding-window limiter, BigDecimal cost, budget + usage_monthly, usage API | Load test: 0 over-admission + reconciliation; budget-demo works |
| 3. Streaming & reliability | `StreamingResponseBody` relay + tap, OkHttp timeouts, retry/backoff, failover, mid-stream behaviour, chaos proxy | Smoke [2] passes on the deployed URL with visible pacing; chaos drill (down/slow/flaky/restore) works |
| 4. Intelligence | ONNX embedder, semantic cache (exact → semantic + guards + cacheability), calibration, router Layer 1, eval runner and endpoint | Smoke test fully green ×2 runs in a row; eval ≥ 90% |
| 5. Console | Overview, Requests, Cache (P0) → Playground, Chaos, Routing (P1) | Demo flow 1–10 runs entirely from the browser plus the scripts |
| 6. Verify & docs | Tests, CI, README, DESIGN, API, VERIFICATION with outputs, video | **GO LIVE + submit** |
| 7+. Good To Have | P2 list in order, each behind a flag, each deployed independently | — |

---

## 8. Decisions

| Decision | Status |
|---|---|
| Backend: **Spring Boot (Java)** | ✅ decided by you |
| UI roles: **Team portal (login with virtual key) + Admin console (admin token)**, OpenRouter-style; admin issues keys; no email/password accounts | ✅ decided by you |
| Persistence: JdbcTemplate only (no JPA) | ✅ (memory/startup on Render) |
| Deployment: build deploy-ready, **deploy only after you approve the local result** | ✅ decided by you |
| Frontend: **Angular** | ✅ decided by you |
| DB: **PostgreSQL on Neon** (+ pgvector) | ✅ decided by you |
| Hosting: Render (Docker) + Neon + Netlify | ✅ decided by you; Plan B HF Spaces pending the phase-0 spike |
| Java 25 (installed locally) + Spring Boot 4.x | ✅ (fallback Boot 3.5 only if a library breaks) |
| Spring MVC + virtual threads, imperative code (no WebFlux) | ✅ decided by you |
| Maven + Maven Wrapper | ✅ decided by you |
| Embedder: in-process ONNX (all-MiniLM-L6-v2 quantized first, smallest RAM; bge-small if RAM allows) + BoW fallback flag | ✅ |
| OpenRouter only for P2 (gray-zone judge, optional real provider) | ✅ |
| Backend host: Render free (Docker) | ✅ decided by you |
| Submission deadline | ✅ **tomorrow**. Day 1 = all P0 working locally + deployed. Day 2 = P1 polish, P2 escalation, docs, verification report, video |

---

## 9. As built: implementation notes and deviations from this plan

The build follows the design above. Where it differs, the reason came out of real measurement:

| Area | Plan | As built | Why |
|---|---|---|---|
| Spring Boot version | 4.x | **4.2.0** on Java 25 (Jackson 3) | latest stable at build time; all libraries compatible |
| Persistence | JPA for CRUD + JdbcTemplate | **JdbcTemplate only** | lower memory and startup on 512 MB / 0.1 CPU; explicit SQL everywhere |
| `virtual_keys` | `key_prefix` + `key_last4` | single **`key_hint`** column (`prism-sk-search…2b3c`) | simpler; same display purpose |
| `request_logs` | — | added **`cache_lookup`** and **`escalated`** columns | cache hit rate = hits ÷ lookups; escalation is visible |
| Embedder | bge-small first | **all-MiniLM-L6-v2 (quantized)** via LangChain4j's ONNX module, with a custom `OrtSession` | smallest footprint; the paraphrase pair A hits at the seeded 0.92 threshold (0.934) and the near-miss a3 misses (0.73) |
| Embedding text | full prompt | prompt **with guard tokens (IDs/numbers) removed** | a shared random salt was inflating unrelated-prompt similarity (a1/a3: 0.73 → 0.80); IDs are already matched exactly by the guard |
| ONNX threads | default | **= JVM available processors (max 4)**, `PRISM_EMBEDDER_THREADS` to override | the default (host cores) oversubscribed a 0.1 CPU container, stalled requests and exhausted the DB pool |
| Router exemplars | embedded at startup | **precomputed at image build** (`--prism.mode=precompute-exemplars`), loaded in the background | saves about 50 s of CPU at cold start on Render free |
| Embedder load | eager | **background thread** (`AsyncEmbedder`); requests wait until it's ready, `/health` answers right away | the port binds sooner on slow hosts |
| Log write timing | after the response | **committed before** the response / final `[DONE]` | on a slow CPU the client could query the usage API before the log landed (a reconciliation race) |
| DB pool exhaustion | 500 | **503 `gateway_overloaded`** + `Retry-After` | clean, retryable error |
| HTTP client | OkHttp, no transparent retry | `retryOnConnectionFailure(true)` | the HTTP/1.0 mocks close connections; OkHttp reused stale pooled connections and every 2nd request paid a 200 ms fake retry. Only stale-connection failures are retried transparently; HTTP errors and timeouts remain executor decisions |
| Streaming implementation | `StreamingResponseBody` | **direct `HttpServletResponse` writes** on the request's virtual thread | the simplest correct pass-through: write + flush per SSE line, headers set after the upstream answers |
| Cached stream replay | single chunk (Must Have) | **paced word-by-word replay** (good-to-have done) | — |
| Escalation | Good To Have | **implemented** (`PRISM_ESCALATION=true`) | `[refuse]` / empty answers from the cheap tier are retried on `smart` when the key may use it (or asked for `auto`) |
| Key management | Good To Have | **implemented**, plus `reset-usage` | needed for the team-login flow; reset lets the budget demo be repeated |
| Router held-out set | — | `data/routing_holdout.jsonl` (24 prompts) | a control for overfitting: 24/24 |
| Local dev proxy | `/v1`, `/admin` | **`/api` prefix** stripped by the Angular proxy | `/admin/*` is also an Angular route; reloading the page used to hit the API |
| Mock ports (this dev machine) | 9001/9002 | configurable via `PRISM_*_URL` | port 9001 was taken locally; the container still uses 9001/9002 |
| Real provider | P2 (optional) | **OpenRouter as a third provider** behind `real-fast` / `real-smart` / `real-auto`; the graded aliases stay on mocks | real answers for demos without touching deterministic grading; key only via env, `max_tokens` cap, admin-issued keys only, auto-disabled without a key |
| Escalation target | hard-coded `fast → smart` | **per-alias `escalate_to`** in gateway_config (`fast → smart`, `real-fast → real-smart`) | works for any tier pair |
| Router judge timeout | 1.5 s | **4 s default, configurable**; fallback decisions not cached | OpenRouter latency is 1.3–2 s; a 1.5 s timeout made the judge always fall back |
| Semantic lookup | top-5 nearest, then guard check in Java | **guard-token equality inside SQL**, LIMIT 1 | identical-vector entries with other salts crowded out the correct entry after repeated smoke runs (found and fixed, regression-tested) |
| Request deadline | 12 s | **60 s** (per-provider timeouts still 2 s for mocks) | real model answers can take longer than 12 s; mock drills are governed by per-provider timeouts |
| Production safety | env-driven config | **`ProductionGuard`**: on Render (`RENDER=true`) or with `PRISM_PRODUCTION=true`, refuse to start without a strong `ADMIN_TOKEN`, a non-localhost `CORS_ORIGINS`, and `DATABASE_URL` | the repo is public, so the development default token would grant admin access |
| Neon URL | manual JDBC URL | **`DatabaseUrl`** converts `postgresql://user:pass@host/db?sslmode=require&channel_binding=require` (also with a `psql '…'` wrapper) to JDBC; `channel_binding` → `channelBinding` | pgJDBC silently ignores libpq-only parameters; translating them keeps channel binding enforced |
| Mock providers in the container | plain `mock_provider.py` | **`backend/docker/run_mock.py`** runs it unchanged, bound to 127.0.0.1; `PORT=10000` pinned | Render detected the mocks' `0.0.0.0:9001` and routed public traffic to the mock |
| Netlify build | env placeholder | **build fails** without an https `PRISM_API_URL` on Netlify/CI | prevents a "successful" deploy that calls localhost |
| Local vs prod | — | **same code**; `start-local.sh` ignores the Neon `DATABASE_URL` in `.env` unless `USE_NEON=1` | `neon init` writes the cloud URL into `.env` |
