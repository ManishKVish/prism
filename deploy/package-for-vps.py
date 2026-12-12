#!/usr/bin/env python3
"""Build prism-deploy.zip: the project, the start-here notes and the credentials.

    python deploy/package-for-vps.py [output.zip]

Put the zip on a server, unzip it in the home folder and run
    sudo bash deploy/setup-vps.sh
from the folder it makes.

The local `deploy/.env` is not copied. A fresh one is made for the zip, with a
new random JWT secret and an empty site name, so the server works out its own
name on the first start.
"""

import os
import secrets
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOP = "prism"  # folder the zip makes

# Directories that are build output, tool caches or the repo itself.
SKIP_DIRS = {
    ".git", ".github", "node_modules", "target", "dist", ".angular",
    "__pycache__", ".idea", ".vscode", "venv", ".venv",
}
# Paths from the root that must not travel: laptop settings and the zip itself.
SKIP_PATHS = {"deploy/.env", "deploy/.env.local"}

ENV_TEMPLATE = """\
# Settings for this server. Made by deploy/package-for-vps.py.
# The setup script fills in PRISM_SITE_ADDRESS from the public IP when it is empty.

PRISM_JWT_SECRET={secret}

# Site name for HTTPS. Empty means: work it out from the public IP.
# A name must hold the address in dashed form, for example
#   prism.chat.client.203-0-113-45.sslip.io
PRISM_SITE_ADDRESS=

API_BASE=/api
CONSOLE_URL=/
CHAT_URL=/chat/

# Optional. A real OpenRouter key makes "cloud" and "cloud-smart" real calls and
# costs money. Empty means every model answers from the mock providers.
OPENROUTER_API_KEY=
PRISM_STRICT_MODEL_PROVIDERS=false
"""

CREDENTIALS_HEADER = """\
Prism demo accounts and virtual keys
====================================

Keep this file private. Anyone who has it can sign in as admin and spend budget.

"""


def add_file(zf, path, arcname):
    zf.write(path, arcname)


def main():
    out = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else
                          os.path.join(ROOT, "prism-deploy.zip"))
    if os.path.exists(out):
        os.remove(out)

    creds_file = os.path.join(ROOT, "data", "local", "generated-credentials.txt")
    if not os.path.isfile(creds_file):
        sys.exit("data/local/generated-credentials.txt is missing. Run "
                 "python scripts/make_demo_secrets.py first.")
    seed = os.path.join(ROOT, "data", "local", "seed_keys.json")
    if not os.path.isfile(seed):
        sys.exit("data/local/seed_keys.json is missing. The server would make "
                 "new keys that do not match CREDENTIALS.txt.")

    count = 0
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for base, dirs, files in os.walk(ROOT):
            dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
            for name in sorted(files):
                full = os.path.join(base, name)
                rel = os.path.relpath(full, ROOT).replace(os.sep, "/")
                if rel in SKIP_PATHS or name == os.path.basename(out):
                    continue
                if name.endswith((".pyc", ".pyo")) or name == ".DS_Store":
                    continue
                add_file(zf, full, f"{TOP}/{rel}")
                count += 1

        zf.writestr(f"{TOP}/deploy/.env", ENV_TEMPLATE.format(
            secret=secrets.token_hex(32)))
        zf.writestr(f"{TOP}/START-HERE.md",
                    open(os.path.join(ROOT, "deploy", "PACKAGE-README.md"),
                         encoding="utf-8").read())
        with open(creds_file, encoding="utf-8") as handle:
            body = handle.read()
        zf.writestr(f"{TOP}/CREDENTIALS.txt", CREDENTIALS_HEADER + body)

    size = os.path.getsize(out) / (1024 * 1024)
    print(f"Wrote {out} ({size:.1f} MB, {count + 3} entries).")
    print("Put it on the server, unzip it, then read START-HERE.md.")


if __name__ == "__main__":
    main()
