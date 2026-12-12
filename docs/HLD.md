# High Level Design (HLD) — Prism

Status: current for `main` at commit `9c0ec17` (December 2026).
This document describes the system as built. For class-level detail, read
`docs/LLD.md`. For the full document list, read `docs/INDEX.md`.

## 1. Purpose

Prism is one gateway between application code and large language model (LLM)
providers. A team calls one OpenAI-compatible endpoint. Prism does these jobs:

- hides provider keys from the client;
- chooses the model, retries, and fails over to a second provider;
- enforces per-tenant limits (requests, tokens, monthly spend);
- caches answers so a repeated question costs nothing;
- records tokens and cost for each request;
- shows the numbers in an operations console.

The client code does not change when the provider changes. Only the gateway
configuration changes.

## 2. Goals and non-goals

**Goals**

1. One data-plane endpoint: `POST /v1/chat/completions`, normal and streamed.
2. Correct money and token accounting that matches provider records.
3. Clear per-tenant guardrails with distinct, documented errors.
4. Provider failover and health-aware routing.
5. An admin console that is read-only, so a stolen admin session cannot spend.
6. Run on one small server, with TLS, in Docker.

**Non-goals (stated, not forgotten)**

- Multi-region or active-active deployment.
- A real load balancer in front of several gateway copies.
- Distributed rate limiting or distributed budget counters.
- Key management from the console (keys come from seed files).
- Storing prompt or response bodies.
- A production-grade embedding model for the cache (an option exists, off by
  default; see `docs/CACHE_THRESHOLD_REPORT.md`).

## 3. Users

| User | Entry point | What they do |
| --- | --- | --- |
| Application caller | `POST /v1/chat/completions` with a virtual key | Sends prompts, reads answers |
| Chat user (`analyst`, `viewer`) | Chat client at `/chat/` | Signs in, chats, sees provider and cost per answer |
| Platform admin (`admin`, `manish`) | Ops console at `/` | Reads usage, logs, cache rate, provider health |
| Operator | Shell on the server | Starts the stack, reads logs, backs up the database |

## 4. System context

```mermaid
flowchart LR
    A[Application or script<br/>virtual key] -->|HTTPS| C[Caddy<br/>TLS + paths]
    U[Chat user<br/>browser] -->|HTTPS| C
    O[Admin<br/>browser] -->|HTTPS| C
    C -->|/api| G[Prism gateway<br/>Spring Boot]
    C -->|/chat/ and /| W[Static web apps<br/>Angular]
    W -->|JSON, JWT| G
    G -->|OpenAI format| P1[Mock alpha<br/>port 9001]
    G -->|OpenAI format| P2[Mock beta<br/>port 9002]
    G -->|Spring AI| P3[OpenRouter<br/>openrouter.ai]
    G --> D[(Database<br/>H2 file)]
```

The gateway is the only component that holds provider keys. The browser holds
a JWT only; the gateway maps the JWT to that user's virtual key on the server.

## 5. Components

| Component | Tech | Responsibility | Where |
| --- | --- | --- | --- |
| Gateway | Spring Boot 4.2, Java 27 | Data plane, admin plane, auth, guards, routing, cache, metering | `backend/` |
| Ops console | Angular 22 | Read-only dashboard: spend, logs, cache rate, provider health | `frontend/` (`prism-console`) |
| Chat client | Angular 22 | Chat UI, sends the user JWT, shows cost and provider | `frontend/projects/chat-client` |
| Mock providers | Python:3.12-slim | Deterministic answers, fault injection, slow mode | `scripts/mock_provider.py` |
| Caddy | Caddy 2 | TLS, path routing, gzip, one open port pair | `deploy/Caddyfile` |
| Database | H2 file, PostgreSQL by URL change | Keys, logs, usage, cache | named volume `prism-db` |

Path map behind Caddy: `/api/*` to the gateway, `/auth/*` and `/health` to the
gateway, `/chat/*` to the chat client, everything else to the console.

## 6. Deployment views

### 6.1 Local development

Five separate processes, no containers: two mock providers (9001, 9002), the
gateway (8090), the console dev server (4300) and the chat client dev server
(4400). CORS on the gateway allows only those two origin ports by default.

### 6.2 One VPS

`compose.yaml` starts four services: `gateway`, `mock-alpha`, `mock-beta`,
`web`. Only `web` publishes ports 80 and 443. The gateway, the mocks and the
database are reachable only on the internal Docker network. Three named
volumes keep state: `prism-db`, `caddy-data`, `caddy-config`.

```mermaid
flowchart TB
    I[Internet] -->|80, 443| WX[web: Caddy + Angular]
    WX -->|/api, /auth, /health| GW[gateway: 8090]
    GW --> MA[mock-alpha: 9001]
    GW --> MB[mock-beta: 9002]
    GW --> V[(prism-db volume)]
    WX --> V2[(caddy-data volume)]
```

Start: `sudo bash deploy/setup-vps.sh`. It writes `deploy/.env`, derives a free
`<ip-dashed>.sslip.io` name from the server's public IP, builds the images and
starts the stack. Send the code with `deploy/push-to-vps.sh user@host`.

## 7. Main flows

**Chat, normal.** Browser or service sends a key or a JWT. The gateway
authenticates, checks the model, the allowlist, the rate limit and the budget.
It then looks in the semantic cache. On a miss it calls the provider chain with
retries and failover, computes cost from the reported tokens, stores the answer
in the cache, writes the usage row and the log row, and returns the OpenAI body
with `x-prism-*` headers.

**Chat, streamed.** Same admission. The gateway opens the upstream stream, then
forwards each `data:` line and flushes at once. Failover is possible only before
the first line. A silent provider is cut by a per-line deadline. Usage comes
from the final chunk when the provider sends it.

**Sign-in.** `POST /auth/login` checks a PBKDF2 hash and returns a JWT (HS256,
8 hours by default). Five failures for one username and address in a minute
return 429. Admin routes check the `ADMIN` role on the server, not only in the
console.

**Operations.** The console reads `/admin/usage`, `/admin/logs`,
`/admin/cache/stats`, `/admin/providers/health`, `/admin/keys` and
`/admin/routing/eval` every 10 seconds.

## 8. Data at rest

Five tables: `virtual_key`, `app_user`, `request_log`, `usage_record`,
`cache_entry`. Prompts and answers are not logged, except the cached answer
body, which is needed to replay a cache hit. Keys and logs survive a restart.
Rate-limit and health windows are in memory and reset on restart.

## 9. Non-functional design

| Area | Decision | Consequence |
| --- | --- | --- |
| Security | Provider keys only on the server; PBKDF2 hashes; JWT HS256; admin role checked server-side; console read-only; bodies not logged | A stolen admin token can read data, not spend money |
| Availability | `restart: unless-stopped` on every service; DB on a named volume | A restart keeps usage and sessions |
| Performance | Virtual threads, one upstream call per request, cache hit avoids the call | A cache hit costs no provider money |
| Scalability | One gateway instance; in-memory rate limit, budget cache, health window | A second copy would double the allowed traffic. No replica count > 1 |
| Observability | Request log per request, including rejections; health endpoint; admin API | Problems are visible without reading prompts |
| Money safety | Admission reserves the input cost with one conditional update; settlement replaces the reservation with the real cost | A burst of in-flight requests can overshoot the budget by its own completion cost |

## 10. Assumptions and risks

**Assumptions**

- One gateway instance runs at a time.
- The database file is on a disk that survives the container.
- Provider token counts are available; when they are not, the fallback
  estimate is about four characters per token and is too low for reasoning
  models.
- The host has Docker and outbound access to the providers.

**Risks**

| Risk | Effect | Mitigation now |
| --- | --- | --- |
| Compose stack never ran on a real server (no server was provided) | First start may need small fixes | `deploy/verify.sh` exists to test the live stack in one run |
| H2 file database | No concurrent writers from two hosts, weaker backups | One instance only; back up the volume file |
| In-memory limits | Limits reset on restart; cannot scale out | Documented; a shared store is future work |
| Lexical cache matcher | Misses some paraphrases; can hit a near match | Threshold per key; keep `enabled: false` for keys where a wrong answer is costly |
| Private GitHub repository | A fresh server cannot clone it | Send the code with the push script or the deploy zip |

## 11. Open items

1. Run the stack on a VPS and run `deploy/verify.sh` against the public URL.
2. Add a backup job for the database volume.
3. Decide whether the cache stays lexical or moves to embeddings; the
   threshold report shows a 14% wrong-answer rate at 0.79 on 101 labelled
   pairs.
