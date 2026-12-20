# FluxShell Remote & Sync 2.0 — Security report (2026-12-19)

This report describes what was implemented, how it was verified, and what remains unverified or out of scope. No system is absolutely secure; no such claim is made.

## 1. Implemented security controls

### 1.1 End-to-end encryption (protocol v2, `docs/SYNC-PROTOCOL-V2.md`)
- Per-device cryptographic identity: ECDSA P-256 signing key + ECDH P-256 key-agreement key; fingerprint = SHA-256 over `fluxshell-device-v2\0<deviceId>\0<signPub>\0<kexPub>` (first 16 bytes).
- Envelope: ephemeral ECDH P-256 → HKDF-SHA256 (purpose-separated `info = fluxshell/v2/<purpose>/aes-256-gcm`) → AES-256-GCM with AAD binding purpose/id/from/to/ts/seq/ephemeral key; ECDSA P-256 signature (IEEE P1363) over the canonical envelope.
- Purposes `sync`, `remote`, `control`, `pair` derive distinct keys; sync keys cannot decrypt remote frames and vice versa.
- Replay protection: 128-bit message IDs, per-(sender,purpose) monotonic sequence with persisted high-water mark and 128-wide sliding window, timestamp freshness (sync ≤7 days and not >5 min in future; remote/interactive ±5 min), persisted across restarts (remote-purpose writes throttled to 1/s while streaming).
- Trust is pinned: envelopes from unknown devices are rejected before decryption; device IDs cannot be re-used with different keys (`device_id_conflict`).
- Local key storage: Windows DPAPI CurrentUser (`identity-v2.dat`, AES/ECDH PKCS#8 protected); Android Keystore AES-256-GCM vault key wrapping the PKCS#8 keys (`flux_sync_v2_keys` SharedPreferences).
- Secret sync (SSH server passwords, key passphrases) is a separate opt-in category; plaintext exists only inside E2EE envelopes in memory and is re-protected with the recipient's DPAPI/Keystore (DPAPI containers are never transferred). Private SSH keys and AI provider API keys are never part of sync items.
- Key rotation: UI action archives the old v2 identity, creates new keys, clears trusted devices and Relay device registration; re-pairing is required after restart (peers also refuse key change for a known device ID).
- Legacy v1 (no E2EE secrets) is rejected by default (`legacy_v1_disabled`); enabling requires an explicit security-downgrade confirmation.

### 1.2 Transport
- LAN v2: TLS 1.2/1.3 listener on port 47823 (sync) and 47824 (remote, same process). The TLS certificate is a persisted per-installation RSA key (Schannel rejects ephemeral EC keys on Windows); the certificate carries a custom extension binding the device's v2 signing public key (`1.3.6.1.4.1.55555.2.1`). Desktop clients pin the certificate to the expected sign key; Android clients pin extension or ECDSA SPKI. Authenticity does not rest on TLS alone: every pairing message is signed and bound to the SAS, and every envelope is signed and encrypted (Relay path has WebPKI TLS + the same E2EE).
- Relay: HTTPS required (plain HTTP allowed only for loopback in tests), system trust store + hostname verification; WSS device channel authenticates with a per-device bearer token (stored hashed on the server, DPAPI/Keystore-vaulted on the client). Device connects outbound only; no inbound user ports/SSH/RDP are exposed.
- AUTO: LAN first, then user-configured Relay. Official FluxShell Cloud is used only when selected explicitly or `AllowCloudInAuto` is enabled; the official URL is empty in these builds (`FLUXSHELL_CLOUD_URL` / `FluxSyncV2Config.OFFICIAL_CLOUD_URL`).

### 1.3 FluxShell Relay (`relay/`)
- Accounts: scrypt (N=16384,r=8,p=1) with per-user salt, dummy hash for unknown users, escalating lockout after 5/8/12/16 failures per username and per IP (tests use shortened timers), password policy, session tokens random 256-bit stored as SHA-256 hashes, logout/password-change revoke sessions.
- MFA: TOTP RFC 6238 (SHA1, 6 digits, 30 s, ±1), enrollment requires code confirmation, last used time-step is rejected on reuse, pending MFA tickets random, 5-minute TTL, 5 attempts.
- Registration modes: `closed` (admin-only), `invite` (single/multi-use expiring codes), `open`; runtime switchable by admin, persisted in `.env` for restart.
- Device management: per-account device list, separate device token, revocation and key rotation revoke the token and close live sockets; device/key limits; force disconnect.
- Opaque routing: payload is validated only as base64 with a size cap; Relay never parses/decrypts it. `store=true` messages are kept in SQLite until recipient `recv` ack or TTL (default 7 days), with per-user message/byte quotas and daily traffic quota; live-only frames (`store=false`) are never persisted.
- Isolation: devices can only address devices of the same account; admin account has no device token and cannot send as a device.
- Admin: Bearer session (role admin), user CRUD, per-user limits (devices, connections, mailbox bytes/messages, daily traffic, msg rate), invites, device revoke/disconnect, audit log, stats (memory/CPU/load/counters), consistent `VACUUM INTO` backup. Admin API exposes no payloads, hashes only where needed.
- Hardening: admin UI has CSP (`script-src 'self'`, no inline scripts), uses `textContent` only; security headers; request body limits; logs contain event metadata only (no payloads, passwords, tokens or MFA secrets); audit trimmed. Docker: non-root uid 1000, read-only rootfs, `cap_drop: ALL`, `no-new-privileges`, tmpfs `/tmp`, memory/PID/CPU limits, only Caddy published on 80/443, Relay on an `internal` network, healthcheck, log rotation. `.env` generated with mode 0600, never committed; `.env.example` has no secrets.

### 1.4 FluxShell Remote safety
- Remote host is **off by default** (`RemoteEnabled=false`). Enabling requires an explicit confirmation describing the risk.
- Pairing for sync grants no remote capability (`Permissions=[]`, `RemoteAllowed=false`, verified in tests). Remote control requires per-device opt-in and individual permissions: `screen`, `input`, `terminal`, `files-read`, `files-write`, `clipboard`, `programs`, `power`, `monitoring`.
- Every new session triggers an on-device confirmation dialog listing device, fingerprint and granted capabilities; permissions are re-checked after confirmation and again on change; revocation disconnects active sessions immediately (`permissions_revoked`).
- Visible indicator: always-on-top window with "Remote session active", device name, granted permissions and a Disconnect button; closing it ends the session. Notification on start/end. Session log stores device, direction, result, capabilities, duration, bytes, transport — no screen/file/clipboard/secret content.
- Power actions require a second, separate confirmation on the host. Process start requires an absolute existing executable path and the `programs` permission; power/process operations run with the current user's rights only.
- Unattended (pre-approved) access is **not available** in this release (no code path enables it), pending a separate audit as required.
- No hidden access, no UAC bypass, no privilege escalation, no AV tampering, no background screen capture: screen capture and input injection run only inside an accepted, visible session.
- Android as remote host is not implemented (no MediaProjection/Accessibility capture in this release).

## 2. Verification evidence

| Control | Evidence |
|---|---|
| Crypto interop | `tests/V2Checks.cs` + JVM vector test + Node: AES-GCM ciphertext byte-identical across Node/C#/Java; signatures and SAS verified; Java-sealed envelope decrypted by Node |
| LAN TLS pairing/sync | Automated two-engine LAN test: wrong code, fingerprint mismatch, SAS mismatch, unconfirmed pairing, untrusted sender, pin mismatch, replay, tamper — all rejected; E2EE sync applies profile+password with fresh DPAPI blob |
| Relay sync E2EE | Real Relay process on loopback: offline mailbox + E2EE offer/ack converged; stored envelope replay rejected; payload contains no plaintext; revoke closes and blocks device |
| Relay compromise simulation | Relay DB file + WAL, audit API and admin stats contain no planted plaintext marker; admin session token rejected by device WebSocket; rotating/forging ciphertext rejected by `bad_signature`/`replayed`/`untrusted_device` |
| Auth & abuse | Relay tests: brute-force lockout, MFA replay, invite modes, quota/limits, rate limiting, cross-account routing denial, non-admin admin API denial |
| Secrets hygiene | No secrets in source/templates; no keystore or signing password read/used; `.env` absent from repo; APK scanned for keystore/db/env/private-key filenames (none); Relay test data/vector files gitignored and derived from public fixed seeds (never used in production) |

## 3. Residual risks and limitations
- **Not device-tested on Android**: Keystore wrapping, Android TLS server/client, Relay WebSocket client, and local materialization of synced passwords ran only through compilation and JVM crypto vectors. Treat Android Sync 2.0 as beta until tested on real devices.
- **Remote not live-tested**: screen capture, SendInput, ConPTY remote terminal, file transfer, clipboard and power flows compile but were not executed end-to-end; Android viewer is not implemented.
- **Docker/Caddy runtime not tested** in this environment (no Docker daemon).
- **Metadata leakage**: Relay (and LAN observers) can see connection times, IP addresses, device IDs and envelope sizes even though content is encrypted.
- **Malicious endpoint**: a compromised Windows/Android device or its OS administrator can access that device's own keys and data; E2EE does not protect against that.
- **LAN TLS binding**: the TLS certificate is not signed by the identity key; it carries the public signing key in an extension and devices additionally verify signatures on pairing/SAS and every envelope. A MITM without the private keys cannot produce valid signed pairing/envelopes.
- **Compromised Relay availability**: the Relay operator can refuse service, drop or delay messages, or revoke devices; a recipient may see stale data during an outage. Integrity/confidentiality of content still rely on endpoint keys.
- **Relay pairing UX**: pairing is via LAN QR/SAS or manual code; via Relay it is account-directory listing + manual fingerprint comparison (no SAS/code handshake over Relay in this build). Fingerprint comparison is the user's responsibility.
- **Key rotation**: requires app restart and re-pairing; there is no automatic peer key-rotation protocol yet; old identity files are archived but not securely erased.
- **Replay persistence throttling** for high-rate remote frames (≤1 s window) may forget up to ~1 s of recent remote sequence marks on a hard crash; sequence high-water is still persisted, limiting replay to that small window.
- **Passphrase sync**: Android stores/syncs target login passwords; Desktop↔Desktop passphrases sync, Android does not materialize passphrases.
- **Dependency audit**: no online CVE lookup was performed; Relay has zero npm dependencies, Desktop adds none, Android adds none, but existing Android/Termux dependencies were not re-audited here.
- **No independent audit**: an external security review is recommended before enabling remote control for all users or any unattended mode.

## 4. Recommendations before public release
1. Run real Android ↔ Windows LAN/Relay sync tests on physical devices (including KeyStore wrap/unwrap, Relay reconnect, payload size limits for large profiles).
2. Run real Windows↔Windows Remote sessions (LAN + Relay, NAT-like failure, input focus, multi-monitor, UAC-elevated windows, large file transfer, power actions in a VM) and review host-side capture/input code.
3. Run `docker compose up` on a staging VPS with real DNS/ACME, verify TLS grade, container limits and backup/restore drill.
4. Add automated UI tests for Android (Robolectric/instrumentation) and DPI/locale matrix for Desktop new pages.
5. Perform an independent penetration test of the Relay (HTTP/WS parsing, rate-limit bypass, SSRF/DoS) and a threat review of the Remote host.


## 5. Addendum — Android Remote client (Alpha 4.5.1)
- Transport reuses protocol v2 `remote` purpose envelopes (ephemeral ECDH + HKDF-SHA256 purpose-separated key + AES-256-GCM + ECDSA P-256 signature, replay guard, ±5 min timestamp window); no new cryptographic primitives.
- LAN: pinned TLS to port 47824 (Desktop certificate binding extension checked, then every envelope signature/envelope verified); Relay: shared authenticated WSS device channel, opaque payloads only.
- Host-side authorization is unchanged: remote control must be enabled on the PC, the Android device needs `RemoteAllowed` + individual permissions, and every session still requires on-PC confirmation; the Android UI only requests capabilities and cannot bypass the host checks.
- Android stores only session metadata in `flux_remote_v2` SharedPreferences (no screen/file/clipboard/secret content); clipboard/file/terminal contents exist only in memory for the active session.
- Residual risk / status: compiled and crypto-vector-verified only; not executed on a physical Android device. Treat as beta until real-device testing (TLS pinning against Desktop certificate, Keystore sealing, Relay routing, touch input, file upload/download) is completed.


## 6. Addendum — pairing hardening, help content, Desktop 8.1 / Android 4.5.2
- Pairing confirmation is now correlated by a responder-generated 128-bit `pid` stored with the pending request and bound into the signed `pair-v2-confirm` canonical (`pair-v2-confirm\n<code>\n<initiator>\n<responder>\n<sas>\n<pid>\n<nonce>`). A confirm with a foreign/unknown pid is rejected (`no_pending_request`); SAS mismatch, bad signature, wrong code, fingerprint mismatch and unconfirmed state still reject pairing. Legacy canonical without pid is accepted only from clients that do not send a pid (backward compatibility for Desktop 8.0/Android 4.5.1 initiators against new responders); new clients always send and verify pid.
- One active pending request per device; repeated hello replaces the stale request; approval applies to the newest request only; approval is never automatic.
- Retrying confirm requests use a fresh nonce and signature each time and stop after 120 s (`remote_confirmation_timeout`); there is no reduction of replay/timestamp checks (remote seeds not changed).
- Android normalizes SPKI public keys to canonical base64 before SAS/fingerprint computation; both sides format SAS as `XXX XXX` in notifications, dialogs and lists.
- Built-in help (`docs/help/help.json`) is static local content: no API keys, tokens, passwords or admin credentials; it explicitly tells users to use their own accounts/keys and that FluxShell ships no developer keys. Help contains no executable code paths beyond local navigation.
- UI simplification (clear "Add device" button, QR paste, LAN-mode hiding of Relay credential fields, explicit risk notes) changes presentation only; E2EE, DPAPI/Keystore storage, permission checks and per-session Remote confirmation are unchanged.
- Residual/unverified: Android device-level execution of the pairing UI and QR scanner was not possible (no device/emulator); cross-platform verification used a JVM harness with the real crypto/TLS classes, not the Android Activity/Keystore layer.

## 7. Addendum — Remote port separation, diagnostics (Desktop 8.2 / Android 4.5.3)
- Устранена ошибка маршрутизации: Remote LAN-трафик направляется только на выделенный порт `remotePort` (47824), синхронизация/привязка — на 47823; порт Remote передаётся при привязке в подписанном/аутентифицированном E2EE-канале (ack) и не влияет на проверку SAS, ключей и подписей.
- E2EE, проверка подписей/отпечатков, обязательное подтверждение сеанса на ПК, проверка разрешений и запрет автоматического подтверждения не изменялись. Интеграционный тест подтверждает: первый запрос сеанса отклоняется до нажатия «Разрешить», без подтверждения сеанс не создаётся; неизвестные/недоверенные конверты отклоняются (`untrusted_device`).
- Диагностика Remote (Desktop `RemoteDiagnostics` + карточка в разделе FluxShell Remote; Android `flux_remote_v2.diag` + карточка в главном экране) хранит только время, порт, операцию/тип события, решение и код ошибки — без паролей, ключей, содержимого экрана, файлов, буфера обмена и полезной нагрузки конвертов. Журналы ограничены по размеру (120/60 записей).
- Для тестируемости `RemoteHostService` принимает интерфейс `IRemoteHostShell`; в релизе его реализует `MainWindow` (реальный диалог подтверждения), тестовая оболочка используется только в отдельном тестовом проекте `tests/RemoteHostChecks` и не входит в поставку приложения. `V2Identity.FromPrivateKeys` — internal-метод для тестового хоста.
- Новые сообщения об ошибках: `unknown_operation` (несовпадение порта/версии), `bad_request`, `cloud_not_allowed_in_auto` — без раскрытия секретов.

## 8. Addendum — Relay URL/HTTPS hardening (Android 4.5.4 / Desktop 8.3)

- При смене адреса Relay Android сбрасывает старые Relay-сессию, токен устройства и логин; credentials одного сервера не используются с другим.
- HTTPS обязателен для внешних адресов Relay; проверка сертификатов и hostname (системное хранилище доверия, `HttpsURLConnection`/`SSLParameters` с endpoint identification), E2EE и авторизация не ослаблены. Порт URL сохраняется; `https_required` остаётся для не-HTTPS внешних адресов.
- За reverse proxy: `TRUST_PROXY=1` только за доверенным прокси, который перезаписывает `X-Forwarded-For` (пример для Nginx: `proxy_set_header X-Forwarded-For $remote_addr;`), иначе клиент может подменить IP в лимитах и журналах.
- Админ-маршруты Relay могут быть ограничены на прокси доступом только с localhost (SSH-туннель); пароли и токены не публикуются.

## 9. Addendum — безопасность обновлений (Desktop 0.1.0-alpha.8.4 / Android manifest split)

- **Windows UpdateService:** манифест загружается только по HTTPS с `https://fluxshell.github.io/fluxshell-repository/` без редиректов; проверяются `schema=1`, `product=FluxShell.Desktop`, канал, версия, URL только `https://github.com/FluxShell/fluxshell-releases/releases/download/...`, имя файла `FluxShell-<version>-Setup-x64.exe`, размер (≤512 МБ) и SHA-256 (64 hex). Загрузка разрешена только по официальному HTTPS-префиксу; при скачивании проверяются Content-Length/фактический размер и SHA-256; частичный файл `.part` удаляется при ошибке. Автоматическая установка/запуск отсутствуют; запуск установщика — только после отдельного нажатия пользователя. Наличие Authenticode определяется и показывается; alpha-установщики не подписаны, поэтому обязательна проверка SHA-256.
- **Android:** существующая проверка (size, SHA-256, package, versionCode/versionName, сертификат подписи) сохранена. Манифест `app-update.json` сохраняет schema 1 и legacy-совместимость; каналы alpha/stable разделены, stable не содержит релиза и не может указывать на prerelease. F-Droid-вариант не использует self-update.
- Секреты в манифестах отсутствуют (только публичные версии, SHA-256, публичные URL GitHub Releases). Конфигурация VPS, пароли, токены, базы данных и приватные ключи не публикуются.


## 10. Addendum — Relay 1.0.1 / Android 4.5.5 / Desktop 8.7

- Устранена утечка WSS-соединений на Relay (закрытые соединения не удалялись из `online`, приводя к `too_many_connections`); исправление не ослабляет TLS/E2EE/авторизацию.
- Клиенты теперь явно показывают `too_many_connections`/ошибки авторизации, корректно переподключаются после временного `admin_disconnect` и ждут `hello` перед Relay-синхронизацией; E2EE-проверки и подтверждение Remote-сеанса не изменены.
- QA-сборка Android (`-PfluxshellQa=true`, `com.fluxshell.qa`) использует отдельный applicationId и тестовый ключ, не затрагивает основное приложение и релизный сертификат; в релиз не входит.
