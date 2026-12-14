# Prism: capstone submission

Prism is an OpenAI-compatible LLM gateway with a per-team semantic cache and difficulty-based routing (Airtribe AI-first SE capstone).

## Links

| | |
|---|---|
| Live console (Team portal + Admin console) | https://prism-gateway.netlify.app |
| Gateway API (OpenAI-compatible base URL) | https://prism-gateway-zjf9.onrender.com/v1 |
| Source | https://github.com/kumarnav1/prism-gateway |
| Demo video | Submitted through the course form |
| Admin token | Shared privately with reviewers |

The free Render instance may take about 1–2 minutes to wake up if it has been idle.

## Try it in 2 minutes (no setup)

1. Open https://prism-gateway.netlify.app → **Team** tab → click the **search** demo key → **Playground**.
2. Send sample `req_cache_a1`, then `req_cache_a2` (a paraphrase). The second one is a **semantic cache hit** (similarity ≈ 0.93, cost $0).
3. Log in with the **research** key, choose model `auto`, and send `route_011` (short, hard proof) → `route: smart`. Then send `route_006` (long, trivial lookup) → `route: fast`.
4. With the **budget-demo** key, send `req_basic` twice. The second request gets **402 budget_exceeded**.
5. Or call the API directly:

```bash
curl -i https://prism-gateway-zjf9.onrender.com/v1/chat/completions \
  -H "Authorization: Bearer prism-sk-search-1a2b3c" -H "Content-Type: application/json" \
  -d '{"model":"fast","messages":[{"role":"user","content":"What is a message queue?"}]}'
```

Demo keys: `prism-sk-search-1a2b3c`, `prism-sk-research-4d5e6f`, `prism-sk-free-7g8h9i`, `prism-sk-budget-demo-0j1k2l`. With the admin token, the **Admin → Providers & Chaos** page lets you take a provider down and watch live failover.

## Run it locally with Docker

```bash
git clone https://github.com/kumarnav1/prism-gateway.git && cd prism-gateway
docker compose --profile full up --build      # Postgres + gateway + both mock providers
python3 scripts/smoke_test.py --url http://localhost:8080 --key prism-sk-search-1a2b3c --model fast
```

The full setup, including the Angular console, is in the [README](../README.md#quick-start-local).

## What is built

| Area | Implementation |
|---|---|
| API | OpenAI-compatible `/v1/chat/completions` (JSON and SSE streaming) and `/v1/models`, with `x-prism-*` headers |
| Tenancy | Virtual keys (stored as SHA-256 hashes), model allowlists, Team portal and Admin console |
| Limits | Race-safe sliding-window rate limit per key; monthly budgets (402) |
| Semantic cache | Local MiniLM embeddings with pgvector nearest neighbour, scoped per team, with guard tokens, a conversation-aware key and per-key thresholds and TTLs |
| `auto` routing | Local classifier (signal scoring + kNN over exemplars), no extra LLM call; optional LLM judge for borderline prompts |
| Reliability | Retries on 500/502/504, immediate failover on 503/429/timeouts, an overall deadline, and live chaos controls |
| Metering | Exact BigDecimal cost from provider usage; request log and usage written before the response |
| Real models | Optional OpenRouter aliases (`real-fast`, `real-smart`, `real-auto`); works with Continue and OpenAI SDKs |
| Stack | Spring Boot 4 / Java 25 (virtual threads), Angular, PostgreSQL + pgvector; Docker on Render, Neon, Netlify |

## Verification

| Check | Result |
|---|---|
| Tutor's smoke test | 17 passed, 0 failed (1 soft warning, explained), locally and live |
| Tutor's load test | 10 accepted / 20 rejected: zero over-admission; totals reconcile exactly with the usage API |
| `auto` routing eval | 20/20 (100%) vs 11/20 (55%) length-only baseline; 24/24 on a held-out set |
| Automated tests | 65 passed (unit + end-to-end with Postgres/pgvector) |
| Live failover drill | down / slow / flaky / restore all behave as designed |

Details: [docs/VERIFICATION.md](VERIFICATION.md) · design: [docs/DESIGN.md](DESIGN.md) · API: [docs/API.md](API.md).
