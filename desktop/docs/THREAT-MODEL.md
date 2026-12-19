# FluxShell Remote & Sync 2.0 — Threat model

## Assets
1. SSH credentials (passwords, key passphrases, key metadata, private keys on disk).
2. Synced profiles, ProxyJump chains, tmux session names, terminal/theme settings.
3. Remote-control content: screen frames, keyboard/mouse input, clipboard, files, terminal I/O, process/power commands.
4. Device identities (signing + key-agreement private keys) and the trusted-device list.
5. Relay account credentials, MFA secrets, device tokens, relay database, audit log.

## Trust boundaries and assumptions
- End-user devices are trusted while their private keys stay inside DPAPI (Windows, CurrentUser) or Android Keystore.
- The Relay is **untrusted** for confidentiality and authenticity of payloads. It may be honest-but-curious or fully compromised (database, logs, admin, code). It is trusted only for availability and for enforcing account/device authorization at the routing layer.
- The LAN is untrusted (hostile Wi-Fi). Direct mode still uses TLS 1.2+ with pinned device keys and the same E2EE envelopes.
- OS and update channel are trusted; we do not claim protection against a compromised endpoint or a malicious OS/administrator on that endpoint.
- Users are responsible for verifying pairing codes / SAS fingerprints out-of-band.

## Adversaries and mitigations

| Threat | Mitigation |
|---|---|
| Passive network eavesdropper | TLS 1.2+ (LAN: cert pinned to device signing key; Relay: WebPKI validation) **and** E2EE envelope (ephemeral ECDH P-256 + HKDF-SHA256 + AES-256-GCM). |
| Compromised Relay / malicious Relay admin | Relay only sees account metadata, routing IDs, sizes and opaque ciphertext. Private keys never leave endpoints. Payload keys come from endpoint ECDH; relay cannot derive them. Relay cannot forge E2EE envelopes (ECDSA signatures by pinned device key). Remote permission grants are enforced on the managed device itself, never by Relay. |
| Relay substituted (MITM on self-hosted URL) | Clients validate HTTPS certificates against system trust stores; paired device identities are pinned, so a fake Relay cannot produce valid envelopes or pairing ACKs. Users can pin a self-hosted CA. |
| Replay of captured envelopes | Envelope `id` (128-bit), `ts`, per-direction `seq`; receiver keeps a seen-id set and sliding sequence window persisted across restarts; sync offers/acks are idempotent by message ID, commands are not. |
| Device impersonation | Pairing binds sign+kex public keys to a mutual-confirmation SAS; all envelopes signed with ECDSA P-256 and verified against pinned keys. Unknown/revoked devices rejected before decryption. |
| Relay admin impersonating a device | No device private keys or tokens for other devices are readable (tokens stored as SHA-256 hashes); admin cannot mint envelopes that pass signature verification. Admin can revoke/deny service (availability) — documented residual risk. |
| Offline brute force of stolen laptop/phone | Signing/kex private keys protected by Windows DPAPI (CurrentUser) / Android Keystore; sync data at rest uses the same OS protection. Weak user passwords remain a risk for Relay accounts (scrypt + lockout + optional MFA). |
| Brute force of pairing code | 6-digit code, 5-minute TTL, single use, 5 attempts max, rate-limited per IP/device; mutual SAS confirmation. |
| Malicious peer with sync permission trying remote control | Sync permission does not imply remote permission. Remote grants are per-device, per-capability and disabled by default. |
| Unattended access abuse | Unattended mode disabled by default, must be enabled manually by the owner, has time window + expiry, separate verification code, visible indicator, can be revoked instantly. |
| Secret leakage via logs/DB | Relay stores only opaque payloads in mailbox (TTL ≤ configured retention), audit events carry IDs not secrets, tokens hashed, no payload logging. App logs never include passwords/passphrases/tokens. |
| Mass deletion by buggy/malicious sync peer | Tombstones must be newer than the record; mass-deletion guard (`> 50%` and `> 3` deletions in one sync) pauses the merge and requires explicit user confirmation on the receiving device. |
| Downgrade to v1 (no E2EE of secrets) | v1 pairing records have no v2 keys; v2 client refuses secret categories to v1 peers and shows a warning before any legacy pairing is accepted. Protocol version is authenticated inside envelope AAD. |
| Compromised Relay database backup | Contains scrypt hashes, hashed tokens, opaque ciphertext with TTL; no plaintext secrets. Restore procedure keeps file permissions 0600. |
| Key compromise / rotation | Per-device rotation generates new sign+kex keys and a signed rotation record; peers must re-confirm SAS or verify rotation signature; revocation removes trust and closes sessions. |

## Out of scope / explicit non-goals
- Hiding the fact that a device talks to the Relay (metadata: IP, timing, sizes).
- Coercion, endpoint malware, keyloggers, memory scraping on endpoints.
- Security of SSH servers themselves, or of AI provider API keys beyond keeping them local by default.
- "Unbreakable" claims: no system is absolutely secure.

## Relay compromise simulation
Automated test (`relay/tests/relay.test.mjs`) simulates an admin who dumps the SQLite DB, audit log and mailbox rows: asserts no plaintext marker, password, token or MFA secret appears; additionally the E2EE test confirms a Relay that swaps/replays/forges an envelope is rejected by the endpoint verifier.
