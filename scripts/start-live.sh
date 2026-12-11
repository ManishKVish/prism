#!/usr/bin/env bash
# Start the Prism gateway on 8090 with a live OpenRouter key.
#
# Why this script exists: without OPENROUTER_API_KEY the gateway starts fine
# and silently drops the openrouter provider, then every `cloud` request fails
# with 403 model_not_allowed. This script refuses to start in that state, waits
# for health, checks the provider list in the log, and (by default) sends one
# real `cloud` request so a broken demo shows up here, not in front of people.
#
# Usage:
#   scripts/start-live.sh              start, check, one real cloud request
#   scripts/start-live.sh --no-probe   start and check, skip the paid request
#
# The key comes from the environment, or from backend/.env.local:
#   OPENROUTER_API_KEY=sk-or-v1-...
# Put that file in place first: it is gitignored.
set -uo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
BACKEND="$ROOT/backend"
JAR="$BACKEND/target/prism-gateway-0.1.0.jar"
ENV_FILE="$BACKEND/.env.local"
PORT=8090
PROBE=1
# The probe needs a key from the local seed, never one from the repository.
PROBE_KEY=${PRISM_PROBE_KEY:-}
KEYS_ENV="$ROOT/data/local/keys.env"
if [ -z "$PROBE_KEY" ] && [ -f "$KEYS_ENV" ]; then
  key_line=$(grep -E '^PRISM_KEY_RESEARCH=' "$KEYS_ENV" | tail -1 | tr -d '\r')
  PROBE_KEY=${key_line#*=}
fi
LOG=${PRISM_LOG:-${TMPDIR:-/tmp}/prism-gateway-live.log}

for arg in "$@"; do
  case "$arg" in
    --no-probe) PROBE=0 ;;
    -h|--help) sed -n '2,19p' "$0"; exit 0 ;;
    *) echo "Unknown option: $arg (try --help)" >&2; exit 2 ;;
  esac
done

fail() {
  echo "" >&2
  echo "STOPPED: $*" >&2
  exit 1
}

# ---- 1. key ---------------------------------------------------------------
KEY=${OPENROUTER_API_KEY:-}
if [ -z "$KEY" ] && [ -f "$ENV_FILE" ]; then
  line=$(grep -E '^[[:space:]]*(export[[:space:]]+)?OPENROUTER_API_KEY=' "$ENV_FILE" | tail -1 | tr -d '\r')
  line=${line#*=}
  line=$(printf '%s' "$line" | sed -E 's/^[[:space:]]+//; s/[[:space:]]+$//')
  case "$line" in
    \"*\") line=${line#\"}; line=${line%\"} ;;
    \'*\') line=${line#\'}; line=${line%\'} ;;
  esac
  KEY=$line
fi
[ -n "$KEY" ] || fail "No OPENROUTER_API_KEY. Add it to $ENV_FILE (copy .env.local.example) or export it. Without a key the gateway drops openrouter and cloud fails."

case "$KEY" in
  sk-or-*) ;;
  *) fail "OPENROUTER_API_KEY does not start with sk-or-. Check the value in $ENV_FILE." ;;
esac

# ---- 2. build and port ----------------------------------------------------
[ -f "$JAR" ] || fail "No jar at $JAR. Build it once: cd backend && mvn -q package -DskipTests"

if curl -sf -o /dev/null --max-time 2 "http://127.0.0.1:$PORT/health"; then
  pid=$(netstat -ano 2>/dev/null | grep -E "TCP.*:$PORT .*LISTENING" | awk '{print $NF}' | head -1)
  fail "Port $PORT already has a gateway (pid ${pid:-unknown}). Stop it first: taskkill //PID ${pid:-<pid>} //F  (or kill ${pid:-<pid>} on Unix)."
fi

# ---- 3. java --------------------------------------------------------------
# The jar needs JDK 27 (class file 71). JAVA_HOME and PATH often hold an older
# JDK, and then the gateway dies with UnsupportedClassVersionError, so pick a
# java that can actually run the jar instead of trusting the first one found.
MIN_JAVA=27

java_major() {
  "$1" -version 2>&1 | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p' | head -1
}

JAVA=""
seen=""
candidates=()
[ -n "${JAVA_HOME:-}" ] && candidates+=("$JAVA_HOME/bin/java" "$JAVA_HOME/bin/java.exe")
candidates+=("$(command -v java 2>/dev/null)")
for d in "$HOME"/.tools/jdk-*; do
  [ -d "$d" ] && candidates+=("$d/bin/java" "$d/bin/java.exe")
done
for c in "${candidates[@]}"; do
  [ -n "$c" ] || continue
  major=$(java_major "$c" 2>/dev/null)
  [ -n "$major" ] || continue
  seen="$seen $major"
  if [ "$major" -ge "$MIN_JAVA" ] && [ -z "$JAVA" ]; then JAVA="$c"; fi
done
if [ -z "$JAVA" ]; then
  fail "No JDK $MIN_JAVA found; found java:$seen. Install JDK 27 or set JAVA_HOME to it. JAVA_HOME is currently ${JAVA_HOME:-unset}."
fi

# ---- 4. start -------------------------------------------------------------
mkdir -p "$(dirname "$LOG")"
: > "$LOG"
cd "$BACKEND" || fail "No backend folder at $BACKEND"
OPENROUTER_API_KEY="$KEY" SERVER_PORT="$PORT" nohup "$JAVA" -jar "$JAR" > "$LOG" 2>&1 &
PID=$!

ready=0
for _ in $(seq 1 60); do
  if ! kill -0 "$PID" 2>/dev/null; then
    echo "--- last log lines ---" >&2
    tail -n 15 "$LOG" >&2
    fail "The gateway exited during start. Log: $LOG"
  fi
  if curl -sf -o /dev/null --max-time 2 "http://127.0.0.1:$PORT/health"; then ready=1; break; fi
  sleep 1
done
[ "$ready" = "1" ] || { tail -n 15 "$LOG" >&2; fail "No /health answer on $PORT after 60 s. Log: $LOG"; }

# ---- 5. provider check (free) --------------------------------------------
adapters=$(grep 'Provider adapters ready' "$LOG" | tail -1)
case "$adapters" in
  *openrouter*) ;;
  *) fail "The gateway started without openrouter: ${adapters:-no adapter line in the log}. Log: $LOG" ;;
esac
if grep -q 'Provider openrouter is not registered' "$LOG"; then
  fail "The gateway rejected the OpenRouter key at start (see $LOG). Create a new key at https://openrouter.ai/settings/keys."
fi

# On Git Bash for Windows $! is the launcher, not the JVM, so report the PID
# that actually holds the port. The stop hint must work.
LISTEN_PID=$(netstat -ano 2>/dev/null | grep -E "TCP.*:$PORT .*LISTENING" | awk '{print $NF}' | head -1)
LISTEN_PID=${LISTEN_PID:-$PID}
# The gateway's own model check runs just after the port opens. Wait for it so
# a refusal cannot be hidden behind a stale log line.
model_check=0
for _ in $(seq 1 20); do
  if grep -q 'Refusing to start' "$LOG"; then
    grep -A6 'Refusing to start' "$LOG" >&2
    fail "The gateway refused to start: a stored key allows a model with no registered provider (above)."
  fi
  if grep -q 'Model check passed' "$LOG"; then model_check=1; break; fi
  sleep 1
done
[ "$model_check" = "1" ] || echo "WARN: no 'Model check passed' line after 20 s. Check $LOG." >&2

echo "Gateway up on http://127.0.0.1:$PORT (pid $LISTEN_PID), java $(java_major "$JAVA")."
echo "Key loaded from $([ -n "${OPENROUTER_API_KEY:-}" ] && echo environment || echo "$ENV_FILE"), ends ...${KEY: -4}."
providers=$(printf '%s' "$adapters" | sed -E 's/.*Provider adapters ready: //')
echo "Providers: ${providers:-unknown}"
echo "Log: $LOG"

# ---- 6. real cloud request (paid, about $0.0001) --------------------------
if [ "$PROBE" = "1" ] && [ -z "$PROBE_KEY" ]; then
  echo "Probe skipped: no research key. Run scripts/make_demo_secrets.py, or set PRISM_PROBE_KEY in $ENV_FILE." >&2
  PROBE=0
fi

if [ "$PROBE" = "1" ]; then
  hdr=$(mktemp); body=$(mktemp)
  code=$(curl -s -m 90 -D "$hdr" -o "$body" -w '%{http_code}' \
    -H "Authorization: Bearer $PROBE_KEY" \
    -H 'Content-Type: application/json' \
    -d '{"model":"cloud","messages":[{"role":"user","content":"ping"}],"max_tokens":16}' \
    "http://127.0.0.1:$PORT/v1/chat/completions")
  provider=$(grep -i '^x-prism-provider:' "$hdr" | tr -d '\r' | cut -d' ' -f2-)
  cost=$(grep -i '^x-prism-cost-usd:' "$hdr" | tr -d '\r' | cut -d' ' -f2-)
  case "$code" in
    200)
      echo "cloud works: 200, provider ${provider:-?}, cost ${cost:-?}."
      ;;
    403)
      echo "--- response ---" >&2; cat "$body" >&2; echo >&2
      fail "cloud was refused. Probe key $PROBE_KEY is not allowed this model, or the database is old. Delete backend/prism-db.mv.db and start again to reseed."
      ;;
    502|503)
      echo "--- response ---" >&2; cat "$body" >&2; echo >&2
      fail "The upstream failed. Check the OpenRouter key credit and the log."
      ;;
    *)
      echo "--- response ---" >&2; cat "$body" >&2; echo >&2
      fail "The cloud probe returned HTTP $code."
      ;;
  esac
  rm -f "$hdr" "$body"
else
  echo "Probe skipped (--no-probe). OpenRouter was not contacted."
fi

echo ""
echo "Console: http://127.0.0.1:4300   Chat: http://127.0.0.1:4400"
echo "Stop the gateway: taskkill //PID $LISTEN_PID //F   (Unix: kill $LISTEN_PID)"
