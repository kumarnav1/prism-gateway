# Prism — LLM Gateway & Semantic Cache

> **Reviewers:** start with [`docs/SUBMISSION.md`](docs/SUBMISSION.md) for live links, a 2-minute test guide and the verification summary.

Prism is an **OpenAI-compatible LLM gateway**: one endpoint, `POST /v1/chat/completions`, in front of several model providers. On every request it makes two AI decisions in the hot path:
- **How hard is this prompt?** `model: "auto"` routes simple prompts to a cheap tier and hard ones to a strong tier.
- **Have we answered this before?** A per-team semantic cache matches meaning, not exact strings.

Around those it handles everything a production gateway needs: virtual keys, model allowlists, race-safe rate limits, monthly budgets, streaming without buffering, retries with failover, exact cost metering and a complete request log.

It ships with one web app that has two roles, modelled on OpenRouter: a **Team portal** and an **Admin console**.

| Result | |
|---|---|
| Smoke test | **17 passed, 0 failed** (1 soft warning, explained) |
| Load test | **0 over-admission**, usage API reconciles **exactly** |
| `auto` routing eval | **20/20 (100%)** vs 55% length-only baseline; **24/24** on a held-out set |
| Automated tests | **65 passed** (unit + end-to-end with Postgres/pgvector) |
| Real LLM calls | OpenRouter behind `real-fast` / `real-smart` / `real-auto`; Prism's metered cost **equals OpenRouter's reported cost** |

## Live deployment

| | URL |
|---|---|
| **Ops console** (Team portal + Admin console) | **https://prism-gateway.netlify.app** |
| **Gateway API** (OpenAI-compatible base URL) | **https://prism-gateway-zjf9.onrender.com/v1** |
| Health / readiness | https://prism-gateway-zjf9.onrender.com/health · `/health/ready` |
| Source | https://github.com/kumarnav1/prism-gateway |

- **Team login:** use any seeded demo key below; the login page has buttons for them.
- **Admin login:** the admin token is shared privately with reviewers.
- The free Render instance may need about 1–2 minutes to wake if it has been idle.

```bash
curl https://prism-gateway-zjf9.onrender.com/v1/chat/completions -i \
  -H "Authorization: Bearer prism-sk-search-1a2b3c" -H "Content-Type: application/json" \
  -d '{"model":"fast","messages":[{"role":"user","content":"What is a message queue?"}]}'
```

Full evidence is in [`docs/VERIFICATION.md`](docs/VERIFICATION.md) (including §13, verification against the live deployment); design details in [`docs/DESIGN.md`](docs/DESIGN.md); the API in [`docs/API.md`](docs/API.md).

---

## Tech stack

| Layer | Choice |
|---|---|
| Backend | Java 25, Spring Boot 4.2, Spring MVC on **virtual threads** (plain imperative code, no WebFlux), Maven Wrapper |
| Upstream HTTP | OkHttp behind a `ProviderAdapter` interface (per-read timeouts, streaming, cancellation) |
| Database | PostgreSQL 16 + **pgvector**, Flyway migrations, `JdbcTemplate` (no ORM) |
| Embeddings | all-MiniLM-L6-v2 (quantized, 384-dim), **in-process via ONNX Runtime**: no network call, no per-request cost |
| Frontend | Angular 22 (standalone components, signals) + Angular Material 3, dark/light themes |
| Providers | The provided mock providers `alpha` and `beta` (OpenAI wire format with failure injection) **plus OpenRouter** (real models, optional; enabled when `OPENROUTER_API_KEY` is set) |
| Deploy target | Docker on Render (gateway + both mocks in one container) · Neon (Postgres) · Netlify (Angular) |

---

## Quick start (local)

**One command:** `bash scripts/start-local.sh` starts Postgres, both mocks, the gateway (loading `.env` if present) and the console; Ctrl+C stops everything. If ports 9001/9002 are taken, use `ALPHA_PORT=19001 BETA_PORT=19002 bash scripts/start-local.sh`.

Or step by step:

**Prerequisites:** Java 25, Docker, Node 20+, Python 3.9+.

```bash
# 1. Postgres + pgvector
docker compose up -d postgres

# 2. Mock providers (two terminals; ports are configurable)
python3 mock/mock_provider.py --port 9001 --name alpha
python3 mock/mock_provider.py --port 9002 --name beta

# 3. Gateway on :8080 (migrations + seed data load automatically)
cd backend && ./mvnw -DskipTests package && java -jar target/prism-gateway.jar

# 4. Console on :4200
cd frontend && npm ci && npm start
```

Open http://localhost:4200.
- **Team login:** use a virtual key. The login page has buttons for the four demo keys.
- **Admin login:** the admin token. The local default is `prism-admin-dev-token`; set `ADMIN_TOKEN` to change it.

> If ports 9001/9002 are taken on your machine, start the mocks on other ports and tell the gateway where they are:
> `PRISM_ALPHA_URL=http://127.0.0.1:19001/v1 PRISM_ALPHA_ADMIN_URL=http://127.0.0.1:19001/admin/config PRISM_BETA_URL=http://127.0.0.1:19002/v1 PRISM_BETA_ADMIN_URL=http://127.0.0.1:19002/admin/config java -jar target/prism-gateway.jar`

**Everything in Docker** (Postgres + gateway + both mocks in one container): `docker compose --profile full up --build`.

A `Makefile` wraps the common commands (`make help`); every target is a plain one-liner if `make` isn't installed.

### Seeded demo keys (from `data/seed_keys.json`)

| Team | Virtual key | Budget / month | RPM | Models | Semantic cache |
|---|---|---|---|---|---|
| search | `prism-sk-search-1a2b3c` | $50 | 60 | fast | on, threshold 0.92 |
| research | `prism-sk-research-4d5e6f` | $500 | 300 | fast, smart, auto | off |
| free-tier | `prism-sk-free-7g8h9i` | $5 | 10 | fast | on, threshold 0.85 |
| budget-demo | `prism-sk-budget-demo-0j1k2l` | $0.00001 | 60 | fast | off |

---

## Demo walkthrough (the brief's 10-step flow)

Everything below can also be done from the console: the **Playground** acts as an API caller, and **Providers & Chaos** injects failures.

```bash
G=http://localhost:8080; A="X-Admin-Token: prism-admin-dev-token"
chat() { curl -s -D - "$G/v1/chat/completions" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' -d "$2"; }

# 1. Healthy: gateway, DB, both providers, embedder
curl -s $G/health/ready

# 2. Non-streaming via 'fast': headers show provider, cache miss, cost
chat prism-sk-search-1a2b3c '{"model":"fast","messages":[{"role":"user","content":"What is a message queue?"}]}'

# 3. Streaming: tokens arrive one by one (~20 ms apart)
curl -sN $G/v1/chat/completions -H "Authorization: Bearer prism-sk-search-1a2b3c" -H 'Content-Type: application/json' \
  -d '{"model":"fast","stream":true,"messages":[{"role":"user","content":"Explain how server-sent events work."}]}'

# 4. Repeat + paraphrase: both x-prism-cache: hit
chat prism-sk-search-1a2b3c '{"model":"fast","messages":[{"role":"user","content":"How do I reset my password on the dashboard?"}]}'
chat prism-sk-search-1a2b3c '{"model":"fast","messages":[{"role":"user","content":"How do I reset my password on the dashboard?"}]}'
chat prism-sk-search-1a2b3c '{"model":"fast","messages":[{"role":"user","content":"What are the steps to reset my dashboard password?"}]}'

# 5. auto routing: the proof goes to smart (x-prism-route: smart), the long roster lookup to fast; then the eval
chat prism-sk-research-4d5e6f '{"model":"auto","messages":[{"role":"user","content":"Prove that the square root of 2 is irrational."}]}'
cd backend && java -jar target/prism-gateway.jar --prism.mode=eval-routing --file=../data/routing_eval.jsonl; cd ..

# 6. Burst past the free tier's 10 rpm: clean 429s
python3 scripts/load_test.py --url $G --key prism-sk-free-7g8h9i --model fast --requests 30 --concurrency 10 --rpm-limit 10

# 7. Budget: the 1st request consumes the tiny budget, the 2nd gets 402 budget_exceeded
chat prism-sk-budget-demo-0j1k2l '{"model":"fast","messages":[{"role":"user","content":"hi"}]}'
chat prism-sk-budget-demo-0j1k2l '{"model":"fast","messages":[{"role":"user","content":"hi"}]}'
#    (to demo again: Admin console > Keys > budget-demo > "Reset budget usage")

# 8. Take alpha down live: same request served by beta with x-prism-fallback: true
curl -s -X POST $G/admin/providers/alpha/chaos -H "$A" -H 'Content-Type: application/json' -d '{"mode":"down"}'
chat prism-sk-search-1a2b3c '{"model":"fast","messages":[{"role":"user","content":"failover test"}]}'
curl -s -X POST $G/admin/providers/alpha/chaos -H "$A" -H 'Content-Type: application/json' -d '{"mode":"ok","latency_ms":0,"fail_rate":0}'

# 9. Ops console: http://localhost:4200 (Admin: Overview, Requests, Cache)

# 10. Smoke + load tests + reports
GATEWAY=$G bash scripts/verify.sh
```

---

## Real LLM calls (OpenRouter)

The graded aliases `fast`, `smart` and `auto` stay on the deterministic mock providers, so the smoke test, load test and failover drills behave exactly as the brief expects. Real models are exposed through separate aliases:

| Alias | Chain (primary → fallback) | Price per 1M tokens (in / out) |
|---|---|---|
| `real-fast` | `openai/gpt-4.1-nano` → `openai/gpt-4o-mini` | $0.10 / $0.40 → $0.15 / $0.60 |
| `real-smart` | `openai/gpt-4.1` → `openai/gpt-4o` | $2.00 / $8.00 → $2.50 / $10.00 |
| `real-auto` | Prism's difficulty router: simple → `real-fast`, complex → `real-smart` | |

**Same gateway features as the mock aliases:**
- semantic cache (a paraphrase is a $0 hit with no OpenRouter call)
- metering from OpenRouter's `usage` (Prism's cost equals OpenRouter's reported cost)
- streaming pass-through
- failover between models, and escalation from `real-fast` to `real-smart` on refusals
- per-key budgets and rate limits

**Setup:**
1. Put the key in an environment variable. Never commit it. Locally it goes in a git-ignored `.env`; on Render, in an environment variable.
   ```bash
   echo 'OPENROUTER_API_KEY=sk-or-v1-...' > .env       # .env is git-ignored
   set -a && . ./.env && set +a && java -jar backend/target/prism-gateway.jar
   ```
2. In the console, go to **Admin → Keys → Create team**. Set a small budget and allowlist only `real-fast`, `real-smart` and `real-auto`.
3. Use that key in the Playground, or with curl.

**Credit safety:**
- No seeded or public key can call real models; the admin issues them explicitly.
- The team's monthly budget caps spend.
- `max_tokens` is capped per request (`OPENROUTER_MAX_TOKENS`, default 512).
- With no key configured, the provider disables itself, and `real-*` requests get a clean `503 provider_not_configured`.

**Optional router layer 2 (LLM judge).** With `PRISM_ROUTER_JUDGE=true`, prompts whose layer-1 score falls in the gray zone (0.42–0.58) get a second opinion from `openai/gpt-4.1-nano` via OpenRouter. The call has a timeout (`PRISM_ROUTER_JUDGE_TIMEOUT_MS`, default 4000) and a daily cap. Clear prompts never pay for it, the decision is cached, and any judge failure falls back to the layer-1 decision. Example: "Analyze the risks of letting users upload SVG files…" (score 0.535) → judge: smart.

To use different real models, edit `upstream_model` in `data/gateway_config.json` **and** its price in `data/model_pricing.json`.

---

## Use your key from code (as a team)

Prism speaks the OpenAI API, so a team uses it exactly like OpenAI or OpenRouter: **base URL = Prism, API key = the team's virtual key**, and model = one of the team's aliases.

**curl**
```bash
curl http://localhost:8080/v1/chat/completions \
  -H "Authorization: Bearer prism-sk-search-1a2b3c" -H "Content-Type: application/json" \
  -d '{"model":"fast","messages":[{"role":"user","content":"Hello!"}]}' -i     # -i shows the x-prism-* headers
```

**Python (official OpenAI SDK, `pip install openai`)**
```python
from openai import OpenAI
client = OpenAI(base_url="http://localhost:8080/v1", api_key="prism-sk-search-1a2b3c")
r = client.chat.completions.create(model="fast", messages=[{"role": "user", "content": "Hello!"}])
print(r.choices[0].message.content)
for chunk in client.chat.completions.create(model="fast", stream=True,
                                            messages=[{"role": "user", "content": "Count to 5"}]):
    print(chunk.choices[0].delta.content or "", end="")
```

**Node (official OpenAI SDK, `npm i openai`)**
```js
import OpenAI from "openai";
const client = new OpenAI({ baseURL: "http://localhost:8080/v1", apiKey: "prism-sk-search-1a2b3c" });
const r = await client.chat.completions.create({ model: "fast", messages: [{ role: "user", content: "Hello!" }] });
console.log(r.choices[0].message.content);
```

**No SDK at all:** `PRISM_KEY=prism-sk-search-1a2b3c python3 examples/team_client.py`. It shows the models the key may use, a normal call with all the Prism headers, a cache hit on the repeat, and a live stream.

**Chat apps (Continue, Open WebUI, LibreChat, Chatbox…):** choose the "OpenAI-compatible / custom OpenAI" provider, set the base URL to `http://localhost:8080/v1`, the API key to the team's virtual key, and the model to `real-auto` (or `real-fast` / `real-smart`). A ready Continue config is in [`examples/continue-config.yaml`](examples/continue-config.yaml).
- Chat, multi-turn history, streaming and tool calls all pass through.
- Code autocomplete (legacy `/v1/completions`) is not supported.
- Browser-based chat apps also need their origin added to `CORS_ORIGINS`.
- For long code answers, raise `OPENROUTER_MAX_TOKENS` (default 512).

The team then sees its own usage, spend vs budget and request history in the **Team portal** (http://localhost:4200 → Team tab → paste the key), or via `GET /v1/me/usage` and `GET /v1/me/logs`.

---

## Who uses Prism

| Role | Logs in with | Sees / does |
|---|---|---|
| **Team** (tenant, the actual user, e.g. the Search team) | its **virtual key**, issued by the admin | Dashboard (spend vs budget, tokens, cache hit rate), Activity (its own request log), Models (allowed aliases + prices), Playground, My Limits. **Only its own data.** |
| **Platform admin** | the **admin token** | Overview (all teams + charts), Requests, Cache (hit rates, flush), **Keys** (create / edit / rotate / disable / reset usage), **Providers & Chaos** (live failure injection), Routing (eval + classifier), Playground |
| **Application caller** (the team's service) | `Authorization: Bearer <virtual key>` | `POST /v1/chat/completions`, reads the `x-prism-*` headers |

**Key lifecycle:**
1. The admin creates a team.
2. Prism generates `prism-sk-<team>-<random>`, **shows it once** and stores only its SHA-256 hash.
3. The team uses the same key in its app and to log into its portal.
4. **Rotate** kills the old key immediately; **Disable** makes both the API and the portal return 401.

---

## Architecture

```
 Angular app (Team portal + Admin console)                                   Netlify
        │  /v1/me/* (virtual key)   /admin/* (admin token)   /v1/chat/completions
        ▼
 Spring Boot gateway (virtual threads)                                       Render (Docker)
   GatewayService pipeline:
     auth → validate → resolve alias → allowlist → rate limit → budget
       → semantic cache ── hit ──► respond ($0, usage 0, paced SSE replay for streams)
       └ miss → [auto: DifficultyClassifier] → FailoverExecutor ──► ProviderAdapter (OkHttp)
              → forward JSON / relay SSE line-by-line → meter cost (BigDecimal, provider usage)
              → cache store → COMMIT request log + usage → send response / final [DONE]
   Admin + portal controllers · chaos proxy · health
   in-JVM: sliding-window rate limiter · ONNX embedder · registry · Caffeine key cache
   sidecar processes: mock alpha :9001 · mock beta :9002
        │
        ▼
 PostgreSQL + pgvector                                                        Neon
   virtual_keys · providers · models (prices) · model_aliases/alias_targets
   request_logs · usage_monthly (budget counter) · cache_entries (vector(384))
```

**Response headers:**

| Header | Meaning |
|---|---|
| `x-prism-provider` | provider/model that served it (`cache` on a hit, `none` on rejection) |
| `x-prism-cache` | `hit` / `miss` |
| `x-prism-fallback` | `true` only when a non-primary model served it |
| `x-prism-cost-usd` | cost from provider usage × price table (`0` on hits; omitted on streams, but logged) |
| `x-prism-request-id`, `x-prism-route`, `x-prism-cache-similarity`, `x-prism-cache-origin`, `x-ratelimit-*` | debugging aids |

**Errors** (OpenAI shape `{"error":{"message","type","code"}}`):

| Case | HTTP | `type` |
|---|---|---|
| invalid key | 401 | `authentication_error` |
| not on allowlist | 403 | `model_not_allowed` |
| unknown model | 404 | `not_found_error` |
| bad body | 400 | `invalid_request_error` |
| rate limited | 429 | `rate_limit_exceeded` (+ `Retry-After`) |
| budget exhausted | 402 | `budget_exceeded` |
| all providers failed | 502 | `upstream_error` |
| all providers timed out | 504 | `upstream_timeout` |

---

## Design decisions

**Check order.** Auth → validate → resolve (404) → allowlist (403) → rate limit (429) → budget (402) → cache → route → upstream.
- Cheap checks run first.
- The rate limit counts every authenticated, well-formed request, including cache hits.
- Budget comes before the cache, so an exhausted key is rejected even if a $0 hit was possible.

**Routing and failover.**
- Aliases map to ordered chains: `fast` → alpha-small, beta-small; `smart` → alpha-large, beta-large.
- 500/502/504, connection reset or a malformed body → **retry the same provider** with exponential backoff (200 ms → 400 ms, up to 3 attempts).
- 503 (down), 429 (rate-limited), timeout or connection refused → **fail over immediately**. Retrying a dead provider only wastes the client's time.
- 400/422 → stop, because the request itself is bad.
- Each provider has its own timeout (2 s for the mocks), and every request has a total deadline (12 s). A client is never left hanging.
- Callers can't hard-code provider model names unless an admin allowlists them.

**Streaming.**
- Retries and failover happen **before the first byte**.
- Once a provider answers, each SSE line is written and flushed as it arrives. The relay is a plain loop on the request's virtual thread, with no buffering and no compression.
- Usage comes from the provider's final chunk.
- **Mid-stream failure:** the client gets the tokens already sent, then an `upstream_stream_error` event and `[DONE]`. Prism never splices another provider's output.

**Semantic cache scoping.**
- The bucket is (virtual key, requested model, conversation context). It **never crosses tenants**.
- The last user message is embedded. A hash of everything before it (system prompt and earlier turns) is part of the bucket, so a follow-up only hits within the identical conversation.
- **A hit requires:** the exact normalized prompt, **or** cosine similarity ≥ the key's threshold **and** identical guard tokens (numbers, IDs, quoted literals, emails). So "2+2" is never served for "2+3", and differently salted test prompts never collide.
- **Never cached:** errors, refusals, truncated answers, time-sensitive prompts ("current", "today", "status of" …), `n>1`, tool calls, `temperature>1`, or a client `Cache-Control: no-cache`.
- Entries expire after 24 h (per key) and are capped at 1,000 per key.

**`auto` router.**
- A local cascade: weighted cues on *what the prompt asks for*, plus kNN against our own 64 exemplar prompts. It takes milliseconds and needs no extra LLM call.
- Layer 2 is an optional cheap LLM judge (OpenRouter), consulted only for prompts in the gray zone (score between 0.42 and 0.58). It's off by default, so the gateway never depends on it.
- A repeated prompt reuses its cached routing decision.

**Metering and budgets.**
- Cost comes from provider-reported usage, in `BigDecimal`.
- The monthly spend counter is incremented with a single atomic upsert in the same transaction as the request log.
- That transaction commits **before** the response is sent, so the usage API reconciles exactly with what the client received.
- The budget window is the calendar month in UTC; a new month starts a new counter row.

**Response-quality escalation (good-to-have, on).** If the cheap tier refuses or returns nothing (e.g. the mocks' `[refuse]` trigger), the request is retried on `smart`. That only happens when the key may use `smart` or asked for `auto`. Both calls are billed, and the request is logged as `escalated`.

**Security.**
- Provider secrets live only in environment variables; the DB stores the variable's name.
- Upstream errors are summarized without bodies or secrets.
- Virtual keys are SHA-256 hashed.
- The admin token is compared in constant time.
- CORS exposes the `x-prism-*` headers to the browser.

---

## Configuration (environment variables)

| Variable | Default | Purpose |
|---|---|---|
| `DATABASE_URL` | `jdbc:postgresql://localhost:5432/prism` | JDBC URL, **or** a `postgresql://user:pass@host/db?sslmode=require` URL (Neon/Render style, converted automatically) |
| `DATABASE_USER` / `DATABASE_PASSWORD` | `prism` / `prism` | when using a JDBC URL |
| `ADMIN_TOKEN` | `prism-admin-dev-token` | admin plane token: **set a long random value in production** |
| `CORS_ORIGINS` | `http://localhost:4200` | comma-separated console origins |
| `PRISM_ALPHA_URL`, `PRISM_BETA_URL` (+ `_ADMIN_URL`) | `http://127.0.0.1:9001/v1`, `…9002…` | provider and chaos endpoints |
| `PRISM_EMBEDDER` | `onnx-minilm` | or `bow` (bag-of-words fallback, no model) |
| `OPENROUTER_API_KEY` | empty | enables the OpenRouter provider (`real-*` aliases) and the optional judge |
| `OPENROUTER_ENABLED` | `true` | set `false` to switch real models off even when a key is present |
| `OPENROUTER_MAX_TOKENS` | `512` | `max_tokens` cap per real-model request (credit safety) |
| `OPENROUTER_TIMEOUT_MS` | `30000` | time to first byte / max gap between stream chunks |
| `OPENROUTER_BASE_URL` | `https://openrouter.ai/api/v1` | OpenAI-compatible endpoint |
| `PRISM_ROUTER_JUDGE` | `false` | router layer 2 (LLM judge for gray-zone prompts) |
| `PRISM_ROUTER_JUDGE_MODEL` / `_TIMEOUT_MS` / `_DAILY_CAP` | `openai/gpt-4.1-nano` / `4000` / `500` | judge settings |
| `PRISM_ESCALATION` | `true` | response-quality escalation |
| `DB_POOL_MAX` | `10` | Hikari pool size |
| `PORT` | `8080` | HTTP port (Render injects it) |

Template: [`.env.example`](.env.example).

---

## Tests and verification

```bash
cd backend && ./mvnw test                           # 65 tests (integration tests need Docker)
java -jar target/prism-gateway.jar --prism.mode=eval-routing --file=../data/routing_eval.jsonl
java -jar target/prism-gateway.jar --prism.mode=eval-routing --file=../data/routing_holdout.jsonl
java -jar target/prism-gateway.jar --prism.mode=cache-calibration --file=../data/sample_requests.jsonl
GATEWAY=http://localhost:8080 bash ../scripts/verify.sh   # smoke ×2, load + reconciliation, eval, latency → docs/reports/
```

## Deployment (production)

| Piece | Host (free tier) | Config in repo |
|---|---|---|
| Gateway + both mock providers (one Docker container) | **Render** web service, Singapore | `render.yaml`, `backend/Dockerfile`, `backend/docker/` |
| PostgreSQL 18 + pgvector | **Neon**, AWS ap-southeast-1 (Singapore) | Flyway migrations create everything |
| Angular console | **Netlify** | `frontend/netlify.toml` |
| Keep-alive | **UptimeRobot**, `GET /health` every 5 min (no database access, so Neon can still sleep) | — |

**The same code runs locally and in production; only environment variables differ.** In production (Render sets `RENDER=true`), the gateway refuses to start unless:
- `ADMIN_TOKEN` is a long random value (the public development default is rejected)
- `CORS_ORIGINS` points at the hosted console
- `DATABASE_URL` is set

Neon's `postgresql://…?sslmode=require&channel_binding=require` string is converted to JDBC automatically, with channel binding enforced. The Netlify build fails if `PRISM_API_URL` is missing or not `https`.

### How to deploy from scratch
1. **Neon:** create a project in AWS Singapore and copy the **direct** (non-pooled) connection string.
2. **Render:** New → **Blueprint** → this repo. Set:
   - `DATABASE_URL` (the Neon direct string)
   - `CORS_ORIGINS` (the Netlify URL; use a placeholder until step 3)
   - optionally `OPENROUTER_API_KEY`

   `ADMIN_TOKEN` is generated; copy it from Environment. `PORT` is pinned to `10000`. The first build takes about 10 min, and the service is ready about 75 s after start on the free 0.1-CPU instance.
3. **Netlify:** import this repo with base directory `frontend` and env `PRISM_API_URL=https://<render-service>.onrender.com`. Set project visibility to **Public**.
4. **Render:** set `CORS_ORIGINS=https://<site>.netlify.app` (it restarts automatically).
5. **Real models (optional):** Admin console → Keys → create a team with a small budget and allowlist `real-fast`, `real-smart`, `real-auto`.
6. **Keep-alive:** an HTTP monitor on `/health` every 5–10 minutes.

**Deployment notes:** the mock providers bind to `127.0.0.1` inside the container (`backend/docker/run_mock.py` runs the provided mock unchanged). The platform therefore only sees the gateway's port, and failure injection is only reachable through the admin-protected chaos proxy.

## Repository layout

```
backend/    Spring Boot gateway (src/main/java/com/prism/gateway/…), Dockerfile, tests
frontend/   Angular app: Team portal + Admin console
mock/       provided mock provider (unchanged)
data/       provided seed data + gateway_config.json + routing_holdout.jsonl (our held-out router set)
scripts/    provided smoke / load / validate scripts + verify.sh
docs/       DESIGN.md, API.md, VERIFICATION.md, reports/, pack/ (original capstone brief)
```

**Added data (documented, as the brief requires):**
- `data/gateway_config.json`: the runtime config derived from the sample, with env placeholders and per-provider timeouts.
- `data/routing_holdout.jsonl`: 24 labelled prompts we wrote to check the router isn't overfitted.
- `backend/src/main/resources/router/exemplars.jsonl`: 64 router exemplars we wrote, disjoint from the eval set.

None of these change the provided files or how they're graded.

## Known limitations

See [`docs/VERIFICATION.md` §10](docs/VERIFICATION.md#10-known-limitations):
- the rate limiter is single-instance (behind an interface)
- documented budget overshoot for concurrent and in-flight requests
- the pair B paraphrase misses with the small local embedding model
- about 75 s cold start on Render free (mitigated by a keep-alive ping)
