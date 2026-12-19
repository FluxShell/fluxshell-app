# FluxShell Remote & Sync 2.0 — Architecture

## Components
1. **FluxShell Relay** (`relay/`, Node.js 24+, own repo/folder, Docker Compose: `relay` + `caddy`).
   - Identities: accounts (scrypt), optional TOTP MFA, invitations, registration modes, per-user limits.
   - Device channel: WSS `/ws/device`, device tokens (hashed at rest), outbound-only connections (NAT/CGNAT friendly).
   - Opaque store-and-forward mailbox (TTL, quotas) + live routing. Never sees plaintext or keys.
   - Admin REST + single-page admin UI (users, limits, invites, devices, stats, audit, disconnect/revoke, backup).
   - SQLite (`node:sqlite`) in WAL mode on a private volume, non-root container, read-only rootfs, resource limits.
2. **FluxShell Desktop** (`0.1.0-alpha.8.0`, WPF net10.0-windows).
   - `Services/E2ee.cs` — v2 identity (DPAPI), envelope seal/open, replay guard, SAS, test-vector hooks.
   - `Services/Sync2.cs` — SyncItem model, merge/conflicts/tombstones/mass-deletion guard, DPAPI secret re-protection, legacy v1 migration.
   - `Services/RelayClient.cs` — Relay REST auth + `ClientWebSocket` device channel with auto-reconnect; LAN TLS envelope channel.
   - `Services/SyncV2Runtime.cs` — orchestrates transport selection (LAN → Relay), auto/intervall/on-change sync, stats, history, conflict storage.
   - `Services/RemoteHost.cs` — opt-in host: GDI screen capture + JPEG, SendInput injection, ConPTY terminal, file transfer, process/monitoring/power, on-device confirmation + visible indicator + permissions.
   - `Services/RemoteClient.cs` — viewer: connects to LAN/Relay, displays frames, sends input/control, file transfer, terminal, stats.
   - Views: `DevicesView` (device center with pairing, permissions, history), `SyncView` (Sync 2.0), `ServerView` (server connection modes), `RemoteView` (Remote host/control UI), `SecurityView` integrated in Settings/Devices.
3. **FluxShell Android** (`0.1.0-alpha.4.5.0`, versionCode 25, Java).
   - `FluxE2ee.java` — v2 identity/crypto (Android Keystore-protected, software-testable core), replay guard.
   - `FluxRelayClient.java` + `FluxWsClient.java` — Relay REST + WebSocket over TLS (default trust manager, hostname verification).
   - `FluxSync2*.java` — Sync 2.0 store/merge/merge-guard/secret store integration, transport selection, profile merge.
   - `FluxRemote*.java` — remote controller UI (view frames, gestures, mouse/keyboard, clipboard, files, terminal, monitoring) and host permission/confirmation model. Android-as-host capture is not enabled (separate review required by requirements).
   - Existing SSH/SFTP/tmux/AI/terminal functionality untouched; new screens are additive cards in Home/Settings.

## Data preservation
- Existing state files/schemas remain readable. New fields are additive with defaults. v2 stores separate files (`sync/v2-*.json`) and never rewrites v1 identity or v1 payloads unless migration is confirmed.
- Profile secrets stay in existing fields (`EncryptedPassword`, `EncryptedPassphrase` DPAPI blobs on Desktop); secrets travel only as plaintext inside E2EE envelopes and are re-protected on arrival.
- Android existing SharedPreferences/files untouched; v2 data in new files.

## Transport and mode selection
`ConnectionMode` ∈ `lan`, `cloud`, `selfhosted`, `auto`; `RelayUrl` (HTTPS), `RelayAccount` (username; tokens in DPAPI/Keystore). AUTO order: direct LAN (discovered + last known) → configured relay; never official cloud unless mode is `cloud` or `auto` with `AllowCloudInAuto` explicitly enabled.

## Security invariants
- Remote disabled by default; per-device permissions; on-device confirmation per session; sync permission ≠ remote permission.
- Relay stores no plaintext and has no decryption capability; admin cannot act as a device.
- No secrets in source/config templates; deploy script generates `.env` (0600). Keystore/signing passwords are never stored or printed.
