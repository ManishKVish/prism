#!/usr/bin/env bash
# End-to-end check of a running Prism deployment.
#
#   bash deploy/verify.sh https://prism.chat.client.1-2-3-4.sslip.io
#   bash deploy/verify.sh https://site.example.com --api-only
#
# It needs curl. The login check needs PRISM_ADMIN_PASSWORD, and the chat
# checks read the demo keys from data/local/keys.env when that file exists.
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

BASE="${1:-}"
MODE="${2:-}"
if [ -z "$BASE" ]; then
    echo "usage: bash deploy/verify.sh <base-url> [--api-only]"
    exit 2
fi
BASE="${BASE%/}"
API="${API_ROOT:-$BASE/api}"

pass=0
fail=0
ok() { echo "PASS  $1"; pass=$((pass + 1)); }
no() { echo "FAIL  $1"; fail=$((fail + 1)); }
code() { curl -s -o /dev/null -w '%{http_code}' --max-time 20 "$@"; }

echo "Checking $BASE"
echo

# 1. The gateway answers without a token.
if [ "$(code "$API/health")" = "200" ]; then
    ok "gateway health through the proxy"
else
    no "gateway health: $API/health did not return 200"
fi

# 2. Both web apps are served, with the runtime config next to them.
if [ "$MODE" != "--api-only" ]; then
    for path in "/" "/chat/"; do
        body="$(curl -s --max-time 20 "$BASE$path")"
        if printf '%s' "$body" | grep -q "<app-root"; then
            ok "page $path loads the app shell"
        else
            no "page $path did not return the app shell"
        fi
        if [ "$(code "$BASE${path}config.js")" = "200" ]; then
            ok "page $path has runtime config.js"
        else
            no "page $path has no config.js"
        fi
    done
fi

# 3. Sign-in. Passwords exist only as hashes, so the tester must supply one.
if [ -n "${PRISM_ADMIN_PASSWORD:-}" ]; then
    admin="${PRISM_ADMIN_USER:-admin}"
    token="$(curl -s --max-time 20 -H 'Content-Type: application/json' \
        -d "{\"username\":\"$admin\",\"password\":\"$PRISM_ADMIN_PASSWORD\"}" \
        "$API/auth/login" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')"
    if [ -n "$token" ]; then
        ok "sign-in for $admin"
        if [ "$(code -H "Authorization: Bearer $token" "$API/auth/me")" = "200" ]; then
            ok "token accepted by /auth/me"
        else
            no "token refused by /auth/me"
        fi
    else
        no "sign-in for $admin was refused"
    fi
else
    echo "SKIP  sign-in: set PRISM_ADMIN_PASSWORD to test the login"
fi

# 4. Too many failed sign-ins must be slowed down.
for i in $(seq 1 8); do
    last="$(code -H 'Content-Type: application/json' \
        -d '{"username":"nobody","password":"wrong"}' "$API/auth/login")"
done
if [ "$last" = "429" ]; then
    ok "failed logins hit 429"
else
    no "failed logins returned $last, not 429"
fi

# 5. A chat answer through a real virtual key.
if [ -f data/local/keys.env ]; then
    # shellcheck disable=SC1091
    . data/local/keys.env
fi
key="${PRISM_KEY_SEARCH:-${PRISM_KEY_FREE_TIER:-}}"
if [ -n "$key" ]; then
    body="$(curl -s --max-time 40 -H "Authorization: Bearer $key" \
        -H 'Content-Type: application/json' \
        -d '{"model":"fast","messages":[{"role":"user","content":"ping"}]}' \
        "$API/v1/chat/completions")"
    if printf '%s' "$body" | grep -q '"choices"'; then
        ok "chat answer with a virtual key"
    else
        no "chat answer failed: $(printf '%s' "$body" | head -c 160)"
    fi
else
    echo "SKIP  chat: no key in data/local/keys.env and no PRISM_KEY_SEARCH"
fi

# 6. The rate limiter must stop a burst.
free="${PRISM_KEY_FREE_TIER:-}"
if [ -n "$free" ]; then
    hit=0
    for i in $(seq 1 14); do
        c="$(code -H "Authorization: Bearer $free" -H 'Content-Type: application/json' \
            -d '{"model":"fast","messages":[{"role":"user","content":"burst"}]}' \
            "$API/v1/chat/completions")"
        if [ "$c" = "429" ]; then hit=$((hit + 1)); fi
    done
    if [ "$hit" -gt 0 ]; then
        ok "rate limiter returned 429 on $hit of 14 burst calls"
    else
        no "rate limiter never returned 429 on a burst"
    fi
else
    echo "SKIP  rate limit: no free-tier key found"
fi

echo
echo "$pass passed, $fail failed"
[ "$fail" -eq 0 ] || exit 1
