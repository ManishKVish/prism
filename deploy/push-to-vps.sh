#!/usr/bin/env bash
# Send this project from this computer to a server, then start it there.
#
#   bash deploy/push-to-vps.sh user@server-address
#
# For example:
#   bash deploy/push-to-vps.sh root@203.0.113.45
#   bash deploy/push-to-vps.sh ubuntu@my-vps.example.com
#
# It needs SSH access to the server (a key or a password) and a user that can
# use sudo. The server needs internet access to download the images.
#
# What it sends: the project files, without node_modules, build output, the
# local data folder and deploy/.env. The server keeps its own keys and its own
# settings if they are already there.
set -euo pipefail

cd "$(dirname "$0")/.."

target="${1:-}"
if [ -z "${target}" ]; then
    echo "Usage: bash deploy/push-to-vps.sh user@server-address"
    echo "  Example: bash deploy/push-to-vps.sh root@203.0.113.45"
    exit 1
fi

for tool in ssh scp tar; do
    if ! command -v "${tool}" >/dev/null 2>&1; then
        echo "${tool} is missing on this computer."
        exit 1
    fi
done

echo "Checking SSH access to ${target} ..."
if ! ssh -o ConnectTimeout=15 "${target}" 'echo "Connecting works. The server is $(hostname)."'; then
    echo "Cannot reach ${target} over SSH."
    echo "Check the address, the user name, and the key or password, then try again."
    exit 1
fi

tmp="$(mktemp "${TMPDIR:-/tmp}/prism-src-XXXXXX.tar.gz")"
trap 'rm -f "${tmp}"' EXIT

echo "Packing the project ..."
tar --exclude=node_modules --exclude=target --exclude=.angular \
    --exclude=dist --exclude=.git --exclude=deploy/.env --exclude=data/local \
    -czf "${tmp}" .
echo "  Packed $(du -h "${tmp}" | cut -f1). Places that must be kept private stay here."

echo "Copying the files to ${target} ..."
scp -q "${tmp}" "${target}:prism-src.tar.gz"

echo "Unpacking and starting on the server. This takes several minutes on the"
echo "first run, because it builds the images."
echo
ssh "${target}" 'bash -s' <<'REMOTE'
set -euo pipefail

as_root() {
    if [ "$(id -u)" -eq 0 ]; then
        "$@"
    else
        sudo "$@"
    fi
}

mkdir -p "$HOME/prism"
tar -xzf "$HOME/prism-src.tar.gz" -C "$HOME/prism"
rm -f "$HOME/prism-src.tar.gz"
cd "$HOME/prism"

if ! command -v docker >/dev/null 2>&1; then
    echo "Docker is missing. Installing it now."
    as_root sh -c 'curl -fsSL https://get.docker.com | sh'
fi

if ! command -v python3 >/dev/null 2>&1; then
    echo "python3 is missing. Installing it now."
    as_root apt-get update
    as_root apt-get install -y python3
fi

as_root bash deploy/setup-vps.sh
REMOTE

echo
echo "Finished. The server printed the addresses and the demo passwords above."
echo "Copy the passwords now: the server stores only hashes."
echo "Check the site from this computer with:"
echo "  bash deploy/verify.sh https://<the address the server printed>"
