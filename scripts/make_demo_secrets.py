#!/usr/bin/env python3
"""Create the local demo credentials outside git.

The repository holds templates in data/seed_keys.json and data/seed_users.json
with no working values. This script fills them with generated keys and
passwords and writes three files that git ignores:

    data/local/seed_keys.json    one generated key per team
    data/local/seed_users.json   one generated password per account
    data/local/keys.env          the keys as shell variables for the scripts

The gateway prefers data/local/<name> over data/<name>, so a start uses these
files. Nothing secret is written to the repository.

Run it once before the first start, or after deleting the database. To rotate,
run with --force, then delete backend/prism-db.mv.db so the new values seed.

    python scripts/make_demo_secrets.py
    python scripts/make_demo_secrets.py --force
"""

import argparse
import json
import secrets
import string
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DATA = ROOT / "data"
LOCAL = DATA / "local"


def key_token(length=10):
    alphabet = string.ascii_lowercase + string.digits
    return "".join(secrets.choice(alphabet) for _ in range(length))


def new_key(team):
    slug = "".join(char if char.isalnum() else "-" for char in team.lower())
    return f"prism-sk-{slug}-{key_token()}"


def new_password(length=14):
    alphabet = string.ascii_letters + string.digits
    body = "".join(secrets.choice(alphabet) for _ in range(length))
    return body + "!"


def load_json(path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        sys.exit(f"Missing template {path}. Run this from the repository.")
    except json.JSONDecodeError as error:
        sys.exit(f"{path} is not valid JSON: {error}")


def main():
    parser = argparse.ArgumentParser(description="Create local demo credentials outside git.")
    parser.add_argument("--force", action="store_true",
                        help="overwrite existing files in data/local (then delete the database)")
    args = parser.parse_args()

    keys_path = LOCAL / "seed_keys.json"
    users_path = LOCAL / "seed_users.json"
    if (keys_path.exists() or users_path.exists()) and not args.force:
        sys.exit(f"{LOCAL} already holds credentials. Use --force to replace them, then "
                 "delete backend/prism-db.mv.db so the new values seed.")

    keys_doc = load_json(DATA / "seed_keys.json")
    users_doc = load_json(DATA / "seed_users.json")

    keys_by_team = {}
    for tenant in keys_doc.get("tenants", []):
        team = tenant.get("team")
        if not team:
            continue
        virtual_key = new_key(team)
        tenant["virtual_key"] = virtual_key
        keys_by_team[team] = virtual_key

    if not keys_by_team:
        sys.exit("data/seed_keys.json lists no tenants.")

    for user in users_doc.get("users", []):
        team = user.get("virtual_key_team")
        if team not in keys_by_team:
            sys.exit(f"User {user.get('username')} points at unknown team {team!r}.")
        user["virtual_key"] = keys_by_team[team]
        user["password"] = new_password()

    LOCAL.mkdir(parents=True, exist_ok=True)
    keys_path.write_text(json.dumps(keys_doc, indent=2) + "\n", encoding="utf-8")
    users_path.write_text(json.dumps(users_doc, indent=2) + "\n", encoding="utf-8")

    env_lines = []
    for team, virtual_key in keys_by_team.items():
        name = "PRISM_KEY_" + "".join(
            char if char.isalnum() else "_" for char in team.upper())
        env_lines.append(f"{name}={virtual_key}")
    (LOCAL / "keys.env").write_text("\n".join(env_lines) + "\n", encoding="utf-8")

    try:
        LOCAL.relative_to(ROOT)
        shown = LOCAL.relative_to(ROOT)
    except ValueError:
        shown = LOCAL

    print(f"Wrote {shown}/seed_keys.json, {shown}/seed_users.json and {shown}/keys.env")
    print()
    print("Accounts (passwords are stored only as a hash, so keep this output):")
    for user in users_doc.get("users", []):
        print(f"  {user['username']:<10} {user['role']:<6} {user['password']}")
    print()
    print("Virtual keys:")
    for team, virtual_key in keys_by_team.items():
        print(f"  {team:<12} {virtual_key}")
    print()
    print("Scripts read the keys from data/local/keys.env, for example:")
    print("  source data/local/keys.env && curl -H \"Authorization: Bearer $PRISM_KEY_SEARCH\" ...")
    print()
    print("Delete backend/prism-db.mv.db before the next start so the store seeds these values.")


if __name__ == "__main__":
    main()
