# Low Level Design (LLD) — Prism

Status: matches `main` at commit `9c0ec17`. Line numbers move; names and
behaviour do not. For the system view, read `docs/HLD.md`.

## 1. Code layout

```
backend/src/main/java/com/prism/gateway/
  PrismApplication.java        entry point
  api/                         HTTP layer
  config/                      settings, config file, JSON
  core/                        request pipeline and algorithms
  domain/                      JPA entities and repositories
  provider/                    upstream adapters
  security/                    keys, JWT, passwords, login limit
  seed/                        seed loaders
  startup/                     startup model/provider check
backend/src/test/java/...      unit tests, one class per algorithm
data/                          pricing, keys, users, config, eval sets
deploy/                        Docker, Caddy, scripts, zip packager
docs/                          design and run documents
frontend/                      Angular workspace, two apps
scripts/                       mocks, smoke test, load test, drill, tools
```

## 2. Component detail

| Class | Kind | Responsibility |
| --- | --- | --- |
| `api/ChatCompletionsController` | REST | `POST /v1/chat/completions`; writes JSON or SSE, sets `x-prism-*` headers |
| `api/AuthController` | REST | `POST /auth/login`, `GET /auth/me` |
| `api/AdminController` | REST | `/admin/usage`, `/logs`, `/cache/stats`, `/providers/health`, `/keys`, `/routing/eval`, `/providers/{name}/inject` |
| `api/HealthController` | REST | `GET /health`, `GET /healthz` |
| `api/AdminSecurityInterceptor` | Filter | Requires a JWT with role `ADMIN`, or `x-admin-token` when `PRISM_ADMIN_TOKEN` is set |
| `api/ApiExceptionHandler` | Advice | Converts errors to the OpenAI error shape |
| `api/ApiModels` | Records | Request, message, response, usage and error types |
| `core/GatewayService` | Service | The pipeline: `prepare`, `complete`, `stream`, `pump` |
| `core/AliasRouter` | Service | Resolves an alias to a chain of `ChainEntry(provider, model)`; routes `auto` by difficulty |
| `core/DifficultyClassifier` | Component | Weighted marker scoring; returns tier and reason |
| `core/RateLimiter` | Component | Lock-protected sliding windows per key, 60 s |
| `core/BudgetService` | Service | `reserve`, `settle`, `release` on the monthly usage row, atomic SQL |
| `core/CostCalculator` | Component | Token estimate from text; cost from the price table |
| `core/SemanticCacheService` | Service | `lookup`, `store`; per key and per alias |
| `core/SemanticScorer` | Component | Similarity score for the lexical matcher |
| `core/LexicalEmbedding` / `OpenAiEmbeddingSource` / `EmbeddingSource` | Components | 512-dimension lexical vector, or a real model when enabled |
| `core/ProviderHealth` | Component | Sliding window of outcomes and latencies; decides "skip this provider" |
| `core/RoutingEvalService` | Service | Runs `data/routing_eval.jsonl` and reports accuracy |
| `provider/ProviderRegistry` | Service | Name to adapter map, built at startup from the config |
| `provider/OpenAiCompatibleAdapter` | Adapter | Plain HTTP, OpenAI format, streaming with backlog |
| `provider/SpringAiOpenRouterAdapter` | Adapter | Spring AI client for `openrouter`; `streamUsage(true)` |
| `provider/SpringAiLineSource` | Adapter | Bridges the Spring AI stream to `nextLine()` with a per-line deadline |
| `security/ApiKeyResolver` | Component | Bearer value to virtual key: a key as-is, or a JWT resolved to the user's key |
| `security/JwtService` | Component | HS256 sign and verify, TTL from settings |
| `security/PasswordHasher` | Component | PBKDF2 hash and verify |
| `security/LoginRateLimiter` | Component | Five failures per username and address per minute |
| `startup/ModelCoverageCheck` | Startup | Stops the boot when a key allows a model with no registered provider, unless strict mode is off |

## 3. Request pipeline

`GatewayService.prepare()` runs the guards in this fixed order. Each rejection
writes a `request_log` row with the matching status.

| Step | Check | Failure | Status | `type` |
| --- | --- | --- | --- | --- |
| 1 | `Authorization: Bearer` present and resolvable | missing or unknown value | 401 | `authentication_error` |
| 2 | Key exists with `status = active` | unknown or disabled | 401 | `authentication_error` |
| 3 | `model` not blank | blank | 400 | `invalid_request_error` |
| 4 | `messages` not empty | empty | 400 | `invalid_request_error` |
| 5 | At least one non-blank user message | none | 400 | `invalid_request_error` |
| 6 | Alias or model resolves | unknown | 404 | `not_found_error` |
| 7 | Key allowlist contains the requested name | not allowed | 403 | `model_not_allowed` |
| 8 | Rate limit, requests and prompt tokens | over | 429 | `rate_limit_exceeded` |
| 9 | Budget reserve for the input cost | over | 402 | `budget_exceeded` |
| 10 | Cache lookup (normal requests only) | hit returns early | 200 | — |

Notes on step 8: the request window is counted before the token window, and
the prompt token estimate enters the token window. The reason string
(`requests_per_minute` or `tokens_per_minute`) is in the error message.

Note on step 9: the reservation is the cost of the prompt on the primary model.
The completion cost is unknown at that moment.

### 3.1 Normal request, after admission

1. `SemanticCacheService.lookup(key, tierAlias, conversationText, threshold)`.
   The probe it returns is reused for `store`, so the vector is made once.
2. On hit: `budget.settle(..., cost = 0, ..., cacheHit = true)`, write
   `cache_hit` log row, return headers `x-prism-provider: cache/semantic`,
   `x-prism-cache: hit`, `x-prism-cache-match`, `x-prism-fallback: false`,
   `x-prism-cost-usd: 0`.
3. On miss: walk the provider chain. For each entry: skip the provider if
   `ProviderHealth` says degraded; open the call with the upstream timeout;
   on a transient error (5xx, 429, connection) retry with backoff; on timeout,
   move to the next entry. Record successes and failures in `ProviderHealth`.
4. Cost: `promptTokens x input/1M + completionTokens x output/1M` from
   `data/model_pricing.json`, rounded by `CostCalculator`.
5. Store the completion in the cache when the cache is on.
6. `budget.settle(key, reserved, realCost, prompt, completion, false)`.
7. Write the log row: provider, model, tokens, cost, cache `miss`, fallback
   flag, retries, latency, upstream latency.
8. No provider could serve: `budget.release`, status `upstream_error`, 502.

### 3.2 Streamed request

1. Same admission. The cache is not read for streams and nothing is written.
2. The chain is reordered by health before the first call.
3. The first adapter that opens a stream wins. Fallback is recorded when the
   serving entry is not the first of the original chain.
4. `pump()` reads lines, keeps only `data:` frames, copies the usage numbers
   from any chunk that has them, writes and flushes at once, and ends with
   `data: [DONE]`.
5. Completed stream: settle the reservation with the real cost and log
   `streamed = true`. Broken stream: write an error event, release the
   reservation, log `upstream_error`.
6. Headers are sent before the body, so `x-prism-cost-usd` is absent on a
   stream. Read the cost from `/admin/logs`.

## 4. Algorithms

### 4.1 Rate limiter (`RateLimiter`)

- State: two `HashMap<String, Deque<...>>` per instance, one for request
  timestamps, one for `(timestamp, promptTokens)` samples.
- `synchronized tryAcquire(key, rpm, tpm, promptTokens)`: prune samples older
  than 60 000 ms, check the request count, sum the token window, then append
  the new samples. One atomic decision, so concurrent bursts cannot over-admit.
- `tpm <= 0` means no token limit.
- Restart clears all windows. A second instance doubles the allowance.

### 4.2 Budget (`BudgetService`)

- Row identity: `usage_record.id = "<virtualKey>:<YYYY-MM>"`, in UTC.
- `reserve`: one conditional update
  `spent_usd + reserved_usd + estimate <= monthly_budget_usd`. On success it
  adds the estimate to `reserved_usd`. On failure it returns the message used
  in the 402 body.
- `settle`: removes the reservation, adds the real cost to `spent_usd`, adds
  the request count and tokens, adds a cache hit when `cacheHit` is true.
- `release`: removes the reservation only, for a failure before any provider
  produced output.
- Overshoot: concurrent admitted requests can each reserve the input cost and
  then spend more on completion. The maximum overshoot is the sum of the
  in-flight completion costs.

### 4.3 Cache matching (`SemanticScorer`, `SemanticCacheService`)

- Scope: `(virtual_key, alias)`. The query filters on both, so an answer never
  crosses tenants or model tiers.
- Prompt text: the whole conversation, `role: text` per line, so multi-turn
  requests do not collide.
- Lexical vector: lower-case, stopword removal, light stemming, hash into 512
  dimensions.
- Score: `0.4 x cosine + 0.6 x containment`, minus `0.12` for each meaningful
  probe word missing from the cached prompt, capped at `0.36`, floored at 0.
- Hit when `score >= virtual_key.cache_threshold` (0.92 search, 0.85 free tier
  in the seed data).
- TTL 24 h, at most 500 entries per key, oldest replaced first.
- Optional real embeddings: `prism.cache.embedding.enabled=true` with an
  OpenRouter model. Separate threshold, default 0.79, which the 101-pair study
  shows is too low: it served a wrong answer 14% of the time.

### 4.4 Difficulty routing (`DifficultyClassifier`, `AliasRouter`)

- Weighted markers. Complex examples: `prove` +3.0, `design a` +3.0,
  `trade-off`, `estimate`, `how you would confirm`. Simple examples:
  `convert` -3.0, `translate`, `extract`, `one-line`.
- Length is never a signal.
- `score >= 2.0` means complex, otherwise simple. The tier maps to `smart` or
  `fast` by `route_by_difficulty` in the config.
- The reason string is stored in `request_log.route_reason`.
- Accuracy on `data/routing_eval.jsonl`: 20/20, also shown in `/admin/routing/eval`
  next to a length-only baseline.

### 4.5 Health-aware routing (`ProviderHealth`)

- Sliding window of `(timestamp, outcome, latencyMs)` events, in memory,
  `degradation.window_seconds` wide (60 by default).
- A provider counts as degraded when, after at least `MIN_SAMPLES = 5`
  attempts, the error rate reaches `error_rate_threshold` (0.5) or the p95 of
  successful call latency reaches `p95_latency_ms` (5000).
- `preferHealthy` moves degraded providers to the end of the chain. If all are
  degraded the chain is used as given, so traffic is never refused on health
  alone.
- Skipping stops new samples, so a provider returns when its old samples leave
  the window.

### 4.6 Retry, timeout, failover

- `prism.retry`: at most 3 attempts, first backoff 200 ms, multiplier 2.
- A timeout is not retried on the same provider; the chain moves on.
  Connection timeout 2000 ms, read timeout `PRISM_UPSTREAM_TIMEOUT_MS` (8000).
- Failover sets `x-prism-fallback: true` and is logged.
- Streams: each line has its own deadline. Reactor's `timeout` does not fire
  while the body read blocks, so the bridge enforces the deadline itself and
  reports 504. Disposal runs on a virtual thread.

## 5. HTTP interface

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| GET | `/health`, `/healthz` | none | `{status, service, uptime_seconds}` |
| POST | `/auth/login` | none | `{username, password}` to `{token, expires_at, user}` |
| GET | `/auth/me` | JWT | The same `user` view |
| POST | `/v1/chat/completions` | virtual key or JWT | Chat, normal or streamed |
| GET | `/admin/usage?key=&from=&to=` | ADMIN | Spend and tokens per key per month |
| GET | `/admin/logs?key=&limit=` | ADMIN | Newest log rows |
| GET | `/admin/cache/stats` | ADMIN | 24 h hit rate |
| GET | `/admin/providers/health` | ADMIN | Counts, average and p95 latency, window |
| GET | `/admin/keys` | ADMIN | Tenants and guardrails |
| GET | `/admin/routing/eval` | ADMIN | Router accuracy and baseline |
| POST | `/admin/providers/{name}/inject` | ADMIN | Mock fault injection: `{"mode":"down"}` or `{"mode":"ok"}` |

Response headers on a served request: `x-prism-provider`,
`x-prism-cache` (`hit`/`miss`), `x-prism-fallback` (`true`/`false`), and
`x-prism-cost-usd` on normal responses only. Cache hits add
`x-prism-cache-match` (`exact`, `semantic` or `lexical`).

Error body: `{"error":{"message","type","code"}}`.

## 6. Database

H2 file by default (`AUTO_SERVER=TRUE`, `ddl-auto=update`), PostgreSQL by a
URL change. Decimal columns use `BigDecimal`, money at scale 12.

| Table | Key | Columns |
| --- | --- | --- |
| `virtual_key` | `virtual_key` | `team`, `monthly_budget_usd`, `requests_per_minute`, `tokens_per_minute`, `model_allowlist` (comma list), `cache_enabled`, `cache_threshold`, `status`, `created_at` |
| `app_user` | `username` | `display_name`, `password_hash`, `role`, `virtual_key`, `created_at` |
| `request_log` | `request_id` | `virtual_key`, `requested_model`, `resolved_provider`, `resolved_model`, `status`, `prompt_tokens`, `completion_tokens`, `cost_usd`, `cache`, `fallback`, `route_reason`, `retries`, `latency_ms`, `upstream_latency_ms`, `streamed`, `created_at`; index `(virtual_key, created_at)` |
| `usage_record` | `id = key:period` | `virtual_key`, `period` (YYYY-MM), `spent_usd`, `reserved_usd`, `requests`, `prompt_tokens`, `completion_tokens`, `cache_hits` |
| `cache_entry` | `id` (40) | `virtual_key`, `model`, `prompt_key`, `embedding_model` (`lexical` when null), `vector` (LOB), `response_body` (LOB), `completion_id`, `created_at`, `expires_at`, `hit_count`; index `(virtual_key, model)` |

Seed sources: `data/model_pricing.json`, `data/seed_keys.json`,
`data/seed_users.json`, `data/gateway_config.sample.json`. The seed loaders
write rows only on first use; an existing database keeps its old values, so a
changed allowlist needs a fresh database.

## 7. Configuration

| Key (YAML) | Environment | Default | Effect |
| --- | --- | --- | --- |
| `server.port` | `SERVER_PORT` | 8080 (8090 in Docker) | HTTP port |
| `prism.data-dir` | `PRISM_DATA_DIR` | `../data` | Pricing, keys, config |
| `spring.datasource.url` | `SPRING_DATASOURCE_URL` | `jdbc:h2:file:./prism-db` | Store |
| `prism.jwt-secret` | `PRISM_JWT_SECRET` | unset, random per boot | Token signing; unset means sessions end at restart |
| `prism.jwt-ttl-minutes` | `PRISM_JWT_TTL_MINUTES` | 480 | Token lifetime |
| `prism.admin-token` | `PRISM_ADMIN_TOKEN` | unset | Turns on `x-admin-token` for scripts |
| `prism.cors.allowed-origins` | `PRISM_CORS_ALLOWED_ORIGINS` | dev ports 4300, 4400 | Accepted browser origins |
| `prism.upstream-timeout-ms` | `PRISM_UPSTREAM_TIMEOUT_MS` | 8000 | Read timeout |
| `prism.cache.ttl-hours` | — | 24 | Cache lifetime |
| `prism.cache.max-entries-per-key` | — | 500 | Cache size cap |
| `prism.cache.embedding.*` | `PRISM_CACHE_EMBEDDING_*` | disabled, 0.79 | Real embeddings for the cache |
| `prism.strict-model-providers` | `PRISM_STRICT_MODEL_PROVIDERS` | true (false in Docker) | Boot check for missing providers |
| — | `OPENROUTER_API_KEY` | unset | Registers the `openrouter` provider |
| `prism.retry.*` | — | 3 attempts, 200 ms, x2 | Retry policy |
| `degradation.*` (config file) | — | 0.5, 60 s, 5000 ms | Health skip rules |
| — | `API_BASE` (web) | `/api` | Gateway URL for the browser apps |

## 8. Concurrency and state

| State | Where | Survives restart | Safe with 2 instances |
| --- | --- | --- | --- |
| Keys, users, logs, usage, cache | Database | Yes | Writes yes, but limits double |
| Rate windows | Heap | No | No |
| Health windows | Heap | No | No |
| JWT secret without the env value | Heap | No | No |

## 9. Tests

Unit tests, one file per algorithm, in `backend/src/test/java`:
`AliasRouterTest`, `CostCalculatorTest`, `ProviderHealthTest`,
`RateLimiterTest`, `RoutingEvalTest`, `SemanticCacheScoringTest`,
`SemanticEmbeddingCacheTest`, `SpringAiLineSourceTest`,
`SpringAiOpenRouterAdapterTest`, `ApiKeyResolverTest`, `JwtServiceTest`,
`LoginRateLimiterTest`, `PasswordHasherTest`, `AdminSecurityInterceptorTest`,
`ModelCoverageTest`.

End-to-end checks: `scripts/smoke_test.py`, `scripts/load_test.py`,
`scripts/drill.py` (failover, timeout, health skip) and `deploy/verify.sh`
(TLS, sign-in, rate limit, budget, headers against a live stack).

## 10. Known defects and limits

1. The cache matcher is lexical. It matches paraphrase pair A and misses pair B.
2. Streams are never cached and never read from cache.
3. Rate limit, budget reservation and health are single-instance only.
4. A prompt or response body is never stored, except the cached answer.
5. The Spring AI bridge queues chunks in memory until the gateway reads them;
   a slow client with a long completion uses more memory there.
6. Token counts are estimated at about four characters per token when the
   provider sends no usage; this undercounts reasoning models.
7. The Docker stack has not run on a real server yet, so the first start may
   need fixes.
