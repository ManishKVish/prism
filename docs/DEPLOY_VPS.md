# Deploy Prism on one VPS

One server runs everything: the gateway, the two mock providers, the ops
console and the chat client. Caddy sits in front and is the only open port.
This is the setup for a capstone demo, not for paying customers.

## What you need

- A VPS with **at least 2 GB RAM** and 1 vCPU. The Maven build alone needs
  about 1 GB; 1 GB servers fail the build or swap hard.
- **Ubuntu 22.04 or 24.04**, Docker Engine and the Compose plugin.
- Ports **80** and **443** open in the firewall.
- Optional but recommended: a **domain name** with an A record at the VPS
  address. Without one the site is plain HTTP and Caddy cannot issue a free
  certificate.

Nothing here needs root after the first start. The setup script uses root only
for the first build, because the Docker socket belongs to root.

## Start

From a server that already holds the code:

```bash
sudo bash deploy/setup-vps.sh
```

From this laptop, when the server has nothing yet:

```bash
bash deploy/push-to-vps.sh user@server-address
```

That script packs the project, copies it over SSH to `~/prism` on the server,
installs Docker and python3 if they are missing, and runs `setup-vps.sh`.
It leaves `deploy/.env` and `data/local` on this laptop, so a later run does
not overwrite the server's settings, keys or passwords. The repository is
private, so a `git clone` on the server needs a token; the script avoids that.

A normal `git clone <your repository> prism && cd prism` also works when the
server can read the repository.

The script:

1. Makes `deploy/.env` with a random JWT secret.
2. Runs `scripts/make_demo_secrets.py` once. It **prints the account
   passwords**. Copy them now: only a hash is stored, so they cannot be read
   back.
3. Builds the images and starts four containers.
4. Prints the addresses.

To use a domain, put it in `deploy/.env` first and run the script again:

```ini
PRISM_SITE_ADDRESS=prism.example.com
```

### HTTPS with no domain

A certificate needs a name, not an IP. `sslip.io` is a public service that
points any name holding a dashed IP at that IP. Point it at this server with
this shape:

```ini
PRISM_SITE_ADDRESS=prism.chat.client.203-0-113-45.sslip.io
```

`setup-vps.sh` writes this for you from the public IP when the value is empty
or `:80`. The name must contain the dashed address: `prism.chat.client.sslip.io`
has no address in it, so it resolves to nothing and no certificate can be
issued.

Caddy then gets a Let's Encrypt certificate on its own. Open ports 80 and 443,
or the certificate challenge fails.

## Addresses you give people

| What | URL |
| --- | --- |
| Chat client | `https://<your-address>/chat/` |
| Ops console (ADMIN only) | `https://<your-address>/` |
| API endpoint | `https://<your-address>/api/v1/chat/completions` |

The API is the same OpenAI-compatible shape as before. The virtual key goes in
the `Authorization` header:

```bash
curl -s https://prism.example.com/api/v1/chat/completions \
  -H "Authorization: Bearer prism-sk-research-..." \
  -H "Content-Type: application/json" \
  -d '{"model":"fast","messages":[{"role":"user","content":"Say hi."}]}'
```

Sign in to the console with `admin` or `manish`. Sign in to the chat client
with `analyst` or `viewer`. Both need the passwords printed by the script.

## How the pieces fit

```
            :80 / :443
  browser ─────────────► web (Caddy)
                          ├── /       console, static files
                          ├── /chat/  chat client, static files
                          └── /api/*  gateway:8090  (prefix removed)
                                        ├── mock-alpha:9001
                                        └── mock-beta:9002
```

- The gateway, the mocks and the database are not published. They are only
  reachable inside the Docker network.
- Both web apps call `/api` on their own origin, so no CORS rule is needed and
  no browser preflight is sent. This is why `API_BASE=/api` in `deploy/.env`.
- The two apps read their addresses from `config.js` at load time. Change
  `API_BASE` or `CONSOLE_URL` in `deploy/.env` and restart the `web` container;
  no rebuild.
- The H2 database lives on the `prism-db` volume, so a restart keeps keys,
  usage and the request log.

## Why no Postgres and no load balancer

A VPS has a disk that survives a restart, so the file database is enough for
one instance. Postgres would be worth it with two instances or a second
server.

The rate limiter and the budget reservations are held in memory, so a second
instance would allow twice the traffic and would not share spend. One instance
is the correct shape here. Prism already does the gateway work: one endpoint,
key checks, limits, retries, failover and metering. A second gateway or a
separate load balancer on top of it adds a component and no capability.

## Check a running site

From the repository root, with the demo keys in place:

```bash
PRISM_ADMIN_PASSWORD='the password from setup' \
  bash deploy/verify.sh https://prism.chat.client.203-0-113-45.sslip.io
```

It checks the gateway health, both pages and their `config.js`, sign-in, that
failed sign-ins reach `429`, a chat answer, and that a burst of calls hits the
rate limiter. Add `--api-only` to skip the page checks. The chat checks read
the keys from `data/local/keys.env`.

## Optional: real model calls

Put a real key in `deploy/.env`:

```ini
OPENROUTER_API_KEY=sk-or-v1-...
PRISM_STRICT_MODEL_PROVIDERS=true
```

Then restart:

```bash
docker compose --env-file deploy/.env up -d
```

`cloud` and `cloud-smart` now reach OpenRouter and cost money. Every request is
metered per key, and each key has a monthly budget, so a leaked key is capped.
Set a spend limit on the provider account as well.

## Day-to-day commands

Run them from the repository root.

```bash
# status and logs
docker compose --env-file deploy/.env ps
docker compose --env-file deploy/.env logs -f gateway

# restart one service after a settings change
docker compose --env-file deploy/.env up -d web

# stop everything, keep the database
docker compose --env-file deploy/.env down

# stop and delete the database too (next start reseeds keys)
docker compose --env-file deploy/.env down -v
```

After a `git pull`, rebuild and restart:

```bash
docker compose --env-file deploy/.env up -d --build
```

## Backups

The only state that matters is the H2 volume:

```bash
docker compose --env-file deploy/.env exec gateway \
  java -cp /app/prism.jar -version >/dev/null  # no-op, keeps the shell honest
docker run --rm -v prism_prism-db:/db -v "$PWD":/backup alpine \
  tar czf /backup/prism-db-$(date +%F).tar.gz -C /db .
```

The gateway lock file makes a hot copy risky, so stop the gateway first for a
clean backup. Keys and passwords can be recreated instead: delete
`data/local/`, run `python3 scripts/make_demo_secrets.py --force`, then
`docker compose --env-file deploy/.env down -v && ... up -d`.

## Security notes

- Plain HTTP sends passwords and tokens in clear text. Use a domain and HTTPS
  before you invite people.
- The console is ADMIN-only, but the login page is public. Five failed
  sign-ins per user per minute are refused. That slows guessing; it does not
  stop a determined attack. For a public demo, keep the accounts you do not
  need disabled by deleting their rows or by not seeding them.
- The mock providers accept any bearer token and have an admin endpoint that
  injects failures. They are inside the Docker network and not published, so
  only the gateway can reach them. Do not publish ports 9001 or 9002.
- `deploy/.env` holds the JWT secret and the provider key. It is gitignored.
  Keep it that way.

## Limits of this setup

- One instance: the rate limiter, provider health and the budget lock do not
  share state with a second one.
- The mock providers answer with fixed text. They are there so `fast` and
  `smart` work without cost, not to give real answers.
- No automatic restart of a wedged JVM beyond Docker's restart policy, no
  metrics, no log rotation beyond Docker's default.
- These files have not been run on a VPS. They were written and checked for
  syntax only; see the note at the end of `README.md`.
