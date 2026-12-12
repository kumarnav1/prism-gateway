# Prism Verification Report

Every number below comes from an actual run, against the mock providers `alpha` and `beta`. Raw outputs are in [`reports/`](reports/). To reproduce against a running gateway:

```bash
GATEWAY=http://localhost:8080 ADMIN_TOKEN=prism-admin-dev-token bash scripts/verify.sh
```

| Check | Result |
|---|---|
| Smoke test (`scripts/smoke_test.py`), run twice in a row | **17 passed, 0 failed, 1 warning** on both runs |
| Load test (`scripts/load_test.py`, 30 requests, concurrency 10, limit 10) | **10 accepted, 20 rejected: zero over-admission** |
| Accounting reconciliation (load test vs usage API) | **Exact**: requests, prompt tokens, completion tokens and cost all match |
| Routing eval (`data/routing_eval.jsonl`) | **20/20 = 100%** (length-only baseline: 11/20 = 55%) |
| Routing held-out set (`data/routing_holdout.jsonl`, never used for tuning) | **24/24 = 100%** (baseline: 10/24 = 41.7%) |
| Automated tests (`./mvnw test`) | **65 passed, 0 failed** (50 unit + 15 end-to-end integration) |
| **Live deployment** (Render + Neon + Netlify) | Smoke 17/0 ×2, load test 0 over-admission with **exact reconciliation against the live usage API**, streaming not buffered, live failover drill, real LLM call, routing eval 20/20 (§13) |
| Real LLM calls via OpenRouter (`real-*` aliases) | Work end to end; Prism's metered cost **equals OpenRouter's reported cost** on every call (§11) |
| Failure drill (down / slow / flaky / restore) | All behave as designed (see §5) |
| Constrained container (512 MB RAM, 0.1 CPU, same as Render free) | Smoke passes; load test 0 over-admission, exact reconciliation; ready in about 76 s |

---

## 1. Smoke test

```
python3 scripts/smoke_test.py --url http://localhost:8080 --key prism-sk-search-1a2b3c --model fast
```

Full output for both runs is in [`reports/smoke_test.txt`](reports/smoke_test.txt). Summary of each run:

```
[1] Non-streaming completion + header contract     PASS x6  (x-prism-provider alpha/alpha-small, cache miss, cost 0.0000147000)
[2] Streaming                                       PASS x4  (text/event-stream, 24 data lines, ends with [DONE])
[3] Auth                                            PASS     (401)
[4] Unknown model                                   PASS x2  (404 + error body)
[5] Semantic cache: exact repeat                    PASS     (hit)
[6] Semantic cache: paraphrases                     PASS pair A (hit) · WARN pair B (miss) · PASS "at least one pair hit"
[7] Semantic cache: unrelated prompt                PASS     (miss)
  17 passed, 1 warnings, 0 failed
```

**Why we run it twice.** The smoke test puts a random salt in front of every prompt, for example `(3fa9c2d1) What is a load balancer?`. A semantic cache built on embeddings alone would match the second run's prompts against the first run's entries, and fail "first request is a cache miss". Prism requires **guard tokens** (numbers, IDs, hex strings, quoted literals) to match exactly. Differently salted prompts therefore never collide, while same-salt paraphrases still hit. Run 2 passes because of this.

**About the pair B warning.** The smoke test marks this check as warning-level (soft), and it needs at least one of the two pairs to hit; pair A does.
- Pair B is "What is the refund policy for annual plans?" vs "If I bought an annual plan, can I get my money back?"
- The two share almost no vocabulary. With our local embedding model (all-MiniLM-L6-v2, quantized) their cosine similarity is **0.69**, well below the search key's seeded threshold of 0.92.
- Lowering the threshold far enough for pair B to hit would also let the near-miss `req_cache_a3` hit (0.73). That would be a false cache hit, which is worse than a miss.
- A larger embedding model would likely close this gap; see Known limitations.

## 2. Semantic cache calibration

Run with `java -jar target/prism-gateway.jar --prism.mode=cache-calibration`. The embedding model is all-MiniLM-L6-v2 (quantized, 384 dimensions), in-process via ONNX. IDs and numbers are stripped before embedding because guard tokens already match them exactly.

| Pair | Cosine | Guard tokens | Hit at 0.92 (search) | Hit at 0.85 (free-tier) | Expected |
|---|---|---|---|---|---|
| `req_cache_a1` / `req_cache_a2` (paraphrase) | **0.9344** | same | **HIT** | **HIT** | hit ✓ |
| `req_cache_a1` / `req_cache_a3` (password reset vs 2FA reset) | 0.7318 | same | miss | miss | miss ✓ |
| `req_cache_a2` / `req_cache_a3` | 0.7242 | same | miss | miss | miss ✓ |
| `req_cache_b1` / `req_cache_b2` (paraphrase) | 0.6907 | same | miss | miss | hit ✗ (see §1) |
| `req_cache_a1` / `req_cache_b1` (unrelated) | 0.0985 | same | miss | miss | miss ✓ |
| `req_no_cache` ("current status of payments") | — | — | never cached: `time_sensitive` bypass | | ✓ |

The seeded thresholds (0.92 and 0.85) are used unchanged.

**Tenant isolation (verified live and in `GatewayIntegrationTest`).** The same prompt is a hit for the team that cached it and a **miss** for any other team, because the cache bucket is (key, requested model, conversation context).

## 3. Load test and accounting reconciliation

```
python3 scripts/load_test.py --url http://localhost:8080 --key prism-sk-free-7g8h9i --model fast \
        --requests 30 --concurrency 10 --rpm-limit 10
```

```
Burst finished in 0.3s
  accepted (200):      10
  rate limited (429):  20
  latency avg/p95 ms:  267 / 298

Client-side accounting totals - compare with your usage API for this key:
  accepted requests:   10
  prompt tokens:       120
  completion tokens:   256
  sum of cost headers: 0.000172 USD (10 of 10 had a numeric header)

Over-admission check OK: 10 accepted <= limit 10.
```

Usage API for the same key and window (`GET /admin/usage?key=prism-sk-free-7g8h9i&from=<burst start>`):

```
  accepted requests:   10
  prompt tokens:       120
  completion tokens:   256
  cost_usd:            0.0001716000 USD     (the load test prints the same sum rounded to 6 decimals: 0.000172)
  rejected (429):      20
  errors:              0
```

**Why these numbers are exact:**
- **Rate limiter:** a sliding-window log per key. The evict-check-add sequence runs under one per-key lock, so there's no read-then-write gap, and a burst that crosses a minute boundary can't be admitted twice. A unit test fires 200 concurrent virtual threads and admits exactly `limit`, repeated 5 times.
- **Cost:** computed from the **provider-reported** `usage` with `BigDecimal` and 10 decimal places. The same value goes into the header and the log.
- **Usage counter:** one atomic `INSERT … ON CONFLICT DO UPDATE SET cost = cost + EXCLUDED.cost`.
- **Ordering:** the request log and usage row are committed **before** the response (or the final stream `[DONE]`) is sent. A client that has its answer can query the usage API straight away and see it.
- **Cache hits:** reported with zero `usage` and `$0`, so client-side token sums still match billed tokens.

## 4. Routing eval (`auto`)

One command: `java -jar target/prism-gateway.jar --prism.mode=eval-routing` (or `make eval-routing`, or `POST /admin/route/eval`). The admin console has a "Run eval" button on its Routing page.

```
id         expected actual   ok  baseline score
route_001  fast     fast     ✓   fast     0.027
route_002  fast     fast     ✓   fast     0.092
route_003  fast     fast     ✓   fast     0.132
route_004  fast     fast     ✓   fast     0.232
route_005  fast     fast     ✓   fast     0.092
route_006  fast     fast     ✓   smart    0.132    trap: long input, trivial lookup
route_007  fast     fast     ✓   smart    0.361    trap: long input, trivial extraction
route_008  fast     fast     ✓   fast     0.092
route_009  fast     fast     ✓   fast     0.204
route_010  fast     fast     ✓   smart    0.177    trap: longer input, trivial rewrite
route_011  smart    smart    ✓   fast     0.909    trap: short but hard proof
route_012  smart    smart    ✓   fast     0.749    trap: short multi-step estimation
route_013  smart    smart    ✓   fast     0.990    trap: short deep systems reasoning
route_014  smart    smart    ✓   fast     0.998
route_015  smart    smart    ✓   fast     0.921
route_016  smart    smart    ✓   smart    0.909
route_017  smart    smart    ✓   smart    0.965
route_018  smart    smart    ✓   smart    0.943
route_019  smart    smart    ✓   smart    0.955    trap: shortish expert debugging
route_020  smart    smart    ✓   fast     0.819    trap: short but requires a proof

Router accuracy: 20/20 = 100.0%   Length-only baseline: 11/20 = 55.0%
```

**Method (layer 1, local, a few ms, no extra LLM call):**
```
score = 0.65 · sigmoid(0.9 · signalScore) + 0.35 · (share of the 5 nearest exemplars labelled smart)
tier  = smart if score ≥ 0.5, else fast
```
- **Signal score:** weighted cues on what the prompt *asks for*:
  - push towards smart: prove/derive, design + schema/system, trade-offs, "why can…", estimate + show reasoning, most likely causes, migration plan/rollback, algorithm/complexity, compare + recommend, distributed-systems depth terms
  - push towards fast: what/who is, convert, translate, extract, define, rewrite/polite, one-line, "is N divisible"
  - long quoted passages are treated as context, not instructions
- **kNN:** cosine similarity against **our own 64 exemplar prompts** (`backend/src/main/resources/router/exemplars.jsonl`), written separately from the eval set.
- `expected_tier` is never read by the router, only by the evaluator.
- Every decision logs its reason, for example `smart: signals [proof_request(+3.0), domain_depth(+0.8)] (signal score +3.8), kNN 4/5 smart, score 0.91`. It appears in `request_logs.route_reason`, the `x-prism-route` header and the console's request drawer.

**Honesty check (held-out set).** I wrote the cue list while reading the 20 eval prompts, so a 100% score on that set could be overfitting. As a control I wrote 24 *new* labelled prompts (`data/routing_holdout.jsonl`), including the same kinds of trap, and evaluated once without retuning:

```
Router accuracy: 24/24 = 100.0%   Length-only baseline: 10/24 = 41.7%
```

The closest call was `hold_023` ("Analyze the risks of letting users upload SVG files…", score 0.535, correctly smart). Prompts near the 0.5 boundary are where the optional layer-2 LLM judge (§ design 3.5, off by default) would be consulted.

**Misses:** none on either set. On harder real-world traffic the likely failure modes are domain-expert questions phrased as simple lookups, and simple tasks phrased with "explain"/"design" vocabulary.

## 5. Failure drill (mock failure injection via the admin chaos proxy)

All of these were run live through `POST /admin/providers/{name}/chaos` (the console's "Providers & Chaos" buttons), using the `search` key with the `fast` alias.

| Drill | Observed |
|---|---|
| alpha `{"mode":"down"}` | `200`, `x-prism-provider: beta/beta-small`, `x-prism-fallback: true`; log attempts `[alpha 503, beta 200]`, retries 0 (no pointless retries against a dead provider). Streaming request: also served by beta, `fallback: true`, ends with `[DONE]` |
| alpha `{"latency_ms":3000}` | Per-provider timeout (2 s) fires; served by beta in **2.02 s**, `fallback: true`; attempt logged as `timeout after 2002 ms` |
| alpha `{"fail_rate":0.3}` | 10/10 requests succeeded on alpha; **2 retries** absorbed the injected 500s (exponential backoff 200 ms → 400 ms), `fallback: false` |
| restore alpha | Next request goes straight back to `alpha/alpha-small`, `fallback: false` |
| alpha and beta both down | Clean `502 upstream_error`, `x-prism-provider: none`, logged with both attempts |
| alpha and beta both slow (5 s) | Clean `504 upstream_timeout` after 4.0 s (2 × 2 s timeouts), never a hang |
| provider dies mid-stream (integration test with a scripted upstream) | Client receives the tokens already sent, then `data: {"error":{"type":"upstream_stream_error",…}}` and `data: [DONE]`. **Not spliced** with another provider. Logged as `stream_error`; usage estimated server-side and flagged |

## 6. Limits, budgets and rejections

| Case | Observed |
|---|---|
| budget-demo key, 1st request | `200`, cost `$0.00001395`, more than the $0.00001 budget |
| budget-demo key, 2nd request | `402 budget_exceeded`: "Monthly budget of $0.00001 exhausted for this key (spent $0.00001395)"; logged as `rejected_budget` |
| free-tier burst | `429 rate_limit_exceeded` with `Retry-After` once 10 requests were admitted in the sliding minute |
| `smart` with the search key | `403 model_not_allowed` |
| `alpha-small` (raw provider model) with the search key | `403 model_not_allowed`: callers can't hard-code provider models |
| unknown model | `404 not_found_error` |
| invalid or missing key | `401 authentication_error`, logged as `rejected_auth` with a masked key hint |
| empty `messages` / invalid JSON | `400 invalid_request_error` |

Every rejection gets a row in the request log and carries the `x-prism-*` headers.

## 7. Gateway added latency

These were measured from the request log (`latency_ms` minus `upstream_latency_ms`): 20 sequential non-streaming cache-miss requests, on a laptop with local Postgres.

| Key | Total p50 / p95 | Upstream p50 | **Gateway overhead p50 / p95 (mean)** |
|---|---|---|---|
| research (cache off) | 3 / 5 ms | 1 ms | **1 / 4 ms (1.6 ms)** |
| search (cache on: embedding + pgvector lookup + cache write) | 9 / 12 ms | 2 ms | **7 / 10 ms (7.5 ms)** |

In the cache-on case, the in-process embedding is most of the overhead. Real model calls take hundreds of milliseconds to seconds (1.3–2.1 s through OpenRouter, §11), so about 8 ms is small by comparison, and every cache hit saves a full model call. Coarse method: timestamps around the upstream call, as the brief allows.

## 8. Constrained container (Render free tier: 512 MB, 0.1 CPU)

The production image was run with `docker run --memory=512m --cpus=0.1`, gateway and both mocks in one container.

| Metric | Result |
|---|---|
| Time until fully ready (DB, both mocks, embedder) | about **76 s** (from about 200 s before the optimisations below) |
| Memory in use | about **285–315 MB** of 512 MB |
| Smoke test | 17 passed, 0 failed |
| Load test | 10 accepted / 20 rejected (**0 over-admission**); usage API reconciles exactly (10 / 120 / 252 / $0.0001692); 0 errors |
| Single request (warm) | about 0.3 s |

**Optimisations this run surfaced (all in the code now):**
1. The router's exemplar embeddings are precomputed at image build time (saves about 50 s of CPU at boot).
2. The embedding model loads on a background thread, so the port binds early.
3. The ONNX thread pool is sized to the container's CPUs (1) instead of the host's 16. Oversubscription was stalling requests and exhausting the DB pool.
4. Logs are committed before responses, which fixed a reconciliation race that only showed on a slow CPU.
5. The mocks need full `python3` (not `python3-minimal`) in the image.

## 9. Automated tests

`cd backend && ./mvnw test` gives **65 tests, 0 failures**. The integration tests need Docker, for Testcontainers.

| Suite | What it proves |
|---|---|
| `CostCalculatorTest` (7) | per-1M pricing math, BigDecimal exactness under summation, no scientific notation, budget-demo math |
| `SlidingWindowRateLimiterTest` (8) | 200 concurrent virtual threads → exactly `limit` admitted (×5); sliding window (not a fixed minute); per-key independence |
| `CacheDecisionTest` (10) | guard tokens (numbers, IDs, salts, quotes, emails), embedding text stripping, time-sensitive bypass, opt-out, n>1 / temperature bypass, multi-turn context hashing |
| `RequestValidationTest` (3) | malformed bodies → 400; multimodal text parts; stream flag |
| `FailoverExecutorTest` (9) | 503 → immediate failover; 429 → failover; 500/502 → retries on the same provider; timeout → failover; malformed → retry; 400 → stop; all down → error with attempts; alias rewritten to the provider model upstream; `max_tokens` capped for billed providers + extra headers |
| `DifficultyClassifierTest` (5) | traps route correctly; reasons logged; eval ≥ 85% and beats the baseline; held-out ≥ 85% |
| `ProductionReadinessTest` (8) | Neon URL conversion (`channel_binding`, url-encoded passwords, `psql` wrapper, JDBC pass-through); the production guard refuses a default, short or missing admin token, a localhost-only or missing CORS origin, and a missing database URL, but never blocks local development |
| `GatewayIntegrationTest` (15) | real HTTP + Postgres/pgvector + scripted upstreams: header contract and cost, streaming pass-through and usage, failover, clean 502, mid-stream failure without splicing, semantic hit + tenant isolation + near-miss, **paraphrase still hits after many earlier runs with other salts** (regression test), time-sensitive bypass, budget enforcement, distinct rejections, auto routing, **concurrent rate limit + exact reconciliation**, team-portal isolation, key create/rotate/disable/enable/duplicate |

## 10. Known limitations

- **Single-instance rate limiter.** The limiter is in memory, which the brief allows. It sits behind a `RateLimiter` interface, so a Postgres or Redis version can replace it for multiple gateway instances. Budgets and the cache are already in Postgres and shared.
- **Budget overshoot.** Requests admitted while budget remained, including in-flight streams, can push spend past the budget by at most their own cost. This is documented and allowed by the brief.
- **Pair B paraphrase.** It misses with the small local model (see §1). A larger embedding model would likely fix it, at the cost of more memory on the free tier.
- **Streaming cache replay** is paced at about 10 ms per word, from the cached text.
- **Cold start on Render free.** About 75 s when the service wakes. A keep-alive ping to `/health` (which doesn't touch the database) every 10 minutes avoids it.
- **Mock providers count tokens as whitespace-separated words.** Prism always bills whatever `usage` the provider reports.

## 11. Real LLM calls (OpenRouter)

These are separate from the graded flow, which uses the mocks. Raw output is in [`reports/real_llm.txt`](reports/real_llm.txt). The team `openrouter-demo` was created in Admin → Keys with a $1 budget and allowlist `real-fast`, `real-smart`, `real-auto`.

| Request | Served by | Latency | Prism `x-prism-cost-usd` | OpenRouter-reported cost |
|---|---|---|---|---|
| `real-fast`: "why do companies put a gateway in front of LLM providers" | `openrouter/or-gpt-4.1-nano` | 2.07 s | 0.0000142000 | 1.42e-05 ✓ |
| `real-fast`: paraphrase of the above | **cache** (similarity 0.977) | **0.015 s** | 0 | — (no provider call) |
| `real-auto`: "why can adding a cache increase p99 latency…" | `openrouter/or-gpt-4.1` (`x-prism-route: smart`) | 1.46 s | 0.0008180000 | 0.000818 ✓ |
| `real-auto`: "Convert 72 °F to Celsius" | `openrouter/or-gpt-4.1-nano` (`x-prism-route: fast`) | 1.75 s | 0.0000463000 | 4.63e-05 ✓ |
| streaming `real-fast` | `openrouter/or-gpt-4.1-nano` | first chunk at once, `[DONE]` at about 0.6 s | logged from the provider's final usage chunk | — |
| `real-fast` with the search key | — | — | `403 model_not_allowed` | — |

**Router layer 2 (LLM judge, `PRISM_ROUTER_JUDGE=true`):**
- A gray-zone prompt ("Analyze the risks of letting users upload SVG files…", layer-1 score 0.535) went to the judge, which answered **smart** in 1.9 s. The repeat was served from the decision cache in 3 ms.
- Clear prompts stayed at layer 1 in about 8 ms.
- With the eval set and the judge enabled, accuracy is still 20/20; no eval prompt falls in the gray zone.
- A first attempt with a 1.5 s judge timeout timed out on OpenRouter latency, and the layer-1 decision was correctly kept. That's why the default timeout is now 4 s (configurable) and fallback decisions are not cached.

## 12. Bug found by repeated runs (fixed)

After 5 or more smoke runs, paraphrase pair A began to **miss**.

**Cause:** every run stores "How do I reset my password on the dashboard?" with a different salt. With salts stripped before embedding, those entries have identical vectors. The vector query fetched the 5 nearest entries and only then checked guard tokens, so the right entry (same salt) was crowded out by older identical-vector entries.

**Fix:** guard-token equality is now part of the SQL `WHERE` clause, so the nearest-neighbour search only considers entries with matching IDs and numbers, and returns one row. A regression test simulates 8 earlier runs. After the fix the smoke test passes on 3 consecutive runs, and cache-on overhead dropped from 12.6 ms to 7.5 ms.

## 13. Verification against the live deployment

Gateway https://prism-gateway-zjf9.onrender.com (Render free, Singapore, 512 MB / 0.1 CPU) · database Neon PostgreSQL 18.7 + pgvector 0.8.7 (Singapore) · console https://prism-gateway.netlify.app. Run on 2026-12-13 from outside the platforms.

| Check | Result |
|---|---|
| `/health/ready` | `{"status":"ok","db":"up","embedder":"onnx-all-minilm-l6-v2-q","providers":{"alpha":"up","beta":"up","openrouter":"configured"}}` |
| Smoke test (`scripts/smoke_test.py`), run twice | **17 passed, 1 warning (pair B, as locally), 0 failed** on both runs |
| Streaming through Render's proxy | Chunks arrive about 20 ms apart, then `data: [DONE]`. Not buffered. |
| Load test (30 requests, concurrency 10, free-tier key) | **10 accepted, 20 rejected (429): zero over-admission** |
| Reconciliation vs live `GET /admin/usage?key=free-tier&from=<burst start>` | client 10 / 120 / 263 / $0.000176 = API 10 / 120 / 263 / $0.0001758 (client rounds to 6 decimals); rejected 20, errors 0 |
| Failover drill via the live chaos proxy | alpha down → `beta/beta-small`, `fallback: true` · alpha slow 3 s → served by beta in 2.3 s · alpha flaky 30% → 6/6 succeeded (5 served by alpha, 1 fell back to beta) · restore → back to alpha |
| Budget | budget-demo: admitted while spend < $0.00001, then `402 budget_exceeded` (spent $0.0000159) |
| Real model (OpenRouter) | `real-auto` with the admin-created `openrouter-demo` team → `openrouter/or-gpt-4.1-nano`, route `fast`, OpenRouter ID `gen-…`, cost $0.0000163 |
| Routing eval (`POST /admin/route/eval` on production) | **20/20** (baseline 11/20) |
| Security | admin API with the public default token → 401; team key on `/admin/*` → 401; mock admin endpoints not reachable from outside |
| CORS | `Access-Control-Allow-Origin: https://prism-gateway.netlify.app`; `x-prism-*` headers exposed; preflight for POST with Authorization → 200 |
| Console (Netlify) | public; deep links 200; production bundle points at the Render URL |

**Issues found and fixed during deployment:**
- **Render routed public traffic to mock alpha.** The provided mock listens on `0.0.0.0:9001`; Render's port scan picked it up as the "primary port". Fixed by pinning `PORT=10000` and binding the mocks to `127.0.0.1` (`backend/docker/run_mock.py`, which runs the provided mock unchanged).
- **A `SIGSEGV` in ONNX Runtime during the first deploy.** It came from the first container being killed by Render's port-change restart while the model was loading. The restarted container loaded the model normally (12.9 s), and later deploys didn't repeat it.
- **Netlify's default "Private" project visibility** put a login wall in front of the console; set to Public.
- **The budget demo with the prompt "hi"** needed two requests, because a very short answer costs less than the $0.00001 budget. The demo uses "What is a message queue?", which exhausts it in one request.
