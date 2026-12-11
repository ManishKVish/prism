export interface KeyInfo {
  virtual_key: string;
  team: string;
  monthly_budget_usd: number;
  requests_per_minute: number;
  tokens_per_minute: number;
  model_allowlist: string;
  semantic_cache: { enabled: boolean; similarity_threshold: number };
  status: string;
}

export interface UsageSummary {
  key: string | null;
  from: string;
  to: string;
  requests: number;
  prompt_tokens: number;
  completion_tokens: number;
  cost_usd: number;
  cache_hits: number;
  reserved_usd: number;
  by_period: { period: string; requests: number; cost_usd: number }[];
}

export interface UsageRow {
  info: KeyInfo;
  usage: UsageSummary;
}

export interface LogEntry {
  request_id: string;
  virtual_key: string | null;
  requested_model: string | null;
  resolved_provider: string | null;
  resolved_model: string | null;
  status: string;
  prompt_tokens: number;
  completion_tokens: number;
  cost_usd: number;
  cache: string;
  fallback: boolean;
  route_reason: string | null;
  retries: number;
  latency_ms: number;
  upstream_latency_ms: number | null;
  streamed: boolean;
  created_at: string;
}

export interface LogsResponse {
  count: number;
  entries: LogEntry[];
}

export interface CacheStats {
  window_hours: number;
  hits: number;
  requests: number;
  hit_rate: number;
}

export interface ProviderStat {
  provider: string;
  ok: number;
  failed: number;
  fallbacks: number;
  error_rate: number;
  avg_latency_ms: number;
  p95_latency_ms: number;
  healthy: boolean;
}

export interface HealthResponse {
  window_seconds: number;
  p95_latency_ms: number;
  providers: Record<string, ProviderStat>;
  configured: string[];
}
