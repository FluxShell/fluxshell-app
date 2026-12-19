# FluxShell Sync Protocol v1

FluxShell Desktop `0.1.0-alpha.7.2` pairs devices over the local network without a cloud account.

## Transport and identity

- TLS 1.2 over TCP (default sync port `47821`, fallback ephemeral port). UDP `47820` is used only for LAN discovery.
- Each installation keeps an ECDSA P-256 identity key protected with Windows DPAPI in `<state-dir>/sync/identity.dat`.
- The TLS certificate is self-signed from that key; devices pin the SHA-256 SPKI fingerprint (`16` hex chars displayed as the short fingerprint).
- Requests are newline-delimited JSON, one request/response per TLS connection. Pairing and sync messages are signed with the device ECDSA key.
- Private SSH keys, passwords, passphrases and API keys are never included in sync payloads.

## Pairing

1. Device B shows a 6-digit one-time code (5 minute TTL) and QR URI:
   `fluxshell://pair?h=<host>&p=<port>&c=<code>&f=<short-fingerprint>`.
2. Device A sends:
   `{op:"pair", deviceId, deviceName, publicKey, code, nonce, signature}` where
   `signature = ECDSA("fluxshell-pair-v1\n<code>\n<deviceId>\n<publicKey>\n<nonce>")`.
3. Device B verifies the code and signature, stores A's public key as trusted, rotates the code and replies with
   `{ok, serverDeviceId, serverDeviceName, serverPublicKey, nonce, serverSignature}`.
4. A verifies that `serverPublicKey` matches the TLS certificate SPKI (and the QR fingerprint when present), and verifies
   `signature = ECDSA("fluxshell-pair-ack-v1\n<code>\n<clientId>\n<serverId>\n<serverPublicKey>\n<nonce>")`.
5. A stores B in its trusted device list. Subsequent sync requests from A are accepted by B only while A's device id and key remain trusted.

## Synchronisation

Device A sends:
`{op:"sync", deviceId, publicKey, nonce, timestamp, signature, payload}`

- `signature = ECDSA("fluxshell-sync-v1\n<deviceId>\n<nonce>\n<timestamp>\n<SHA256(payload-json)>")`.
- Server rejects unknown/untrusted keys, stale timestamps (>10 min), replayed nonces and invalid signatures.
- Payload contains sanitized profiles (key paths, passwords and passphrases removed), deletion tombstones with timestamps, and compatible settings (default shell, font size, delete confirmation).
- Server merges deterministically (newest `UpdatedAt` wins; equal timestamps are resolved lexicographically and counted as conflicts; tombstones newer than a profile remove it), applies the merge and returns the merged payload signed with:
  `fluxshell-sync-response-v1\n<serverDeviceId>\n<clientDeviceId>\n<nonce>\n<timestamp>\n<SHA256(payload-json)>`.
- Client verifies the response signature with the pinned server key, merges it locally and records the result in sync history. Revoking trust removes the device from the trusted store, rejecting further requests.

## Android compatibility

The wire format is intentionally language-neutral (TLS + ECDSA P-256 + JSON). A matching Android sync module must use the same canonical strings, key encoding (SPKI) and payload schema. The Android module was not added to the mobile project in this iteration; this document defines the contract for that follow-up.
