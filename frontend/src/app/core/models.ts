/**
 * Typed mirrors of the JSON shapes in docs/API.md.
 * Field names stay snake_case exactly as the backend sends them.
 */

// ---------------------------------------------------------------- errors

export type ErrorType =
  | 'authentication_error'
  | 'admin_auth_error'
  | 'invalid_request_error'
  | 'not_found_error'
  | 'model_not_allowed'
  | 'rate_limit_exceeded'
  | 'budget_exceeded'
  | 'upstream_error'
  | 'upstream_timeout'
  | 'upstream_stream_error'
  | 'conflict'
  | (string & {});

export interface ApiErrorBody {
  error: {
    message: string;
    type: ErrorType;
    code?: string | null;
  };
}

// ---------------------------------------------------------------- data plane

export type ChatRole = 'system' | 'user' | 'assistant';

export interface ChatMessage {
  role: ChatRole;
  content: string;
}

export interface ChatCompletionRequest {
  model: string;
  messages: ChatMessage[];
  stream?: boolean;
}

export interface ChatUsage {
  prompt_tokens: number;
  completion_tokens: number;
  total_tokens: number;
}

export interface ChatCompletion {
  id: string;
  object: 'chat.completion' | string;
  created?: number;
  model: string;
  choices: {
    index: number;
    message: ChatMessage;
    finish_reason: string | null;
  }[];
  usage?: ChatUsage | null;
}

export interface ChatCompletionChunk {
  id?: string;
  object?: 'chat.completion.chunk' | string;
  model?: string;
  choices?: {
    index: number;
    delta: { role?: ChatRole; content?: string | null };
    finish_reason: string | null;
  }[];
  usage?: ChatUsage | null;
  error?: ApiErrorBody['error'];
}

export interface ModelListItem {
  id: string;
  object: 'model';
  owned_by: string;
}

export interface ModelList {
  object: 'list';
  data: ModelListItem[];
}

/** Response headers set by Prism on /v1/chat/completions. */
export const PRISM_HEADERS = [
  'x-prism-provider',
  'x-prism-cache',
  'x-prism-fallback',
  'x-prism-cost-usd',
  'x-prism-request-id',
  'x-prism-route',
  'x-prism-cache-similarity',
  'x-prism-cache-origin',
  'x-ratelimit-limit',
  'x-ratelimit-remaining',
  'retry-after',
] as const;
export type PrismHeaderName = (typeof PRISM_HEADERS)[number];

// ---------------------------------------------------------------- keys

export type KeyStatus = 'active' | 'disabled' | (string & {});

/** KeyView: returned by GET /v1/me and the admin keys API. */
export interface KeyView {
  id: string;
  team: string;
  key_hint: string;
  status: KeyStatus;
  description: string | null;
  monthly_budget_usd: number;
  month_spend_usd: number;
  rpm_limit: number;
  model_allowlist: string[];
  cache_enabled: boolean;
  cache_threshold: number;
  cache_ttl_seconds: number;
  created_at: string;
  rotated_at: string | null;
}

export interface CreateKeyRequest {
  team: string;
  description?: string | null;
  monthly_budget_usd: number;
  rpm_limit: number;
  model_allowlist: string[];
  cache_enabled: boolean;
  cache_threshold?: number;
  cache_ttl_seconds?: number;
}

/** PATCH /admin/keys/{id}: any subset of the create fields except `team`. */
export type UpdateKeyRequest = Partial<Omit<CreateKeyRequest, 'team'>>;

/** POST /admin/keys (201) and POST /admin/keys/{id}/rotate. */
export interface KeyWithSecret {
  key: KeyView;
  virtual_key: string;
}

// ---------------------------------------------------------------- usage

export interface UsageSummary {
  key_id: string;
  team: string;
  key_hint: string;
  from: string;
  to: string;
  requests: number;
  cache_hits: number;
  rejected: number;
  errors: number;
  prompt_tokens: number;
  completion_tokens: number;
  tokens_saved: number;
  cost_usd: number;
  cache_hit_rate: number;
  monthly_budget_usd: number;
  month_spend_usd: number;
}

// ---------------------------------------------------------------- logs

export type LogStatus =
  | 'ok'
  | 'cache_hit'
  | 'rejected_auth'
  | 'rejected_validation'
  | 'rejected_not_found'
  | 'rejected_allowlist'
  | 'rejected_rate_limit'
  | 'rejected_budget'
  | 'upstream_error'
  | 'stream_error'
  | 'client_disconnected';

export const LOG_STATUSES: LogStatus[] = [
  'ok',
  'cache_hit',
  'rejected_auth',
  'rejected_validation',
  'rejected_not_found',
  'rejected_allowlist',
  'rejected_rate_limit',
  'rejected_budget',
  'upstream_error',
  'stream_error',
  'client_disconnected',
];

export type RouteTier = 'fast' | 'smart' | (string & {});

/** RouteDecision: POST /admin/route/classify, also LogEntry.route_reason. */
export interface RouteDecision {
  tier: RouteTier;
  score: number;
  layer: number;
  signals: string[];
  knn: Record<string, number> | null;
  reason: string;
}

export interface Attempt {
  provider: string;
  model: string;
  status: number;
  error: string | null;
  latency_ms: number;
}

export type CacheState = 'hit' | 'miss' | (string & {});

export interface LogEntry {
  request_id: string;
  created_at: string;
  team: string;
  key_hint: string;
  requested_model: string;
  route_tier: RouteTier | null;
  route_reason: RouteDecision | null;
  resolved_provider: string | null;
  resolved_model: string | null;
  status: LogStatus;
  http_status: number;
  error_type: string | null;
  stream: boolean;
  prompt_tokens: number;
  completion_tokens: number;
  tokens_saved: number;
  cost_usd: number;
  cache: CacheState | null;
  cache_similarity: number | null;
  cache_bypass_reason: string | null;
  fallback: boolean;
  retries: number;
  attempts: Attempt[] | null;
  latency_ms: number;
  upstream_latency_ms: number | null;
  prompt_preview: string | null;
}

export interface LogPage {
  items: LogEntry[];
  next_before: string | null;
}

// ---------------------------------------------------------------- models / aliases

export interface AliasTarget {
  position: number;
  model: string;
  provider: string;
  input_per_1m: number;
  output_per_1m: number;
}

export interface RouterConfig {
  simple: string;
  complex: string;
}

export interface AliasView {
  alias: string;
  kind: 'chain' | 'router' | (string & {});
  targets: AliasTarget[];
  router_config: RouterConfig | null;
}

export interface ItemList<T> {
  items: T[];
}

// ---------------------------------------------------------------- admin

export interface WhoAmI {
  role: 'admin' | (string & {});
}

export type OverviewBucket = 'hour' | 'day';

export interface OverviewPoint {
  bucket: string;
  requests: number;
  cost_usd: number;
  cache_hits: number;
  rejected: number;
}

export interface Overview {
  from: string;
  to: string;
  bucket: OverviewBucket;
  requests: number;
  cost_usd: number;
  cache_hits: number;
  cache_hit_rate: number;
  fallbacks: number;
  rejected: number;
  errors: number;
  avg_latency_ms: number;
  p95_latency_ms: number;
  avg_overhead_ms: number;
  series: OverviewPoint[];
}

export interface CacheOverall {
  hits: number;
  lookups: number;
  hit_rate: number;
  entries: number;
  tokens_saved: number;
}

export interface CachePerKey {
  key_id: string;
  team: string;
  key_hint: string;
  cache_enabled: boolean;
  cache_threshold: number;
  hits: number;
  lookups: number;
  hit_rate: number;
  entries: number;
  tokens_saved: number;
}

export interface CacheTopEntry {
  id: string;
  team: string;
  model: string;
  prompt_text: string;
  hit_count: number;
  created_at: string;
  last_hit_at: string | null;
  expires_at: string;
}

export interface CacheStats {
  overall: CacheOverall;
  per_key: CachePerKey[];
  top_entries: CacheTopEntry[];
}

export interface CacheFlushResult {
  deleted: number;
}

export type ChaosMode = 'ok' | 'down' | 'rate_limited';

export interface ChaosConfig {
  mode: ChaosMode;
  fail_rate: number;
  latency_ms: number;
}

export interface ChaosRequest {
  mode?: ChaosMode;
  latency_ms?: number;
  fail_rate?: number;
}

export interface ProviderStats {
  window_seconds: number;
  attempts: number;
  successes: number;
  failures: number;
  success_rate: number;
  avg_latency_ms: number;
}

export interface ProviderView {
  name: string;
  base_url: string;
  timeout_ms: number;
  enabled: boolean;
  models: string[];
  chaos_supported: boolean;
  chaos: ChaosConfig | null;
  stats: ProviderStats;
}

export interface RouteEvalCase {
  id: string;
  prompt: string;
  note: string;
  expected: RouteTier;
  actual: RouteTier;
  correct: boolean;
  baseline: RouteTier;
  score: number;
  reason: string;
}

export interface RouteEvalResult {
  total: number;
  correct: number;
  accuracy: number;
  baseline_correct: number;
  baseline_accuracy: number;
  baseline_method: string;
  cases: RouteEvalCase[];
}

// ---------------------------------------------------------------- health

export interface Health {
  status: 'ok' | (string & {});
}

export interface HealthReady {
  status: 'ok' | 'degraded';
  db: 'up' | 'down';
  embedder: string;
  providers: Record<string, string>;
}

// ---------------------------------------------------------------- session

export type Role = 'team' | 'admin';

export type Session =
  | { role: 'team'; credential: string; team: string }
  | { role: 'admin'; credential: string };
