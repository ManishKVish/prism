# Prism architecture

Angular ops console + Spring Boot gateway + OpenRouter upstream + PostgreSQL/pgvector.

```mermaid
flowchart TB
    subgraph Clients
        C1[Client SDK / curl]
        C2[scripts/smoke_test.py<br/>scripts/load_test.py]
    end

    subgraph Angular["Angular Ops Console (port 4200)"]
        A1[Usage by key]
        A2[Recent requests]
        A3[Cache hit rate]
    end

    subgraph Gateway["Spring Boot gateway (Java 27, port 8080)"]
        G1[Filter chain<br/>virtual key auth]
        G2[Guards<br/>allowlist / RPM / monthly budget]
        G3[Router<br/>fast | smart | auto]
        G31[Auto classifier<br/>difficulty score]
        G4[Semantic cache<br/>per-key scoped]
        G5[Provider adapter<br/>timeout + retry + failover]
        G6[Metering<br/>tokens, cost, request log]
        G7[Admin API<br/>/admin/usage, /admin/logs]
    end

    subgraph Upstream["Providers behind adapters"]
        P1[OpenRouter via Spring AI<br/>openai/gpt-5-mini<br/>openai/gpt-4.1-nano]
        P2[Mock provider B<br/>failover + fault injection]
    end

    subgraph Store["PostgreSQL + pgvector"]
        S1[(virtual_keys)]
        S2[(price_table)]
        S3[(request_log / usage)]
        S4[(cache_entry + embedding)]
    end

    C1 -->|POST /v1/chat/completions| G1
    C2 --> G1
    G1 --> G2 --> G3
    G3 --> G31
    G3 --> G4
    G4 -->|miss| G5
    G4 -->|hit| G6
    G5 -->|primary| P1
    G5 -.->|failover| P2
    P1 -->|SSE tokens| G6
    P2 -->|SSE tokens| G6
    G6 -->|headers + data: [DONE]| C1
    G6 --> S3
    G4 --> S4
    G1 --> S1
    G5 --> S2
    A1 --> G7
    A2 --> G7
    A3 --> G7
    G7 -->|JWT, role ADMIN| A1
    G7 --> S3
```

## Request path

1. `G1` reads the `Authorization: Bearer pk-...` virtual key and resolves it in `virtual_keys`.
2. `G2` rejects with a distinct error: unknown key, model not allowed, rate limited, budget exhausted.
3. `G3` resolves `fast`/`smart` to an ordered provider chain. `auto` runs `G31` first.
   The `cloud` and `cloud-smart` aliases resolve to the real OpenRouter provider,
   which is only registered when `OPENROUTER_API_KEY` is set.
4. `G4` looks up the nearest cached embedding for this key only. Hit means no upstream call.
5. `G5` skips providers that are degraded in the health window (at least 5 samples, 60 s window): either the error rate reaches `degradation.error_rate_threshold` or the p95 latency of successful calls reaches `degradation.p95_latency_ms`. It then streams from the first provider it kept. On timeout, 429 or 5xx it retries with backoff, then fails over.
6. `G6` writes usage, cost and the request log, and sets `x-prism-provider`, `x-prism-cache`, `x-prism-fallback`, `x-prism-cost-usd`.

## Versions (checked December 2026)

| Part | Version |
| --- | --- |
| JDK | 27 (GA; not LTS — 25 is the LTS line) |
| Spring Boot | 4.2 (supports Java 17–27) |
| Spring AI | 2.1.x (pairs with Spring Boot 4.2.x) |
| Angular | current stable |
| Database | PostgreSQL with pgvector |

## Notes

- Streaming is pass-through SSE. The cost header is only final when the stream ends.
- The Spring AI stream bridge keeps its own deadline for each line. Reactor's `timeout` does not fire while the HTTP body read blocks, so a provider that goes quiet is reported as a 504 after the deadline instead of holding the reader forever. Disposal runs on a virtual thread, so closing a stuck stream does not block the request thread.
- Sign-in is a JWT (HS256, 8 h by default). Every admin route needs a token with
  role `ADMIN`; a USER gets 403. The gateway holds no default admin token or JWT
  secret: `PRISM_ADMIN_TOKEN` turns on the `x-admin-token` path for scripts, and
  `PRISM_JWT_SECRET` signs tokens (an unset secret becomes a random per-run
  value, so a restart ends every session).
- Five failed sign-ins for one username and client address in a minute return
  429 `rate_limit_exceeded`, in memory.
- The chat client sends the user's JWT to the data plane. The gateway maps the
  user to a virtual key on the server, so no key is stored in the browser.
- The console is read-only.
- Cache entries are keyed by tenant scope + embedding; similarity threshold and TTL are config.
- Rate limit and budget checks are one atomic step per request so concurrent load cannot over-admit.
- Provider health is a sliding window of timestamped events, in memory. Routing reads it before a call. When every candidate is degraded the full chain is still tried.
