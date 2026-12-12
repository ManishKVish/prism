#!/bin/sh
# Writes the runtime settings of both apps from the environment, then starts
# Caddy. Run the container again to change them; no image rebuild is needed.
set -eu

API_BASE="${API_BASE:-/api}"
CONSOLE_URL="${CONSOLE_URL:-/}"
CHAT_URL="${CHAT_URL:-/chat/}"

printf 'window.__PRISM__ = { apiBase: "%s", chatUrl: "%s" };\n' \
	"$API_BASE" "$CHAT_URL" > /srv/console/config.js
printf 'window.__PRISM__ = { apiBase: "%s", consoleUrl: "%s" };\n' \
	"$API_BASE" "$CONSOLE_URL" > /srv/chat/config.js

echo "console: apiBase=$API_BASE chatUrl=$CHAT_URL"
echo "chat:    apiBase=$API_BASE consoleUrl=$CONSOLE_URL"

exec caddy run --config /etc/caddy/Caddyfile --adapter caddyfile
