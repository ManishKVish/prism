# Prism — LLM gateway with smart routing and a semantic cache

Prism sits between your application and model providers. One OpenAI-compatible
endpoint handles provider keys, model choice, failover, streaming, per-tenant
budgets, cost metering and a semantic response cache.

- **Backend:** Spring Boot 4.2 on Java 27, Maven.
- **Frontend:** Angular 22 ops console.
- **Store:** H2 file database by default; PostgreSQL works with a URL change.
- **Upstreams:** the two provided mock providers, plus an OpenAI-compatible
  adapter that can point at OpenRouter.

## Documents

- [`docs/HLD.md`](docs/HLD.md) — high level design: parts, deployment, limits.
- [`docs/LLD.md`](docs/LLD.md) — low level design: classes, request order, algorithms, tables, endpoints.
- [`docs/INDEX.md`](docs/INDEX.md) — every document in one list.
- [`docs/WALKTHROUGH.md`](docs/WALKTHROUGH.md) — how to explain the project and run a short chat demo.

## Quick start (local)

You need JDK 27, Maven 3.9+ and Node 24.15+. Run these in five terminals from
the repository root.

```bash
# 0. Local demo credentials, once. Generated, printed, and gitignored.
python scripts/make_demo_secrets.py

# 1. Mock providers
python scripts/mock_provider.py --port 9001 --name alpha
python scripts/mock_provider.py --port 9002 --name beta

# 2. Gateway on port 8090 (the console expects this port)
cd backend
mvn -q package -DskipTests
SERVER_PORT=8090 java -jar target/prism-gateway-0.1.0.jar

# 3. Console at http://127.0.0.1:4300 (sign in as admin)
cd frontend
npm install
unset PORT
npm start

# 4. Chat client at http://127.0.0.1:4400 (sign in as analyst or viewer)
npx ng serve chat-client
```

```bash
# 5. First request (the keys live in data/local/keys.env, not in git)
source data/local/keys.env
curl -s http://localhost:8090/v1/chat/completions \
  -H "Authorization: Bearer $PRISM_KEY_SEARCH" \
  -H "Content-Type: application/json" \
  -d '{"model":"fast","messages":[{"role":"user","content":"Say hi."}]}'
```

The first start creates `backend/prism-db.mv.db` and seeds it from
`data/local/seed_keys.json` when that file exists. The files in `data/` are
templates with no credentials, so a copy of this repository cannot sign in or
spend anything. `scripts/make_demo_secrets.py` makes the local copies, prints
the passwords once, and writes the keys to `data/local/keys.env`. Delete the
database to start from a clean store.

Both Angular apps sign in with a username and password and receive a JWT. The
accounts are `admin`, `manish` (both ADMIN), `analyst` and `viewer` (USER).
Their passwords are the ones the generator printed; it stores only a PBKDF2
hash on the server. Lost them? Run the generator with `--force`, delete the
database, and start again.

Only ADMIN sees the dashboard; a USER gets the no-access page. Five failed
sign-ins for one username and client address in a minute return 429 until the
window clears. The key strings printed in `PRISM_PROBLEM_STATEMENT.md` and
`docs/capstone-pack.md` are the pack's examples: this repository no longer seeds
them, and every key from an earlier revision is now dead.

The repository holds no working admin token or JWT secret. The scripts sign in
through `POST /auth/login` like the console does. `x-admin-token` works only
when you set `PRISM_ADMIN_TOKEN` yourself.

The gateway reads `../data` relative to `backend/`. If you move the folders,
set `PRISM_DATA_DIR`.

For a live OpenRouter demo, put the key in `backend/.env.local` (copy
`backend/.env.local.example`) and run `scripts/start-live.sh`. The script
refuses to start without a key, waits for health, checks that `openrouter` is
registered, and sends one real `cloud` request. The gateway itself also refuses
to boot when a stored key allows a model whose provider is not registered, so a
manual start without the key fails with a clear message instead of dropping
`cloud` without a word. Set `PRISM_STRICT_MODEL_PROVIDERS=false` to log that
problem as an error and start anyway, which is useful for a mocks-only session.
Steps and a failure table: `docs/DEMO.md`.

## Deploy on one VPS

The repository ships a Docker setup: the gateway, two mock providers, the
console and the chat client, with Caddy in front for paths and TLS. The only
open ports are 80 and 443.

```bash
sudo bash deploy/setup-vps.sh
```

The repository is private, so a fresh server cannot clone it without a token.
Send the project from this computer instead:

```bash
bash deploy/push-to-vps.sh user@server-address
```

Then people use `https://<your-address>/chat/` for the chat client,
`https://<your-address>/` for the ops console, and
`https://<your-address>/api/v1/chat/completions` as the API endpoint, with a
virtual key in the `Authorization` header. Settings live in `deploy/.env`.
Steps, backups and limits: `docs/DEPLOY_VPS.md`.

The images were not built or started on a VPS yet, and this machine has no
Docker. The compose file and the Dockerfiles are checked for syntax only, so
expect one round of small fixes on the first run.

## Status (implemented and checked)

| Area | State |
| --- | --- |
| Load provided pricing, seed keys, provider/alias config | done |
| `POST /v1/chat/completions`, non-streaming and streaming | done |
| `x-prism-provider`, `x-prism-cache`, `x-prism-fallback`, `x-prism-cost-usd` | done |
| Virtual key auth, allowlist, RPM/TPM limits, monthly budget | done |
| Alias resolution with ordered fallbacks, retry with backoff, failover | done |
| `auto` difficulty routing over `data/routing_eval.jsonl` | done (20/20) |
| Per-key semantic cache | done for non-streaming requests |
| Metering, request log, usage API | done |
| Angular ops console: usage, request log, cache rate, provider health | done |
| JWT sign-in, ADMIN/USER roles, admin-only dashboard | done |
| Startup model check: a stored key that allows a model with no registered provider stops the boot | done |
| Second Angular app `chat-client` on port 4400 | done |
| Spring AI adapter for OpenRouter (`cloud` and `cloud-smart`) | done; live `cloud` calls, normal and streamed, on 2026-12-11; costs match OpenRouter's records |
| Provider health sliding window and health-aware routing | done: skips a provider above the error rate or the p95 latency limit |
| Spring AI stream bridge with a per-line deadline | done: a silent provider fails with 504 instead of hanging |

## Setup

Requirements: JDK 27 and Maven 3.9+. Check with `java -version`.

```bash
cd backend
mvn test          # unit tests
mvn spring-boot:run
```

The gateway listens on port 8080. Set `SERVER_PORT=8090` if 8080 is taken.

Data files are read from `../data` relative to `backend/`. Override with
`PRISM_DATA_DIR=/path/to/data`.

Environment variables:

| Variable | Default | Use |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | HTTP port |
| `PRISM_DATA_DIR` | `../data` | price table, seed keys, provider config |
| `PRISM_ADMIN_TOKEN` | unset | turns on the `x-admin-token` service path for scripts; off when unset |
| `PRISM_JWT_SECRET` | unset | signs the JWTs; at least 32 characters. When unset, a random secret is made at boot and tokens end at restart |
| `PRISM_JWT_TTL_MINUTES` | `480` | lifetime of an issued token |
| `PRISM_CORS_ALLOWED_ORIGINS` | the two dev servers on 4300 and 4400 | comma-separated browser origins the gateway accepts |
| `PRISM_UPSTREAM_TIMEOUT_MS` | `8000` | per upstream call timeout |
| `OPENROUTER_API_KEY` | unset | key for the `openrouter` provider; without it that provider is skipped |

Never commit provider keys. Put them in an ignored `.env` or a secret store.

## Run the demo

```bash
python scripts/mock_provider.py --port 9001 --name alpha
python scripts/mock_provider.py --port 9002 --name beta

source data/local/keys.env
python scripts/smoke_test.py  --url http://localhost:8080 --key "$PRISM_KEY_SEARCH" --model fast
python scripts/load_test.py   --url http://localhost:8080 --key "$PRISM_KEY_FREE_TIER" --model fast \
    --requests 30 --concurrency 10 --rpm-limit 10
```

To reproduce the failover, timeout and health-skip checks in one run:

```bash
python scripts/drill.py --url http://localhost:8090 --key "$PRISM_KEY_RESEARCH"
```

The script signs in as `admin` (change that with `--username` and `--password`).
It restores both mocks when it ends, even after a failure. Use a key with cache
off, or a repeated prompt hides the routing under test.

Demo scenarios:

- Budget: `$PRISM_KEY_BUDGET_DEMO` — first request 200, second 402
  `budget_exceeded` (cache is off for this key on purpose).
- Rate limit: `$PRISM_KEY_FREE_TIER` allows 10 requests per minute.
- Failover: `POST /admin/providers/alpha/inject {"mode":"down"}`, then a `fast`
  request is served by `beta` with `x-prism-fallback: true`. Restore with
  `{"mode":"ok"}`.
- Smart routing: `model: "auto"` with `$PRISM_KEY_RESEARCH`, then read
  `route_reason` in `GET /admin/logs`.

## Real upstream: OpenRouter through Spring AI

All demo traffic goes to the two mock providers. One extra provider, `openrouter`,
is a real upstream. It is built with Spring AI's OpenAI client pointed at
`https://openrouter.ai/api/v1`.

This path was run against openrouter.ai with a real key on 2026-12-11. The
`cloud` request returned 200, and the cost in `x-prism-cost-usd` matched the
amount OpenRouter billed for that request exactly. The adapter is also checked
against a local server that speaks the same format; see `docs/VERIFICATION.md`.

The key comes from the environment only, never from the config file:

```bash
# Git Bash
export OPENROUTER_API_KEY=sk-or-v1-...
cd backend && SERVER_PORT=8090 java -jar target/prism-gateway-0.1.0.jar
```

Without that variable the provider is skipped at startup and logged as a warning,
so the mocks stay the default for the demo. Coding-agent shells do not keep an
export, so put it in your own shell or a `.env` you source before the run.

Two aliases use it:

| Alias | Primary | Fallback |
| --- | --- | --- |
| `cloud` | `openai/gpt-5-mini` | `openai/gpt-4.1-nano` |
| `cloud-smart` | `openai/gpt-5` | `openai/gpt-5-mini` |

The exact model ids also work as direct model names. Prices for these three
models are in `data/model_pricing.json`, taken from OpenRouter's model list on
2026-12-10.

```bash
curl -s http://localhost:8090/v1/chat/completions \
  -H "Authorization: Bearer $PRISM_KEY_RESEARCH" \
  -H "Content-Type: application/json" \
  -d '{"model":"cloud","messages":[{"role":"user","content":"Say hi."}]}'
```

The response header `x-prism-provider` shows `openrouter/openai/gpt-5-mini`.

Measured on 2026-12-11: a fresh database on port 8091, one `cloud` request with
`max_tokens: 64` and the prompt "Reply with exactly one short sentence: name the
capital of France."

| Figure | Prism | OpenRouter record for the same request |
| --- | --- | --- |
| Status and time | 200 in 5.01 s | - |
| Provider | `openrouter/openai/gpt-5-mini` | `openai/gpt-5-mini-2025-08-07` |
| Prompt tokens | 19 | 19 native |
| Completion tokens | 64 | 64 native, all of them reasoning |
| Cost | `$0.00013275` | `$0.00013275` |

The price table gives 19 x $0.25/1M + 64 x $2.00/1M = $0.00013275, so the
gateway's figure and the billed figure agree to every digit. The reply text was
empty because the model spent the whole `max_tokens` budget on reasoning.

A streamed `cloud` request was run on the same day with `max_tokens: 256`:
HTTP 200 in 4.24 s, 23 content chunks, then a final chunk with usage, then
`[DONE]`. **OpenRouter did send usage on the stream.** The adapter sets Spring
AI's `streamUsage(true)`, and the last chunk held
`{"prompt_tokens":15,"completion_tokens":142,"total_tokens":157}`. So the
gateway's token counts came from the provider, not from its text estimate.

| Streamed call | Value |
| --- | --- |
| Prompt / completion tokens | 15 / 142, from OpenRouter's usage chunk |
| Cost in `/admin/logs` | `$0.00028775` = 15 x $0.25/1M + 142 x $2.00/1M |
| Visible reply | 93 characters |
| Key spend on OpenRouter | rose by exactly `$0.00028775` |

The visible reply is 93 characters, so the gateway's fallback estimate would
have counted about 23 completion tokens and reported about $0.00005, nearly six
times less than the bill. Most of the 142 tokens were reasoning and never appear
in the text. This is why a streamed request takes the provider's usage when it
arrives.

Streamed responses do not carry the `x-prism-cost-usd` header, only
`x-prism-provider`, `x-prism-cache` and `x-prism-fallback`. For a stream, read
the cost from `GET /admin/logs`.

Limits you should know about:

- Only the research key lists `cloud` in its allowlist. The database keeps the
  allowlist it was seeded with, so an existing `backend/prism-db.mv.db` must be
  deleted and rebuilt to pick up the new value.
- OpenRouter does not always send token usage on a stream. It did send it on
  2026-12-11, but when it is missing the adapter estimates from text length and
  logs that at debug level. Such a cost is an estimate, not a billed figure, and
  it is too low for a reasoning model, whose reasoning tokens are not in the
  text.
- OpenRouter's generation record lists two token counts: native (19 prompt, 64
  completion) and its own (17 prompt, 97 completion). The bill follows the
  native counts, so check costs against those.
- `google/gemini-2.5-flash` is no longer in OpenRouter's catalogue as of
  2026-12-10, so the fallback is `openai/gpt-4.1-nano`.
- The Spring AI client is built by hand, with retries turned off, so Prism keeps
  ownership of retry, failover and metering.

## Ops console (Angular)

The console reads the admin plane and never touches provider keys.

```bash
cd frontend
npm install
npm start        # http://127.0.0.1:4300
```

It shows spend and tokens per key with a budget bar, the last 40 requests
(provider, status, tokens, cost, cache, fallback, latency, retries), the 24-hour
cache hit rate and per-provider health. It refreshes every 10 seconds, and the
auto-refresh box turns that off. Provider health counts only traffic inside the
window from `degradation.window_seconds` in the config (60 s by default), and the
console shows that window length.

The console signs in through `POST /auth/login` and stores the JWT in
`localStorage`. Only a token with the role `ADMIN` reaches `/dashboard`; a USER
is sent to `/no-access`, which links to the chat client. Every admin request
carries `Authorization: Bearer <jwt>`, and the gateway checks the role again on
its side, so a hidden page is not the only defence.

Settings live in `frontend/src/app/config.ts` and `public/config.js`:

- `API_BASE` — comes from `config.js` at load time, so a built app can point at
  another gateway without a rebuild. The fallback is `http://localhost:8090`.

The Angular CLI needs Node 24.15 or newer. If your shell exports `PORT`, the
Angular dev server follows it instead of the port in `angular.json`, so run
`unset PORT` first. The gateway accepts CORS requests only from the two dev
servers on ports 4300 and 4400. Add other origins with
`PRISM_CORS_ALLOWED_ORIGINS`.

The console is read-only. It cannot create keys, change budgets or call the
  data plane, so a stolen admin token cannot be used to spend money.

## Chat client (second Angular app)

`frontend/projects/chat-client` is a second Angular application in the same
workspace. It calls the data plane the way a team app does, but it never holds a
virtual key: it sends the user's JWT, and the gateway looks up that user's key on
the server.

```bash
cd frontend
npx ng serve chat-client    # http://127.0.0.1:4400
```

Sign in as `analyst` or `viewer`. The model list comes from `GET /auth/me` and is
limited to the allowlist of the user's key, so `viewer` sees `fast` only. Each
answer shows provider, cache, fallback, cost, tokens and wall-clock latency —
the same headers the console logs.

- Send the same prompt twice as `viewer` to see a cache hit.
- `cloud` and `cloud-smart` need `OPENROUTER_API_KEY`. Without it those aliases
  return 502 `upstream_error`.
- Build each app by name: `npx ng build prism-console` and
  `npx ng build chat-client`.

## API

Health:

- `GET /health` — `{status, service, uptime_seconds}`. No token, no private data.

Auth plane:

- `POST /auth/login` — `{username, password}` returns `{token, expires_at, user}`;
  `user.models` is the allowlist of that user's key. Five failures per username
  and address in a minute return 429 `rate_limit_exceeded`.
- `GET /auth/me` — the same `user` view for a valid Bearer token.

Data plane (OpenAI-compatible):

- `POST /v1/chat/completions` — `Authorization: Bearer <virtual-key>` or a user
  JWT. `model` is `fast`, `smart`, `auto`, or a model name from the price table.
  `stream: true` returns SSE ending in `data: [DONE]`.

Admin plane (header `Authorization: Bearer <jwt with role ADMIN>`):

- `GET /admin/usage?key=&from=&to=` — spend and token totals per key per month.
- `GET /admin/logs?key=&limit=` — newest request log entries.
- `GET /admin/cache/stats` — 24-hour hit rate.
- `GET /admin/providers/health` — success/failure/fallback counts, average and
  p95 latency per provider over a sliding window; the body names the window in
  `window_seconds` and the latency limit in `p95_latency_ms`. Counts leave the
  window, so an old failure burst does not keep a provider degraded.
- `GET /admin/keys` — seeded tenants and their guardrails.
- `GET /admin/routing/eval` — accuracy per routing case plus a length baseline.
- `POST /admin/providers/{name}/inject` — forwards failure injection to a mock.

Errors use the OpenAI shape `{"error":{"message","type","code"}}` with:
401 `authentication_error`, 403 `model_not_allowed` or `forbidden`,
404 `not_found_error`, 429 `rate_limit_exceeded`, 402 `budget_exceeded`,
502 `upstream_error`.

## Design decisions

**Guard order.** auth → model resolution → allowlist → rate limit → budget →
cache → upstream. Rejections are logged like any other request, so the log
explains itself.

**Budget accounting.** Admission reserves the known *input* cost with one
conditional update: `spent + reserved + estimate <= budget`. Completion cost is
unknown at admission, so a burst of in-flight requests can overshoot the budget
by its own completion cost. This keeps the tiny-budget demo honest: the first
request passes, the second is rejected. State is per key per calendar month,
and the row is created on first use.

**Rate limiting.** One lock-protected sliding window per key (60 s), in memory.
Race-safe for a single instance; distributed limiting is out of scope.

**Routing.** Aliases resolve to a primary plus an ordered fallback chain.
`auto` scores reasoning markers ("prove", "design a", "trade-off", "estimate",
"how you would confirm") against simple-task markers ("convert", "translate",
"extract", "one-line"). Length is never a signal. The route reason is stored per
request.

**Retries and failover.** Transient failures (5xx, 429, connection errors) retry
with exponential backoff (200 ms, 400 ms). A timeout is not retried on the same
provider; the chain moves on. Failover is recorded in the log and the
`x-prism-fallback` header.

**Health-aware routing.** Before a call, the gateway drops a provider when
either rule fires after at least 5 attempts:

- the error rate in the health window reaches `degradation.error_rate_threshold`
  (0.5);
- the 95th percentile of the latency of its successful calls reaches
  `degradation.p95_latency_ms` (5000). This catches a provider that answers but
  is too slow, where nothing fails and the error rate stays at zero.

If every provider in the chain is degraded, the chain is tried as-is: a request
is never refused just because health looks bad. Skipping stops new samples, so a
provider comes back when its old samples leave the window (60 s by
`degradation.window_seconds`). All of this is in memory per instance.

The p95 covers the whole upstream call, so a stream counts its full duration.
Latency is taken from successful calls only, and the window is not trimmed by
latency, so one slow minute can skip a provider for the next minute.

**Streaming.** The upstream body is read line by line and each `data:` frame is
written and flushed immediately. Failover happens only before the first byte
reaches the client. A mid-stream failure ends the stream with an error event and
`data: [DONE]`, then logs `upstream_error`; outputs are never spliced from two
providers. Usage is taken from the final upstream chunk.

**Cache scoping.** Cache entries are keyed by virtual key *and* the alias used
(`fast`/`smart`), and the lookup query filters on both, so a response can never
cross tenants. The cache stores the full conversation text as the prompt, not
just the last message, so multi-turn requests do not collide.

**Cache matching.** A documented local substitute for an embedding model:
lower-cased, stemmed, stopword-filtered tokens hashed into a 512-dimension
vector. The score is `0.4 x cosine + 0.6 x containment`, minus a penalty for
meaningful probe words the cached prompt does not contain (0.12 each, cap 0.36).
The penalty is what keeps a freshly tagged prompt ("(a3f9c2b1) What is a load
balancer?") from hitting an untagged entry. Threshold comes from the seed data
(0.92 search, 0.85 free tier).

**Known limitations.**

- The matcher is lexical, not a real embedding model. It matches pair A but not
  pair B of the provided paraphrase pairs (pair B shares only "annual plan").
- Streaming requests always go upstream; only non-streaming responses are
  cached, so a stream is never replayed from cache.
- Rate limiting and budget locks are single-instance.
- Prompt and response bodies are not logged; only counts, cost and metadata.
- The OpenRouter path uses the Spring AI adapter, not the plain HTTP one. Both a
  normal and a streamed `cloud` request were run live on 2026-12-11. When
  OpenRouter sends no usage on a stream, token counts are estimated at about
  four characters per token, which undercounts reasoning models.
- The Spring AI stream queues chunks in memory until the gateway reads them.
  The plain HTTP path reads with socket backpressure; a very slow client and a
  long completion can use more memory on the Spring AI path.

## Verification

See `docs/VERIFICATION.md` for measured smoke, load, routing and failover
results, including the exact accounting reconciliation.
