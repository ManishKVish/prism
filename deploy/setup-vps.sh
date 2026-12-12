#!/usr/bin/env bash
# First start on a VPS, from a clone of this repository.
#
#   sudo bash deploy/setup-vps.sh          # needs root only for the first run,
#                                          # to reach Docker's socket
#
# It makes deploy/.env with a random JWT secret, generates the demo keys and
# passwords once, then builds and starts everything.
set -euo pipefail

cd "$(dirname "$0")/.."

if ! command -v docker >/dev/null 2>&1; then
    echo "Docker is not installed. Install it, then run this script again:"
    echo "  curl -fsSL https://get.docker.com | sh"
    exit 1
fi

if ! docker compose version >/dev/null 2>&1; then
    echo "The Docker Compose plugin is missing. Install it, then run again:"
    echo "  apt-get update && apt-get install -y docker-compose-plugin"
    exit 1
fi

if ! command -v python3 >/dev/null 2>&1; then
    echo "python3 is needed once, to generate the demo keys:"
    echo "  apt-get update && apt-get install -y python3"
    exit 1
fi

# 1. Settings file, with a fixed secret so restarts keep sessions.
if [ ! -f deploy/.env ]; then
    cp deploy/.env.example deploy/.env
    secret="$(python3 -c 'import secrets; print(secrets.token_hex(32))')"
    sed -i "s|^PRISM_JWT_SECRET=.*|PRISM_JWT_SECRET=${secret}|" deploy/.env
    echo "Wrote deploy/.env with a new JWT secret."
fi

# 1b. Name for HTTPS. A certificate needs a name, not an IP. sslip.io gives a
#     free name that points at this server, so HTTPS works with no purchase. It
#     only works when the name holds the address in dashed form, so the prefix
#     goes in front of it.
site="$(grep -E '^PRISM_SITE_ADDRESS=' deploy/.env | cut -d= -f2- || true)"
case "$site" in
    "" | :80)
        ip="$(curl -fsS --max-time 10 https://api.ipify.org 2>/dev/null || true)"
        if [ -n "$ip" ]; then
            dashed="$(printf '%s' "$ip" | tr '.' '-')"
            name="prism.chat.client.${dashed}.sslip.io"
            sed -i "s|^PRISM_SITE_ADDRESS=.*|PRISM_SITE_ADDRESS=${name}|" deploy/.env
            echo "Site name: ${name} (sslip.io points it at ${ip})."
            echo "  Open ports 80 and 443, or the certificate cannot be issued."
        else
            echo "Could not read the public IP, so the site stays on plain HTTP."
            echo "Set PRISM_SITE_ADDRESS in deploy/.env and run this script again."
        fi
        ;;
esac

# 2. Demo credentials. The passwords are printed below once and only as hashes
#    are stored, so copy them somewhere safe now.
if [ ! -f data/local/seed_keys.json ]; then
    echo
    echo "Generating demo keys and passwords (shown once):"
    python3 scripts/make_demo_secrets.py
    echo
else
    echo "data/local already holds credentials; leaving them as they are."
fi

# 3. Build and start.
echo
echo "Building images. The first build downloads Maven and npm packages and"
echo "takes several minutes on a small VPS."
docker compose --env-file deploy/.env up -d --build

# 4. Report.
address="$(grep -E '^PRISM_SITE_ADDRESS=' deploy/.env | cut -d= -f2-)"
case "$address" in
    "" | :80) base="http://$(hostname -I | awk '{print $1}')" ;;
    *) base="https://${address}" ;;
esac


echo
echo "Started. Give people these addresses:"
echo "  chat client   ${base}/chat/"
echo "  ops console   ${base}/"
echo "  API           ${base}/api/v1/chat/completions"
echo
echo "Check the gateway log with:"
echo "  docker compose --env-file deploy/.env logs -f gateway"
echo
if [ -n "${name:-}" ]; then
    echo "The certificate can take up to a minute on the first start. Then check"
    echo "everything with:"
    echo "  bash deploy/verify.sh ${base}"
    echo
fi
if [ "$address" = ":80" ] || [ -z "$address" ]; then
    echo "This is plain HTTP. Passwords and tokens travel in clear text. Add a"
    echo "domain to PRISM_SITE_ADDRESS in deploy/.env and re-run this script"
    echo "for a free HTTPS certificate."
fi
