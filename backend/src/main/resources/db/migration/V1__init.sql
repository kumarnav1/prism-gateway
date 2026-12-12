-- Prism schema v1
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- Tenants / virtual keys (only a SHA-256 hash of the key is stored)
CREATE TABLE virtual_keys (
  id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  team                TEXT NOT NULL UNIQUE,
  key_hash            CHAR(64) NOT NULL UNIQUE,
  key_hint            TEXT NOT NULL,
  status              TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
  description         TEXT,
  monthly_budget_usd  NUMERIC(20,10) NOT NULL CHECK (monthly_budget_usd >= 0),
  rpm_limit           INT NOT NULL CHECK (rpm_limit > 0),
  tpm_limit           INT,
  model_allowlist     TEXT[] NOT NULL,
  cache_enabled       BOOLEAN NOT NULL DEFAULT FALSE,
  cache_threshold     NUMERIC(4,3),
  cache_ttl_seconds   INT NOT NULL DEFAULT 86400,
  created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  rotated_at          TIMESTAMPTZ
);

-- Providers: the secret is NOT stored, only the name of the env var holding it
CREATE TABLE providers (
  name             TEXT PRIMARY KEY,
  base_url         TEXT NOT NULL,
  api_key_env      TEXT,
  adapter          TEXT NOT NULL DEFAULT 'openai_compat',
  timeout_ms       INT  NOT NULL DEFAULT 2000,
  enabled          BOOLEAN NOT NULL DEFAULT TRUE,
  chaos_url        TEXT
);

-- Models + price table (USD per 1M tokens)
CREATE TABLE models (
  name           TEXT PRIMARY KEY,
  provider_name  TEXT NOT NULL REFERENCES providers(name),
  upstream_model TEXT NOT NULL,
  input_per_1m   NUMERIC(20,10) NOT NULL,
  output_per_1m  NUMERIC(20,10) NOT NULL
);

-- Aliases: 'chain' (ordered primary + fallbacks) or 'router' (auto)
CREATE TABLE model_aliases (
  alias          TEXT PRIMARY KEY,
  kind           TEXT NOT NULL CHECK (kind IN ('chain','router')),
  router_config  JSONB
);
CREATE TABLE alias_targets (
  alias     TEXT NOT NULL REFERENCES model_aliases(alias) ON DELETE CASCADE,
  position  SMALLINT NOT NULL,
  model     TEXT NOT NULL REFERENCES models(name),
  PRIMARY KEY (alias, position)
);

-- One row per data-plane request, including rejections
CREATE TABLE request_logs (
  request_id          UUID PRIMARY KEY,
  key_id              UUID REFERENCES virtual_keys(id) ON DELETE SET NULL,
  key_hint            TEXT,
  requested_model     TEXT,
  route_tier          TEXT,
  route_reason        JSONB,
  resolved_provider   TEXT,
  resolved_model      TEXT,
  status              TEXT NOT NULL,
  http_status         SMALLINT NOT NULL,
  error_type          TEXT,
  stream              BOOLEAN NOT NULL DEFAULT FALSE,
  prompt_tokens       INT NOT NULL DEFAULT 0,
  completion_tokens   INT NOT NULL DEFAULT 0,
  tokens_saved        INT NOT NULL DEFAULT 0,
  usage_estimated     BOOLEAN NOT NULL DEFAULT FALSE,
  cost_usd            NUMERIC(20,10) NOT NULL DEFAULT 0,
  cache               TEXT NOT NULL DEFAULT 'miss' CHECK (cache IN ('hit','miss')),
  cache_lookup        BOOLEAN NOT NULL DEFAULT FALSE,
  cache_similarity    REAL,
  cache_bypass_reason TEXT,
  fallback            BOOLEAN NOT NULL DEFAULT FALSE,
  retries             SMALLINT NOT NULL DEFAULT 0,
  escalated           BOOLEAN NOT NULL DEFAULT FALSE,
  attempts            JSONB,
  latency_ms          INT NOT NULL,
  upstream_latency_ms INT,
  prompt_preview      TEXT,
  created_at          TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX ix_logs_key_time ON request_logs (key_id, created_at DESC);
CREATE INDEX ix_logs_time     ON request_logs (created_at DESC);

-- Monthly usage aggregate: budget source of truth, atomic increments
CREATE TABLE usage_monthly (
  key_id            UUID NOT NULL REFERENCES virtual_keys(id) ON DELETE CASCADE,
  period            DATE NOT NULL,
  requests          INT NOT NULL DEFAULT 0,
  cache_hits        INT NOT NULL DEFAULT 0,
  rejected          INT NOT NULL DEFAULT 0,
  prompt_tokens     BIGINT NOT NULL DEFAULT 0,
  completion_tokens BIGINT NOT NULL DEFAULT 0,
  cost_usd          NUMERIC(20,10) NOT NULL DEFAULT 0,
  PRIMARY KEY (key_id, period)
);

-- Semantic cache (scoped per key + requested model + conversation context)
CREATE TABLE cache_entries (
  id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  key_id            UUID NOT NULL REFERENCES virtual_keys(id) ON DELETE CASCADE,
  model             TEXT NOT NULL,
  context_hash      CHAR(64) NOT NULL,
  prompt_text       TEXT NOT NULL,
  prompt_norm_hash  CHAR(64) NOT NULL,
  guard_tokens      TEXT[] NOT NULL DEFAULT '{}',
  embedding         VECTOR(384) NOT NULL,
  embedder          TEXT NOT NULL,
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
CREATE INDEX ix_cache_expires ON cache_entries (expires_at);
