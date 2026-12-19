# FluxShell Relay

Self-contained relay server for **FluxShell Sync 2.0** and **FluxShell Remote**. The same code runs as the official FluxShell Cloud and as a private (self-hosted) relay. It stores and forwards only opaque end-to-end-encrypted envelopes: it has no device keys and cannot decrypt synced profiles, passwords, files, clipboard, terminal traffic, screen frames or control commands.

- Runtime: Node.js 22.5+ (Docker image uses Node 24), SQLite (`node:sqlite`), zero npm dependencies.
- Deployment: Docker Compose + Caddy (automatic HTTPS on ports 80/443), Ubuntu 24.04.
- Version: 1.0.0

## 1. What the relay does and does not do

| Does | Does not |
|---|---|
| Accounts (scrypt), optional TOTP MFA, registration modes open/invite/closed, invites | Never sees plaintext payloads or decryption keys |
| Issues per-device tokens (stored only as SHA-256 hashes) | Cannot authenticate as a user device on the E2EE layer |
| Keeps devices connected via outbound WSS (works behind NAT/CGNAT, no port forwarding) | Does not proxy SSH/RDP/local ports |
| Routes opaque envelopes live, stores them for offline devices up to TTL, deletes after recipient `recv` ack | Admin cannot read, forge or decrypt user data or control devices |
| Per-user limits: devices, connections, mailbox bytes/messages, daily traffic, message rate; brute-force lockout | — |
| Admin API + web UI at `/admin/`, health check `/healthz`, audit log without secrets | — |

See [`../docs/SYNC-PROTOCOL-V2.md`](../docs/SYNC-PROTOCOL-V2.md) for the complete wire protocol.

## 2. Deploy on Ubuntu 24.04 (VPS)

Requirements: Ubuntu 24.04, a DNS A/AAAA record for your relay host pointing to the VPS, inbound TCP 80/443 and UDP 443 allowed (for Let's Encrypt and HTTP/3), Docker Engine + Compose plugin.

> This repository is **never** deployed to a production VPS automatically. Run the steps below yourself on the server you own. No user SSH/RDP ports need to be opened.

```bash
# 1. Install Docker (official convenience script or Docker's apt repository)
sudo apt-get update && sudo apt-get install -y ca-certificates curl git
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker "$USER"   # log out/in afterwards

# 2. Get the sources (copy the FluxShell-Relay directory to the server)
sudo mkdir -p /opt/fluxshell-relay && sudo chown "$USER": /opt/fluxshell-relay
# copy files into /opt/fluxshell-relay, then:
cd /opt/fluxshell-relay

# 3. Generate private configuration (does not print secrets)
node scripts/gen-secrets.mjs relay.example.com   # replace with your domain
chmod 600 .env
# Initial admin password is in .env as ADMIN_INITIAL_PASSWORD (valid only until first start).
# Optional: edit REGISTRATION_MODE (default closed, admin creates users or issues invites).

# 4. Start (builds relay image, starts Caddy with automatic HTTPS)
docker compose up -d --build
docker compose ps

# 5. Verify
curl -fsS https://relay.example.com/healthz
```

Open `https://relay.example.com/admin/`, sign in with `admin` and the password from `.env`. Change the admin password immediately in the UI? Not present — use the API:

```bash
TOKEN=$(curl -fsS https://relay.example.com/api/admin/login -H 'Content-Type: application/json' \
  -d "{\"username\":\"admin\",\"password\":\"$ADMIN_PASSWORD\"}" | python3 -c 'import sys,json;print(json.load(sys.stdin)["token"])')
curl -fsS https://relay.example.com/api/v1/me/password -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"current":"…","password":"NEW-LONG-PASSWORD"}'
```

(Keep secrets out of shell history; the admin UI does not display them.)

Then in FluxShell clients: **Settings → Server connection (Сервер подключения)** → mode `Cloud` (or `Self-hosted` with `https://relay.example.com`), sign in/register, and register the device. Clients pin the Relay URL you enter; `AUTO` never switches to official cloud without your explicit choice.

### Registration modes
- `closed` (default): no self-registration. The administrator creates users in the admin UI or invites.
- `invite`: registration requires a single/multi-use invite code created in the admin UI.
- `open`: anyone who can reach the relay can register.

### Admin UI (`/admin/`)
Overview and live technical stats (connections, routed messages/bytes since start, memory, load, DB size), registration mode, users (create, limits per user, disable, delete, password reset), invites, devices (disconnect, revoke), audit log, consistent DB backup button. Admin sessions stay in the browser tab (`sessionStorage`).

## 3. Update

```bash
cd /opt/fluxshell-relay
# back up first (see below)
git pull   # or replace files with the new release
docker compose up -d --build
curl -fsS https://relay.example.com/healthz
```
The SQLite schema is additive (`CREATE TABLE IF NOT EXISTS`); existing data and `.env` are preserved. Rolling back: `git checkout <previous-tag>` then `docker compose up -d --build`; restore the DB backup if a schema change was involved.

## 4. Backup and restore

Data lives in the named Docker volume `relay_data` (`/data/relay.db`, WAL mode).

**Consistent backup (online):**
```bash
cd /opt/fluxshell-relay
docker compose exec relay node scripts/backup.mjs /data /data/backups
# copy the snapshot out of the volume, e.g.:
docker compose exec relay sh -c 'ls -t /data/backups | head -1'
docker cp "$(docker compose ps -q relay):/data/backups/<file>.db" ./relay-backup.db
# always encrypt off-site copies (e.g. age/gpg) and keep them private (chmod 600)
```
The admin UI "Create backup now" button performs the same `VACUUM INTO` snapshot. Automate with cron:
`17 3 * * * cd /opt/fluxshell-relay && docker compose exec -T relay node scripts/backup.mjs /data /data/backups >/dev/null`

**Restore:**
```bash
cd /opt/fluxshell-relay
docker compose stop relay
docker run --rm -v fluxshell-relay_relay_data:/data -v "$PWD":/restore alpine:3.20 \
  sh -c 'rm -f /data/relay.db-wal /data/relay.db-shm && cp /restore/relay-backup.db /data/relay.db && chown 1000:1000 /data/relay.db && chmod 600 /data/relay.db'
docker compose start relay
curl -fsS https://relay.example.com/healthz
```
(Volume name may differ if the project directory is renamed; check `docker volume ls`.)

**Disaster recovery after host loss:** install Docker on a new host, restore sources and `.env` (keep the same `RELAY_DOMAIN` so Caddy certificates are re-issued automatically), restore the latest DB snapshot as above, start compose.

## 5. Configuration (`.env`, chmod 600, never commit)

See `.env.example`. Key variables: `RELAY_DOMAIN`, `ADMIN_USERNAME`, `ADMIN_INITIAL_PASSWORD` (first start only), `REGISTRATION_MODE`, `MAILBOX_TTL_HOURS`, `MAX_MESSAGE_BYTES`, `DEFAULT_*` limits, `TRUST_PROXY`. Optional built-in TLS: `TLS_CERT_FILE`/`TLS_KEY_FILE` (PEM paths) for non-Caddy deployments; certificate and hostname validation on clients uses system trust stores.

## 6. Security model and operations
- Container runs as uid/gid 1000 (`node`), read-only root filesystem, all capabilities dropped, `no-new-privileges`, tmpfs `/tmp`, memory/PID/CPU limits, no published ports; only Caddy is on the edge network, relay is on an `internal` network.
- Secrets: only `.env` (generated at deploy, 0600) and the private volume. No secrets in source, image layers, logs or audit records.
- Passwords: scrypt N=16384, r=8, p=1, unique salt; unknown usernames perform a dummy scrypt; lockout escalates after 5/8/12/16 failures per account and per IP.
- MFA: TOTP RFC 6238 (SHA1, 6 digits, 30 s, ±1 step), replay of the last used step rejected; pending MFA tickets are random, 5-minute TTL, 5 attempts.
- Data isolation: device tokens map to one account; routing refuses devices of other accounts; admin cannot route as a device.
- Retention: stored envelopes expire after `MAILBOX_TTL_HOURS` (default 7 days) and are deleted on recipient `recv`; audit trimmed to last ~50k rows; logs capped by Docker (3 × 10 MB).
- Monitoring: `GET /healthz` (returns 503 if DB is unavailable), admin stats, Docker healthcheck, container logs (no secrets).
- **Residual risk:** the relay operator can deny service, observe connection metadata (IP, timing, sizes) and drop messages. It cannot read or forge E2EE content or authorise remote control on endpoints.

## 7. Tests

```bash
node --test tests/          # 14 tests: auth, lockout, MFA, devices, opaque routing, mailbox, quotas, rate limit, isolation, revoke, backup, health
node scripts/gen-vectors.mjs /tmp/v2-vectors.json   # cross-platform protocol test vectors (test keys only)
```
Docker Compose/Caddy runtime was not executed in the development environment (no Docker daemon); `node --test` and direct `node src/server.mjs` runs are verified.

## 8. Layout
```
src/server.mjs     entry point
src/app.mjs        HTTP API, admin API, static admin UI, bootstrap
src/relayws.mjs    WebSocket device channel, opaque mailbox routing, quotas
src/ws.mjs         RFC 6455 server framing
src/db.mjs         SQLite schema (WAL)
src/crypto.mjs     scrypt, tokens, TOTP
public/            admin single-page UI (no inline scripts, CSP)
scripts/           gen-secrets.mjs, backup.mjs, gen-vectors.mjs
tests/             node:test suite
Dockerfile, docker-compose.yml, Caddyfile, .env.example
```
