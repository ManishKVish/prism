# How to explain and demo Prism

For a 10-minute talk to a colleague, a manager or an interviewer.
Two parts: the project map first, then one small live demo on the chat client.

Read this once before you speak. Do not read it out loud word by word; it is a
guide, not a script.

## 0. Before you start (5 minutes)

```bash
# 1. Mock providers, two terminals
python scripts/mock_provider.py --port 9001 --name alpha
python scripts/mock_provider.py --port 9002 --name beta

# 2. Gateway, terminal 3
cd backend
mvn -q package -DskipTests
SERVER_PORT=8090 java -jar target/prism-gateway-0.1.0.jar

# 3. Chat client, terminal 4
cd frontend
unset PORT
npx ng serve chat-client        # http://127.0.0.1:4400
```

Check `http://127.0.0.1:8090/health` returns `{"status":"ok",...}` before people
arrive.

Demo account: **viewer** (a normal user on the free-tier plan). Use the password
from `data/local/generated-credentials.txt`. That plan allows `fast` only and
10 requests per minute, so keep the demo small.

Open `http://127.0.0.1:4400` in the browser. Close other tabs that use the same
account, so the numbers you show are easy to explain.

## 1. Part one: the project map (about 3 minutes)

Say this first, in one breath:

> "This is Prism. It is one gateway between our apps and AI model providers.
> The app calls Prism with one key. Prism picks the model, keeps the provider
> key secret, limits how much each team can spend, remembers repeated answers,
> and records the cost of every request."

Then show the folder tree. Point at each folder and say one line.

```text
prism/
  backend/        the gateway: Java + Spring Boot
  frontend/       two web apps: ops console and chat client
  data/           price list, tenants, users, routing test cases
  scripts/        mock providers, smoke test, load test, drill
  deploy/         Docker, Caddy, server scripts, zip packager
  docs/           design and run documents
```

### Backend — `backend/`

> "The backend is the product. Everything else is a client of it."

| Folder | One line to say |
| --- | --- |
| `api/` | "The doors: chat, sign-in, admin reports, health." |
| `core/` | "The brain: the request order, routing, rate limit, budget, cache, health." |
| `provider/` | "The adapters that talk to model providers in OpenAI format." |
| `domain/` | "The five database tables as Java classes." |
| `security/` | "Keys, passwords, tokens, login limit." |
| `config/`, `seed/`, `startup/` | "Settings, first-run data, and the boot check." |

One sentence on the order, because this is the design:

> "A request passes fixed gates in this order: key, model, allowlist, rate
> limit, budget, cache, then the provider. Every rejection is written to the
> log, so the log explains itself."

Point at two files if you have a screen:

- `backend/src/main/java/com/prism/gateway/core/GatewayService.java` — "this
  one class runs the gates."
- `backend/src/main/java/com/prism/gateway/core/RateLimiter.java` — "60-second
  window per key, one locked decision, so a burst cannot pass twice."

### Frontend — `frontend/`

> "One Angular workspace, two apps. They share nothing except the gateway."

| Path | App | Who uses it | Port |
| --- | --- | --- | --- |
| `frontend/src/app/` | Ops console (`prism-console`) | Admin only | 4300 |
| `frontend/projects/chat-client/` | Chat client | Normal users | 4400 |

Inside the console: `login/`, `dashboard/`, `no-access/`, `auth/` (guard,
interceptor, service), `prism-api.ts` (the one HTTP client), `config.ts` (the
gateway address).

Inside the chat client: one screen, `app.ts`, `app.html`, `app.css`,
`config.ts`. That is the whole app.

Two facts worth saying out loud here:

> "The browser never holds a provider key. The chat client sends the user's
> login token, and the gateway looks up that user's key on the server."

> "The console is read-only. A stolen admin session can read numbers but cannot
> spend money."

### Data — `data/`

> "The price list, the tenants and their limits, the users, and the routing test
> cases are data files, not code. Change a limit without a rebuild."

Mention that `data/seed_keys.json` in git holds no working keys; the real ones
are generated into `data/local/`, which is ignored.

## 2. Part two: the demo (about 4 minutes)

Four steps. Each step has a purpose, so the audience sees why, not just what.

### Step 1 — Sign in and show the plan (30 s)

Action: open `http://127.0.0.1:4400`, sign in as `viewer`.

Say:

> "This user is on the free plan. The model list is not the full list; it is
> what this user's key allows. The browser cannot ask for a model that is not
> on the list."

Point at the model box: only `fast (mock)`.

### Step 2 — One question, read the six chips (60 s)

Action: keep model `fast`, type this prompt, press **Send**:

```
What is a message queue?
```

Say, while it answers:

> "The prompt goes to Prism with the login token, not with a provider key."

Then read the chips under **Answer**, left to right:

| Chip | Say this |
| --- | --- |
| provider `alpha/alpha-small` | "Prism chose the provider. The app did not." |
| cache `miss` | "New question, so it went upstream." |
| fallback `false` | "The first provider answered; no failover needed." |
| cost `0.0000…` | "This is the price from our price table, not a guess." |
| tokens | "Counted by the provider, then priced." |
| wall `… ms` | "Wall-clock time the user waited." |

Important, say it before they ask:

> "The reply text is a fixed test reply from a mock provider. The words are
> fake; the numbers, the routing and the cost are real. A banner says so."

### Step 3 — Send the same prompt again (60 s)

Action: press **Send** again with the same text. Do not change a letter.

Say:

> "Same question, same user, same model."

Then point at two chips:

- cache `hit`
- cost `0`

> "Prism found this answer in its cache for this key. No provider call, no
> money. The cache is scoped per key, so one team can never read another
> team's answer."

If the wall time drops, point at it: "That is the saving."

### Step 4 — Sign in as `analyst` and show the plan change (60 s)

Action: **Sign out**, sign in as `analyst`.

Say:

> "Same app, different account, different plan."

Point at the model box: now `fast`, `smart`, `auto`, `cloud`, `cloud-smart`.

Then send with model `auto`:

```
Design a rate limiter for a public API and explain the trade-offs.
```

Say:

> "With `auto`, Prism read the prompt, scored it as complex, and picked the
> `smart` tier. The reason is stored with the request, so we can audit the
> decision later."

Expected: an answer from the `smart` chain (`beta-large` if alpha-large is
down). Do not promise a specific provider; read it from the chip.

If the audience asks for `cloud`: say it needs a real OpenRouter key and the
internet, so it is skipped in this demo. Without the key it returns
`502 upstream_error`.

### Optional finish — prove it from the server side (60 s)

Action: open the ops console at `http://127.0.0.1:4300`, sign in as `admin`.

Say: "Everything the chat client just showed is also stored."

Show:
- spend per key with the budget bar;
- the last 40 requests: provider, status, tokens, cost, cache, fallback,
  latency;
- 24-hour cache hit rate;
- provider health and its window.

Then close:

> "One call from the app. One row in the log. One number in the bill. That is
> the product."

## 3. If you have five extra minutes

**Failover.** In the console, or with curl:

```bash
curl -s -X POST http://127.0.0.1:8090/admin/providers/alpha/inject \
  -H "Authorization: Bearer $ADMIN_JWT" -H "Content-Type: application/json" \
  -d '{"mode":"down"}'
```

Then send a new `fast` prompt in the chat client. Expect the provider chip to
start with `beta/`, and fallback `true`. Restore:

```bash
curl -s -X POST http://127.0.0.1:8090/admin/providers/alpha/inject \
  -H "Authorization: Bearer $ADMIN_JWT" -H "Content-Type: application/json" \
  -d '{"mode":"ok"}'
```

**Rate limit.** Send more than 10 new prompts in one minute as `viewer`. The
11th returns `429 Rate limit exceeded (requests_per_minute)`.

**Budget.** Sign in as a key with the tiny budget, or run
`scripts/drill.py`. The first request passes, the second returns `402`.

Do not do all three. One extra is enough.

## 4. Answers to likely questions

| Question | Answer |
| --- | --- |
| Is that a real model? | "No. The demo providers are mocks. The same code path ran against OpenRouter with a real key on 11 December; that cost matched OpenRouter's bill to the cent." |
| Can it handle many users? | "One instance handles a normal team load. The rate limit, budget and health state are in memory, so one instance only. Scaling out needs a shared store first." |
| What if a provider is down? | "Prism retries, then moves down the chain. If a provider is slow or failing, health routing skips it for the window. Failover only happens before the first streamed word." |
| Where are the provider keys? | "On the server only, in the environment. Never in the browser, never in the log." |
| What does a cache hit cost? | "Zero. The cost chip shows 0, and the usage row records a cache hit with zero cost." |
| How do you know the cost is right? | "The price table times the tokens the provider reports. Verified against OpenRouter's own bill. When a provider sends no usage, Prism estimates from text length, and that is an estimate." |
| Where is this deployed? | "The Docker stack is ready, but it has not run on a server yet. No server was available. `deploy/verify.sh` checks a live site in one run." |

## 5. Claims to avoid

- "It is production ready." It is a capstone project with one instance and no
  load test at scale. Say what it does, and say the limits.
- "The cache understands meaning." It matches words with a local matcher. A
  real embedding option exists and is off by default, because its threshold
  served a wrong answer in 14% of 101 test pairs.
- "It is live on a URL." It is not. Say "it runs locally, and the server
  package is ready".
- Do not read folder names without saying what the folder does. Each name gets
  one plain sentence.
