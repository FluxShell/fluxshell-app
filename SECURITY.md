# Security Policy / Политика безопасности

## Reporting a vulnerability / Сообщение об уязвимости
Please do not open a public issue for security problems. Report them privately to the FluxShell maintainers via GitHub Security Advisories in this repository ("Security" → "Report a vulnerability"). Include affected component (Android/Desktop/Relay), version, reproduction steps and impact. Do not include real passwords, private keys, tokens or personal data — use isolated test data.
Не открывайте публичные issue для уязвимостей. Используйте приватные GitHub Security Advisories этого репозитория и только изолированные тестовые данные.

## Supported versions / Поддерживаемые версии
Only the latest alpha releases of Android (`0.1.0-alpha.4.5.4`), Desktop (`0.1.0-alpha.8.3`) and Relay (`1.0.0`) receive security fixes. Older alphas are unsupported.

## Security model / Модель безопасности
- **E2EE:** Sync 2.0 and FluxShell Remote use protocol v2 envelopes (ECDSA P-256, ECDH P-256 + HKDF-SHA256, AES-256-GCM); keys are separated per purpose (`sync`/`remote`/`control`/`pair`). Relay and network attackers see opaque ciphertext and metadata only.
- **Key storage:** Windows DPAPI (CurrentUser); Android Keystore-wrapped device keys and protected credential storage; no plaintext secrets in logs or state.
- **Pairing:** one-time 6-digit code with 5-minute TTL and attempt limits; mutual SAS confirmation (3+3 digits); SAS mismatch rejects pairing; requests correlated by a signed `pid`; unknown or revoked devices are rejected.
- **Remote:** disabled by default; per-device permissions (screen, input, terminal, files, clipboard, programs, power, monitoring); every session requires confirmation on the managed PC; visible indicator and immediate disconnect; unattended access is not available; no UAC bypass, privilege escalation, hidden capture or AV tampering.
- **Relay:** scrypt password hashes, TOTP MFA, brute-force lockout, hashed tokens, per-user limits, opaque mailbox with TTL, non-root container. Relay administrators cannot decrypt user data or control user devices.
- **No secrets in source:** real passwords, API keys, tokens, private keys, keystores/signing passwords, server secrets, `.env` files with real values, user profiles, databases, DPAPI blobs, device identities, backups, test private keys and agent logs must never be committed. Configuration templates use placeholders only; deployment secrets are generated on the server.

## Scope and limitations / Область и ограничения
This is pre-release alpha software. No system is absolutely secure; independent audits and real-device tests are pending. Known limitations are listed in the README and `docs/SECURITY-REPORT.md` (for example: no physical Android device test, Relay-over-internet/WSS not exercised, Docker/Caddy runtime not tested in the development environment, metadata leakage to Relay, endpoint compromise is out of scope).

Details: [`docs/SECURITY-REPORT.md`](docs/SECURITY-REPORT.md), [`docs/THREAT-MODEL.md`](docs/THREAT-MODEL.md), protocol: [`docs/SYNC-PROTOCOL-V2.md`](docs/SYNC-PROTOCOL-V2.md).
