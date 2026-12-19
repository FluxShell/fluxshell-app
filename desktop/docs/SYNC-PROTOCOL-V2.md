# FluxShell E2EE Protocol v2 (sync + remote)

Wire-compatible specification for FluxShell Desktop / Android. Version 2 is **not** backward compatible with v1 sync payloads; v1 pairing records are kept read-only and upgraded only after explicit user consent (v1 never carried secret categories).

## 1. Primitive choices (standard libraries only)
| Purpose | Algorithm |
|---|---|
| Device signing identity | ECDSA P-256, SHA-256, IEEE P1363 signature (`r||s`, 64 bytes) |
| Device key agreement identity | ECDH P-256 (static per device) |
| Per-envelope key agreement | ephemeral ECDH P-256 + recipient static kex key |
| KDF | HKDF-SHA256 (RFC 5869) |
| AEAD | AES-256-GCM, 12-byte random nonce, 16-byte tag appended to ciphertext |
| Relay account passwords | scrypt (N=16384, r=8, p=1, 32-byte key, 16-byte salt) |
| Relay MFA | TOTP RFC 6238 (HMAC-SHA1, 6 digits, 30 s, ±1 step) |
| Transport | TLS 1.2+ (LAN: device certificate pinned to sign key; Relay: WebPKI + hostname verification) |

No custom cryptographic construction is used beyond the standard encrypt-then-MAC-free AEAD + signature envelope composition below.

## 2. Device identity
`deviceId` = 32 lowercase hex chars. Each device owns:
- `signKey` ECDSA P-256 (SPKI DER, base64) — protected at rest by Windows DPAPI CurrentUser or Android Keystore.
- `kexKey` ECDH P-256 (SPKI DER, base64) — same protection.
- `fingerprint` = lowercase hex of `SHA-256(UTF8("fluxshell-device-v2\n" + deviceId + "\n" + signPubB64 + "\n" + kexPubB64))[0..16]` (32 hex chars, displayed in groups of 4).
- v1 keys (`<state>/sync/identity.dat`) remain untouched; v2 identity lives in `<state>/sync/identity-v2.dat` (Windows) and the equivalent app-private v2 store (Android).

## 3. Envelope
JSON object with fixed field names:
```json
{"v":2,"purpose":"sync","id":"<32 hex>","from":"<deviceId>","to":"<deviceId>","ts":1766100000000,"seq":1,
 "eph":"<b64 SPKI ephemeral ECDH P-256>","n":"<b64 12 bytes>","ct":"<b64 ciphertext||tag>","sig":"<b64 ECDSA P1363>"}
```
- `purpose` ∈ `sync`, `remote`, `control`, `pair`.
- `ts` = Unix ms at creation. `seq` = strictly increasing per `(from, purpose)` (persisted counter).
- Encryption:
  1. `shared = ECDH_X(ephPriv, recipientKexPub)` (32-byte x-coordinate).
  2. `salt = SHA-256(UTF8(from + "|" + to + "|" + eph))`.
  3. `info = UTF8("fluxshell/v2/" + purpose + "/aes-256-gcm")`.
  4. `key = HKDF-SHA256(ikm = shared, salt, info, L = 32)`.
  5. `n` = 12 random bytes. `ct = AES-256-GCM-Seal(key, n, plaintext, AAD)` where
     `AAD = UTF8("fluxshell-envelope-v2|" + purpose + "|" + id + "|" + from + "|" + to + "|" + ts + "|" + seq + "|" + eph)`.
  6. `sig = ECDSA-P256-SHA256(signKey, UTF8("fluxshell-envelope-v2\n" + purpose + "\n" + id + "\n" + from + "\n" + to + "\n" + ts + "\n" + seq + "\n" + eph + "\n" + n + "\n" + ct))`.
- Decryption (recipient): verify `v==2`, `to==own deviceId`, sender is in trusted store with pinned `signKey`/`kexKey`, verify signature, verify `ts` (`sync`: `now - 7d <= ts <= now + 5min`; `remote`/`control`/`pair`: `|now-ts| <= 5min`), then replay guard: per `(from, purpose)` persist `highestSeq` and 128-wide sliding window; reject if `id` seen or `seq <= highestSeq - 127` or bit already set. Only after all checks decrypt with AAD; failure is silent reject + audit event.
- Key separation: each purpose derives a different AES key via HKDF `info`, and every envelope uses a fresh ephemeral key pair. Sync keys never decrypt remote frames.

## 4. Pairing v2
Transport: LAN TLS to SyncServer port (default 47821) or Relay mailbox (same account).
- Responder B displays QR: `fluxshell://pair?v=2&h=<host>&p=<port>&c=<6 digits>&f=<fingerprint>` (LAN), valid 5 min, one-time, max 5 attempts. The QR is deliberately compact (fits QR v6 ECC-L, ≤134 bytes): the initiator pins B's key bundle by `f`; B's full `deviceId`, `signPub`, `kexPub` and `lanPort` are returned in the signed `pair-v2-ack`, and the initiator rejects the ack if `SHA-256("fluxshell-device-v2\n"+deviceId+"\n"+signPub+"\n"+kexPub)[0..16]` does not equal `f`.
- Manual pairing: user enters host/port/code; fingerprint/SAS comparison is mandatory.
- Messages (JSON lines on LAN; envelope payload over Relay):
  - `pair-v2-hello`: `{op:"pair-v2-hello", v:2, deviceId, deviceName, platform, appVersion, signPub, kexPub, code, nonce, sig}` where sig = ECDSA over `fluxshell-pair-v2-hello\n<code>\n<deviceId>\n<signPub>\n<kexPub>\n<nonce>`.
  - `pair-v2-ack`: responder verifies signature and code, stores pending request (pending user confirmation on B's device), returns `{ok, stage:"confirm", deviceId, deviceName, signPub, kexPub, nonce, sas, sig}`; sig over `fluxshell-pair-v2-ack\n<code>\n<initiatorId>\n<responderId>\n<responderSignPub>\n<responderKexPub>\n<nonce>`.
  - `SAS` = decimal 6 digits: `first 4 bytes of SHA-256(UTF8("fluxshell-sas-v2\n" + code + "\n" + concat(sorted([byDeviceId] "<deviceId>|<signPub>|<kexPub>"), "\n"))) mod 1000000`, zero-padded. Both users compare the 6 digits.
  - `pair-v2-confirm`: initiator verifies ack (signature, fingerprint if known from QR, SAS shown to user and confirmed), sends `{op:"pair-v2-confirm", deviceId, code, sas, nonce, sig}` signed over `fluxshell-pair-v2-confirm\n<code>\n<initiatorId>\n<responderId>\n<sas>\n<nonce>`. Responder accepts only if its own user pressed Confirm AND SAS matches; stores initiator's keys as trusted with **no remote permissions**, replies `{ok:true, trusted:true}`. Initiator stores responder.
- Each trusted record stores: deviceId, name, platform, appVersion, signPub, kexPub, fingerprint, permissions (none by default), pairedAt, lastSeen.
- v1 legacy pair requests (`op:"pair"`) are still answered only if `state.AllowLegacyV1` is explicitly enabled by the user; otherwise rejected with a clear message. v1 trusted records appear in the device list marked "v1 — re-pair for E2EE".

## 5. Sync 2.0 payload (inside purpose=`sync`)
```json
{"kind":"sync-offer"|"sync-ack","requestId":"<32hex>","protocol":2,
 "doc":{"senderDeviceId":"…","senderName":"…","platform":"windows|android","appVersion":"…","generatedAt":0,
        "categories":["profiles","settings","secrets"],"items":[SyncItem…]}}
```
`SyncItem = {"key":"profile:<uuid>" | "settings:appearance" | "secret:profile:<uuid>:password" | "secret:profile:<uuid>:passphrase" | "keymeta:<id>",
"cat":"profiles|settings|secrets|keymeta","data":"<JSON string>","updatedAt":<ms>,"updatedBy":"<deviceId>","deleted":false}`
- Keys are stable across platforms. `profile:<uuid>` data = profile JSON with `EncryptedPassword=""`, `EncryptedPassphrase=""`, `Key` path kept. `secret:…` data = `{"value":"<plaintext>"}` (only inside E2EE envelope) and is emitted only when the sender opted in to secrets sync; recipient re-protects with its own DPAPI/Keystore.
- Private key files and AI provider API keys are never emitted. `keymeta:<id>` holds name, algorithm, public key fingerprint only.
- Merge (per key):
  1. Tombstone (`deleted:true`) newer than remote record `updatedAt` removes the record; tombstone older than record loses. Tombstones retained 30 days.
  2. Otherwise newest `updatedAt` wins. If `updatedAt` equal and `data`/`deleted` differ → conflict.
  3. **Significant conflicts** (delete-vs-modify, or `secrets` category with different data and `|ΔupdatedAt| <= 10 min`) are *held* (not applied) and stored as pending conflict until the user picks local/remote on the receiving device. Other conflicts resolve deterministically: higher `SHA-256(updatedBy + "\n" + data)` wins, counted and logged.
  4. **Mass-deletion guard**: if a remote doc deletes more than 50% of locally present items of a category and more than 3 items, the deletion part of the doc is held and the user must confirm before it is applied (non-deletion items still merge).
- Ack (`sync-ack`) carries the responder's merged doc; initiator merges it the same way.
- Legacy v1 payloads (`Profiles`/`DeletedProfiles`/`Settings`) are converted via `LegacySyncMigration` only when user consents; v2 never sends v1 messages containing secrets.

## 6. Transports
- **LAN**: TLS 1.2+ to a paired device's sync port, pinned certificate SPKI fingerprint. Each request is one JSON line `{"op":"envelope","envelope":{…}}` → response `{"ok":true,"envelope":{…}}` (synchronous offer/ack), or streaming for remote sessions on port 47822.
- **Relay**: WSS `/ws/device` with `Authorization: Bearer <deviceToken>` (token obtained via `/api/v1/devices` registration). Frames are relay routing JSON; the `payload` field is the base64url of a complete E2EE envelope. Relay stores opaque payloads up to TTL for offline devices and never inspects them.
- **AUTO**: try LAN (discovered/last known address) first; on failure/timeout switch to the configured Relay (Relay URL, mode `cloud` or `self-hosted` with user-entered HTTPS URL). Official cloud is used only if the user explicitly selected `cloud` or `auto` with cloud configured; no silent switch to official infrastructure.

## 7. Remote payloads (inside purpose=`remote`)
All remote payloads are JSON UTF-8 inside envelopes, `t` = type:
- Session: `hello`, `auth-request`, `auth-result`, `end`, `ping`/`pong`, `stats`.
- Input (viewer→host): `input` with `k` ∈ `mm` (mouse move normalized 0..65535), `mb` (button, down), `wheel` (delta), `key` (vk, down, mods), `text` (unicode string).
- Video (host→viewer): `frame` with `monitor`, `w`, `h`, `seq`, `fmt:"jpeg"`, `data` base64. Viewer sends `frame-ack` with `seq`; host adapts fps/quality on ack delay.
- Config (viewer→host): `config` (`monitor`, `fps`, `quality`, `viewOnly`, `scale`), `monitors`.
- Clipboard: `clip-get`, `clip-set`, `clip` (requires `clipboard` permission).
- Files: `file-list`, `file-list-result`, `file-get`, `file-chunk`, `file-put-start`, `file-put-chunk`, `file-put-end`, `file-cancel` (`files-read`/`files-write`).
- Terminal: `term-open` (shell), `term-opened`, `term-input`, `term-data`, `term-resize`, `term-close` (`terminal`; uses ConPTY, shells PowerShell/CMD/WSL and tmux over SSH is available through terminal).
- Monitoring/programs/power: `sysinfo` → `sysinfo-result`, `proc-list` → `proc-result`, `proc-start` (executable within user session), `power` action `shutdown|reboot|sleep` (host requires separate on-device confirmation), `monitors`.

Host-side authorization is enforced on the managed device: `RemoteEnabled` must be true; the peer device must have the required permission; every session requires on-device confirmation unless a manually enabled, non-expired unattended policy (disabled by default in this release) allows it with its own access code. A visible indicator + notification is shown for the lifetime of every session and "Disconnect" is always available.

## 8. Relay HTTP/WS summary
- `GET /healthz` — public health-check (no secrets).
- `POST /api/v1/auth/register` `{username,password,invite?}` (modes: open / invite / closed).
- `POST /api/v1/auth/login` → `{token}` or `{mfaRequired:true,ticket}`; `POST /api/v1/auth/login/mfa` `{ticket,code}`.
- `POST /api/v1/mfa/enroll`, `POST /api/v1/mfa/activate`, `POST /api/v1/mfa/disable`.
- `POST /api/v1/devices` `{name,platform,appVersion,deviceKeyId,signPub,kexPub}` → `{deviceId,deviceToken}`; `GET /api/v1/devices`; `DELETE /api/v1/devices/{id}`; `POST /api/v1/devices/{id}/rotate` (replace keys, old token revoked).
- `GET /api/v1/directory` — same-account devices' public keys (for pairing).
- `WS /ws/device` frames: `send`, `ack`, `deliver`, `recv` (ack of delivery), `pull`, `ping`, `pong`, `event` (e.g. `revoked`, `force-disconnect`). Stored payloads expire after `MAILBOX_TTL_HOURS` (default 168) or when acked; quotas per user (`maxMailboxBytes`, `maxStoredMessages`).
- Admin API `/api/admin/*` (Bearer admin session): login, overview/stats, users, limits, invites, devices, revoke, disconnect, audit log, backup.

## 9. Test vectors
`relay//testdata/v2-vectors.json` (generated by `relay/scripts/gen-vectors.mjs` with fixed keys) is consumed by Desktop checks and Android JVM unit tests to prove byte-level interoperability of envelope sealing/opening and SAS derivation.
