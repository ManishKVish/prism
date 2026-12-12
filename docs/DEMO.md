# Prism demo checklist

Five minutes, in order. Steps 1 and 2 are the ones that break a demo.

## Once, before the demo

1. **Credentials.** `python scripts/make_demo_secrets.py`. It writes
   `data/local/` (gitignored) with generated passwords and keys, prints them
   once, and writes `data/local/keys.env` for the scripts. Nothing secret is in
   the repository. Keep the printed passwords; they are stored only as a hash.
   If you have an older `backend/prism-db.mv.db`, delete it so the new values
   seed.
2. **Key.** Put your OpenRouter key in `backend/.env.local`:
   `OPENROUTER_API_KEY=sk-or-v1-...` (copy `backend/.env.local.example`).
   The file is gitignored. Check the key at
   `https://openrouter.ai/settings/keys`.
3. **Build.** `cd backend && mvn -q package -DskipTests`.
4. **Database.** A database with `cloud` in the research key's allowlist. The
   seed makes one on first start. An older `backend/prism-db.mv.db` may refuse
   `cloud` with 403 `model_not_allowed`; delete it and start again, or the
   probe at the end of `scripts/start-live.sh` will tell you.

## Start

```bash
# 1. Mocks, only if you will show fast, smart or auto
python scripts/mock_provider.py --port 9001 --name alpha
python scripts/mock_provider.py --port 9002 --name beta

# 2. Gateway: checks the key, health, provider list, then one real cloud call
scripts/start-live.sh

# 3. Console on 4300, chat client on 4400
cd frontend && PORT= npm start
npx ng serve chat-client
```

Expected last lines of `scripts/start-live.sh`:

```
Gateway up on http://127.0.0.1:8090 (pid ...), java 27.
Providers: [alpha, beta, openrouter]
cloud works: 200, provider openrouter/openai/gpt-5-mini, cost 0.0000...
```

If you see `STOPPED:` the gateway is not usable, and the message says why. Do
not demo yet.

## Show

1. **Chat** (`http://127.0.0.1:4400`): sign in `manish` with the password the
   generator printed. Pick `cloud`. Ask a question. Under the answer you should see
   `provider openrouter/openai/gpt-5-mini`, a cost, tokens and wall time.
   The model list marks `fast`, `smart` and `auto` with `(mock)`. Those aliases
   answer with fixed test text, so the chat client shows an amber
   "Mock provider" note above the answer. `cloud` and `cloud-smart` do not.
   An answer with no text is never cached, so a repeat cannot get an empty reply.
2. **Same prompt again** with `cloud`: `cache hit`, and cost 0. This shows the
   cache. The match compares words, so an exact repeat hits and a reworded
   question usually misses.

   Optional: start the gateway with `PRISM_CACHE_EMBEDDING_ENABLED=true` and it
   matches by meaning instead. `capital of India` then also hits a saved
   `India's capital`. The first request pays about 0.9 s for one embedding call
   (~$0.0000002); repeats are free. If the key is missing or the call fails, the
   word matcher answers instead and the request still works.
3. **Console** (`http://127.0.0.1:4300`): sign in as `manish`. The dashboard
   shows the requests and totals. The request log shows the chat rows.
4. **Provider health** on the console: `openrouter` is `healthy`.
5. **Optional, mocks:** switch the chat to `fast`. The answer comes from
   `alpha/alpha-small` in about 30 ms and costs much less. Say that `fast` and
   `smart` are local mocks, not real models.

## If a step fails

| What you see | Cause | Fix |
| --- | --- | --- |
| `STOPPED: No OPENROUTER_API_KEY` | key missing | put it in `backend/.env.local` |
| `STOPPED: Port 8090 already has a gateway` | old process | `taskkill //PID <pid> //F` |
| `STOPPED: ... without openrouter` | key empty or rejected | new key in `.env.local` |
| `STOPPED: The gateway refused to start` | a stored key allows `cloud` and no key is set | put the key in `backend/.env.local`; `PRISM_STRICT_MODEL_PROVIDERS=false` starts with the mocks only |
| `403 model_not_allowed` from the probe | old database | delete `backend/prism-db.mv.db`, start again |
| `502` from the probe | upstream or credit | check the key and its limit on OpenRouter |
| Chat says `Cannot reach the gateway` | gateway stopped | run `scripts/start-live.sh` |
| Sign-in says `Invalid username or password` | the store was seeded before the generator ran, or the password is from another run | delete `backend/prism-db.mv.db`, run the generator with `--force`, start again |
| `UnsupportedClassVersionError` in the log | `JAVA_HOME` or `PATH` holds an old JDK | the script picks a JDK 27 when it can find one; if it stops with `No JDK 27 found`, install JDK 27 and point `JAVA_HOME` at it |

## Cost

One live `cloud` answer costs about `$0.0012`; the probe costs about
`$0.0001`. The demo above stays under one cent. `fast`, `smart` and `auto`
cost nothing because they hit the local mocks.

## Stop

`Ctrl+C` in each terminal, or, for the gateway, use the PID that
`scripts/start-live.sh` printed:

```bash
taskkill //PID <pid> //F     # Windows
kill <pid>                   # macOS, Linux
```
