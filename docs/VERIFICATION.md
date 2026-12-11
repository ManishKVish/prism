# Verification report (work in progress)

Environment: Windows, JDK 27.0.1.1 (Temurin), Spring Boot 4.2.0, H2 file store,
mock providers alpha (9001) and beta (9002). Gateway run on port 8090 because
8080 was already in use by another local service.

Note: the keys named in this report are the values that were seeded when it was
written. The seed files now hold no credentials, and the local seed generates
different values, so those keys no longer work. Use the keys in
`data/local/keys.env` when you repeat a command.

Run date: 2026-12-11 (local).

## Unit tests

`mvn test` — 65 tests, 0 failures.

| Test | Cases |
| --- | --- |
| `CostCalculatorTest` | cost math, header form, unknown price, input-only floor |
| `ProviderHealthTest` | window, threshold, recovery, p95 latency skip, nearest-rank p95 |
| `SpringAiOpenRouterAdapterTest` | completion, stream, 429, mid-stream error, stall |
| `SpringAiLineSourceTest` | close disposes, bind after close disposes, single dispose and dropped lines |
| `RateLimiterTest` | 20 threads x 5 attempts with a limit of 10 -> exactly 10 admitted; token window |
| `RoutingEvalTest` | 20/20 labelled cases, length baseline 8/20 |
| `SemanticCacheScoringTest` | pair A hit, salted repeat miss, 2FA near-miss, unrelated prompt, exact repeat |
| `AliasRouterTest` | alias chain, auto -> smart, auto -> fast, unknown model |
| `JwtServiceTest` | issue/verify, admin claim, changed payload, other secret, garbage input, short secret refused, random secret when unset |
| `PasswordHasherTest` | salt, correct and wrong password, malformed stored value |
| `AdminSecurityInterceptorTest` | admin token, USER 403, broken 401, no credential 401, service token on and off, preflight |
| `ApiKeyResolverTest` | plain key, user JWT to key, invalid JWT, user without key, empty bearer |
| `LoginRateLimiterTest` | five failures then blocked, reset, one caller does not block another |

## Smoke test

`python scripts/smoke_test.py --url http://localhost:8090 --key prism-sk-search-1a2b3c --model fast`

```
17 passed, 1 warnings, 0 failed
```

Only WARN: pair B paraphrase is a miss ("What is the refund policy for annual
plans?" vs "If I bought an annual plan, can I get my money back?"). Pair A hits,
which satisfies the "semantic, not exact-only" check. The lexical matcher cannot
connect "refund" to "money back" without a real embedding model.

## Load test and accounting

`python scripts/load_test.py --url http://localhost:8090 --key prism-sk-free-7g8h9i --model fast --requests 30 --concurrency 10 --rpm-limit 10`

| Metric | Result |
| --- | --- |
| accepted (200) | 10 |
| rate limited (429) | 20 |
| over-admission | 0 (10 accepted, limit 10) |
| latency avg / p95 | 128 ms / 199 ms (earlier run: 302 ms / 375 ms) |

Client-side totals vs `GET /admin/usage?key=prism-sk-free-7g8h9i`:

| Field | Client | Usage API |
| --- | --- | --- |
| accepted requests | 10 | 10 |
| prompt tokens | 120 | 120 |
| completion tokens | 266 | 266 |
| cost USD | 0.000178 | 0.0001776 |

An earlier run reported 265 completion tokens and 0.000177 USD on both sides.
The small drift is expected: every load-test request carries a random salt, so
the mock picks a different reply template and a different completion length.

Costs are stored at 12 decimal places; the header prints the same scale, so the
figures reconcile exactly at the printed precision.

## Routing eval

`GET /admin/routing/eval` — total 20, correct 20, accuracy 1.000, length-only
baseline (words > 45 => smart) 0.400. All 20 cases pass, including the traps
`route_006`, `route_007`, `route_010` (long but trivial -> fast) and
`route_011`, `route_012`, `route_013`, `route_019`, `route_020` (short but hard
-> smart).

## Failure drill

| Check | Observed |
| --- | --- |
| Budget key, first request | 200 |
| Budget key, second request | 402 `budget_exceeded` |
| alpha down, `fast` request | served by `beta/beta-small`, `x-prism-fallback: true` |
| cache isolation, same prompt, two keys | both `x-prism-cache: miss` |
| streaming pacing | 24 chunks, first at 49 ms, median gap 21 ms, last at 482 ms |

The streaming numbers match the mock provider's 20 ms per-token pacing, so the
gateway is not buffering.

## Reproducible degradation drills

```bash
python scripts/drill.py --url http://localhost:8090 --key prism-sk-research-4d5e6f
```

The script resets both mocks, waits out the health window if a past run left
failures behind, runs the three drills, and always restores the mocks in a
`finally` block. It needs no dependencies.

Run on 2026-12-11 against the gateway on 8090 (upstream timeout 8000 ms):

| Drill | Injected | Observed |
| --- | --- | --- |
| Failover | alpha `{"mode":"down"}` | 200, `x-prism-provider: beta/beta-small`, `x-prism-fallback: true`, `x-prism-cache: miss`, `x-prism-cost-usd: 0.0000067` |
| Timeout | both mocks `latency_ms: 10000` | 502 `upstream_error`, message "Provider beta timed out"; gateway log latency 16003 ms with `retries=2` |
| Health skip | alpha `fail_rate: 1.0`, 3 requests | all 200 from beta; alpha `failed=6`, `error_rate=1.0`, `healthy=false`; the next request took 25 ms and left alpha `failed` at 6 |

Result: 18 passed, 0 failed. The skipped request never reached alpha, which is
the point of the check: the health window removes the provider before the call,
so the client does not pay for two failed attempts.

Two honest notes on the timeout row:

- A fully timed-out chain returns **502** `upstream_error` with "timed out" in
the message, not 504. 504 is the internal `UpstreamException` status; the client
contract maps an exhausted chain to 502.
- The gateway's own log records 16003 ms for two 8 s attempts, but the client
wall clock was 20172 ms. The extra ~4 s is outside the logged request and I did
not trace it. The 16 s figure comes from the log, not from the stopwatch.

## Security checks (run on 2026-12-11 against the gateway on 8090)

The gateway ran with no `PRISM_ADMIN_TOKEN` and no `PRISM_JWT_SECRET`, so it
logged the random-secret warning and used a per-run key. Ten HTTP checks passed:

| Check | Observed |
| --- | --- |
| `GET /health` | 200 `{"status":"ok","service":"prism-gateway","uptime_seconds":127}` |
| `GET /no-such-route` | 404 `not_found_error` "No such route" |
| CORS from `http://evil.example:4300` | 403, no `Access-Control-Allow-Origin` |
| CORS from `http://localhost:4300` | allowed origin echoed |
| `POST /auth/login` as admin | 200 with a token |
| `GET /admin/keys` with that token | 200 |
| `GET /admin/keys` with `x-admin-token: prism-admin-dev` | 401 "the service token is not configured" |
| Five wrong sign-ins for one user | 401 each |
| The sixth wrong sign-in | 429, `Retry-After: 60`, `rate_limit_exceeded` |
| Sign-in for another username | 200, so one blocked user does not block the rest |

The failure drill also passed after the script switched from `x-admin-token` to
`POST /auth/login` (same 18 checks).

## Ops console

Angular 22 console at `http://127.0.0.1:4300`, built with `npm run build` and
loaded in a browser. It renders the four seeded tenants, the request log, the
cache hit rate and provider health from the admin endpoints. Every admin call
returned 200 in the browser network log, with no console errors. A provider-down
request showed `fallback: yes` and `beta` with `3 retries`.

## OpenRouter through Spring AI

- `SpringAiOpenRouterAdapterTest` runs the real Spring AI client against a local
  HTTP server that speaks the OpenRouter format. Three cases pass: a completion
  with usage, an SSE stream rebuilt as OpenAI chunks with a usage chunk, and a
  429 from the provider turned into a transient `UpstreamException`.
- End to end through the gateway, with the provider pointed at mock alpha and a
  dummy key: `cloud` returned 200 with `x-prism-provider: openrouter/alpha-small`
  and cost `$0.0000117` for 6 prompt and 18 completion tokens, which matches the
  price table. The streamed request logged `status=ok`, 4 / 17 tokens and
  `$0.0000108`, and the client received `[DONE]` after a usage chunk.
- With `OPENROUTER_API_KEY` unset the provider is skipped at startup
  (`Provider openrouter is not registered`), `fast` still returns 200 from the
  mocks, and `cloud` returns 502
  `Provider 'openrouter' is not registered: OPENROUTER_API_KEY is not set`.
- Live call on 2026-12-11: fresh database (no seeded history) on port 8091,
  fresh JVM, real key in `OPENROUTER_API_KEY`, one `cloud` request with
  `max_tokens: 64`. Result: HTTP 200 in 5.01 s, `x-prism-provider:
  openrouter/openai/gpt-5-mini`, `x-prism-cache: miss`, `x-prism-fallback:
  false`, `x-prism-cost-usd: 0.00013275`, usage 19 prompt + 64 completion = 83.
- The same request in OpenRouter's `GET /api/v1/generation?id=gen-...` record:
  served by `openai/gpt-5-mini-2025-08-07`, `native_tokens_prompt: 19`,
  `native_tokens_completion: 64` (`native_tokens_reasoning: 64`),
  `finish_reason: length`, `usage: 0.00013275`. The billed cost and the gateway
  header have the same value.
- Price check: `data/model_pricing.json` holds $0.25 input and $2.00 output per
  1M for `openai/gpt-5-mini`. OpenRouter's `/api/v1/models` returns
  `0.00000025` and `0.000002` per token, the same prices. 19 x 0.25/1M +
  64 x 2.00/1M = 0.00013275, which matches both figures.
- The reply text was empty: the model spent all 64 completion tokens on
  reasoning, so `finish_reason` was `length`, not `stop`. This is a model
  behaviour, not a gateway error.
- Live streamed call on 2026-12-11: another fresh database on port 8091, one
  `cloud` request with `stream: true` and `max_tokens: 256`. HTTP 200 in 4.24 s,
  23 content chunks, a usage chunk, then `[DONE]`. OpenRouter **did** send usage:
  the last chunk held `prompt_tokens: 15`, `completion_tokens: 142`,
  `total_tokens: 157`.
- Token source for that stream: provider usage, not the text estimate. Proof:
  `/admin/logs` recorded 15 / 142 tokens and `cost_usd: 0.000287750`, which is
  15 x $0.25/1M + 142 x $2.00/1M. The key's spend on OpenRouter rose from
  `0.00013275` to `0.0004205`, a rise of exactly `0.00028775`. The gateway log
  has no "stream had no usage; estimated" line.
- Why the estimate would have been wrong: the visible reply is 93 characters
  ("The Eiffel Tower is an iconic wrought-iron lattice tower in Paris, France,
  completed in 1889."), so the four-characters-per-token rule would have counted
  about 23 completion tokens and reported about $0.00005, nearly six times below
  the bill, because the reasoning tokens are not in the text.

## Not yet verified

- A live OpenRouter stream that sends no usage chunk. Live streams did send
  usage, so the estimate path has local-server tests only.
- The p95 latency skip end to end. It has unit tests only; the drills above
  cover the error-rate path, which skips a provider with the same call.
- Restart persistence of keys, logs and usage.
