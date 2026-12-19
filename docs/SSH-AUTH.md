# FluxShell Desktop 0.1.0-alpha.7.2 — SSH authorization

## Diagnostic findings (0.1.0-alpha.7)

1. **Askpass could not be invoked by the built application.** `SshClient.ConfigureAskPass` pointed `SSH_ASKPASS` at `FluxShell.Desktop.exe`, but `App.OnStartup` only entered askpass mode when the literal `--askpass` argument was present. OpenSSH invokes askpass with the prompt as an argument, so the process started the normal GUI instead of returning a secret.
2. **Passphrase was never supplied.** Profiles had `EncryptedPassphrase`, but the profile dialog had no passphrase field and askpass only read `EncryptedPassword`. Encrypted OpenSSH keys therefore could not be used by SFTP, monitoring, Flux AI or the terminal.
3. **`BatchMode=yes` disabled askpass.** Noninteractive connections set `BatchMode=yes`, which makes OpenSSH refuse password and passphrase prompts, including askpass prompts. Stored passwords and protected keys could not work in SFTP/monitoring/AI.
4. **ProxyJump shared one identity list.** Jump and target keys were passed as CLI `-i` options; OpenSSH applies those to both hosts. Stale key paths were also kept when switching a profile to password/agent mode. Separate bastion credentials and an agent target (or vice versa) were unreliable.
5. **Key selection and public-key import were incomplete.** The profile dialog only offered a raw file picker. Imported encrypted keys without a `.pub` had no public key shown/copyable, and switching auth modes did not clear unused key/password fields.
6. **Askpass could not choose between prompt types or hops.** A single password was returned for every prompt, so target password, jump password, target key passphrase and jump key passphrase were mixed.

## Implementation

- **Separate fields and storage.** `EncryptedPassword` holds the SSH server password and `EncryptedPassphrase` holds the private-key passphrase. Both are encrypted with Windows DPAPI `CurrentUser` (`SecretProtector`). The profile dialog has separate password/passphrase panels and `Запомнить пароль` / `Запомнить парольную фразу` toggles. Unchecked secrets stay only in the in-process `SessionSecretStore` and disappear on restart.
- **Profile dialog.** Key mode shows the identity file, a picker for keys from the FluxShell SSH center, the key passphrase field and remember toggle. Password mode shows only the SSH server password field and remember toggle. Agent mode uses the SSH Agent/default keys.
- **Askpass helper.** `FLUXSHELL_ASKPASS=1` switches the application executable into askpass mode (`SshCredentialResolver.RunAskPass`). The per-connection credential map is serialized and DPAPI-protected in `FLUXSHELL_ASKPASS_PAYLOAD` and never written in plaintext. Prompt matching separates `Enter passphrase for key '...'` (by normalized key path) from password prompts (by `user@host` for jump/target). Host-key confirmation prompts are never answered automatically.
- **Per-hop OpenSSH config.** `SshCommand.BuildLaunch` writes a short-lived config with independent `Host` blocks for the target and ProxyJump bastion: hostname, user, port, StrictHostKeyChecking, dedicated known_hosts, timeout/keepalive and auth mode/key path. `ProxyJump <alias>` resolves the jump block with its own credentials. No `StrictHostKeyChecking=no` is ever emitted. `BatchMode=yes` is used only when no stored/transient secret is available; when askpass is active, `NumberOfPasswordPrompts=1` is used instead.
- **Host-key safety in interactive mode.** Askpass is forced for an interactive terminal only when all hosts in the chain are already present in FluxShell's `known_hosts`. Otherwise the normal terminal prompt handles host-key confirmation and credentials.
- **Key service.** Protected and unprotected OpenSSH private keys are imported by copying into the FluxShell key directory (source files are never modified). The OpenSSH container parser reads the cipher state and embedded public key blob, so encrypted keys expose their public key even without a `.pub` file. ACLs restrict imported private keys to the current user.
- **All transports.** Terminal (ConPTY environment injection), SFTP, monitoring (`SshRunner`), transfers/editor (`SftpClient`) and Flux AI remote Codex/OpenCode (`RemoteSshStartInfo`) all use the same launch/config/askpass pipeline.
- **ConPTY.** Child environments are passed as a Unicode environment block so `SSH_ASKPASS*` variables reach the terminal's OpenSSH process. Standard handles use the pseudoconsole explicitly and output is drained before closing the pseudoconsole.

## Verification

- Unit/regression checks in `tests/Program.cs`: auth-mode and per-hop config generation, `ssh -G` resolution, askpass prompt routing, DPAPI payload protection, protected/unprotected key import and source immutability, legacy alpha.7 profile loading, sync sanitization, lifecycle/ConPTY.
- Real isolated SSH tests (`temp/checks-live-auth.log` / `installer/qa/alpha7.1-ssh-auth/`):
  - OpenSSH target with protected and unprotected test keys;
  - OpenSSH bastion with a different protected key;
  - password-auth bastion (direct-tcpip forwarding) + target protected key;
  - password-auth target server;
  - Windows SSH Agent direct, agent target with key-file bastion, agent bastion with key-file target;
  - terminal, SFTP upload/download, monitoring `/proc` sampling and Flux AI remote SSH startup for each mode;
  - DPAPI persistence and reconnect from a fresh process after restart;
  - no plaintext secret in `desktop.json`; no source key modified.
