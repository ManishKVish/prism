# Prism — start here

This folder holds everything for one server: the gateway, two mock model
providers, the ops console, the chat client and Caddy in front of them.
You need no other download.

## 1. What the server needs

- Ubuntu 22.04 or 24.04. Other Linux systems usually work; the commands below
  use `apt`.
- 2 GB RAM or more, 1 vCPU or more, 10 GB free disk.
- Ports 80 and 443 open in the firewall **and** in the provider's panel.
- Internet access, to download the Docker images and packages.

With less than 2 GB RAM the Java build can stop without a clear error. Add
swap before you start:

```bash
fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
```

## 2. Copy the zip to the server

From the computer that holds `prism-deploy.zip`:

```bash
scp prism-deploy.zip root@YOUR-SERVER-IP:~/
```

## 3. Unpack it

```bash
ssh root@YOUR-SERVER-IP
apt-get update && apt-get install -y unzip
unzip -q prism-deploy.zip -d /root
cd /root/prism
```

You now have `/root/prism` with this file, `compose.yaml`, `deploy/`,
`backend/`, `frontend/`, `data/` and `scripts/`.

## 4. Start it

```bash
sudo bash deploy/setup-vps.sh
```

The first run installs nothing except what it reports as missing. It builds the
images, which takes 5 to 15 minutes on a small server. It then prints:

- the site name it made from the server's public IP, in the form
  `prism.chat.client.<ip-with-dashes>.sslip.io`;
- the addresses for the console, the chat client and the API.

`sslip.io` is a free public service. A name that holds the server's IP in
dashed form points at that server, so Caddy can get a free HTTPS certificate
with no domain to buy. If the name looks wrong, set your own name in
`deploy/.env` and run the script again.

## 5. Addresses to give people

| What | Where |
| --- | --- |
| Chat client | `https://<site-name>/chat/` |
| Ops console (ADMIN only) | `https://<site-name>/` |
| API | `https://<site-name>/api/v1/chat/completions` |

A certificate can take up to a minute on the first start. If the browser warns
about the certificate, wait a minute and reload.

## 6. Accounts and keys

They are in `CREDENTIALS.txt`, next to this file. They are demo accounts with
known passwords. Do not reuse a password that you use anywhere else.

## 7. Check the running site

```bash
PRISM_ADMIN_PASSWORD='the admin password from CREDENTIALS.txt' \
  bash deploy/verify.sh https://<site-name>
```

It checks the gateway health, both pages, sign-in, that repeated failed
sign-ins are refused, a chat answer, and that a burst of calls hits the rate
limiter. It reads the virtual keys from `data/local/keys.env`.

## 8. Everyday commands

Run them in `/root/prism`.

```bash
# what is running
docker compose --env-file deploy/.env ps

# logs of one part
docker compose --env-file deploy/.env logs -f gateway

# restart after a settings change in deploy/.env (no rebuild)
docker compose --env-file deploy/.env up -d web

# stop everything, keep the database
docker compose --env-file deploy/.env down

# stop and delete the database too (the next start makes new keys)
docker compose --env-file deploy/.env down -v
```

After a server reboot, Docker starts the containers again by itself, because
each service has `restart: unless-stopped`.

## 9. Settings

`deploy/.env` holds the site name, the JWT secret (it signs the login tokens),
the API path and an optional OpenRouter key. To use real models, put a key in
it and set `PRISM_STRICT_MODEL_PROVIDERS=true`, then:

```bash
docker compose --env-file deploy/.env up -d
```

Real model calls cost money. Each virtual key has a monthly budget.

## 10. Keep the zip private

The zip holds the JWT secret, the virtual keys and the login passwords. Anyone
with it can sign in as admin and spend budget. Move it off the server, or
delete it, after the first start.

## 11. If something fails

- **The certificate never arrives.** Port 80 or 443 is closed, or the site name
  does not point at this server. Check with
  `curl -s https://api.ipify.org` and `getent hosts <site-name>`.
- **The build is killed.** The server has too little RAM. Add swap, then run
  the setup script again.
- **Docker is missing.** The setup script tells you the one command that
  installs it; run that, then run the script again.
- **A page is blank.** Check `docker compose --env-file deploy/.env logs web`,
  and open `https://<site-name>/config.js` to see if the browser is told the
  right API path.

More detail, backups and limits: `docs/DEPLOY_VPS.md`.
