# Licences / Лицензии компонентов и зависимостей

| Component / Компонент | Licence / Лицензия | Notes |
|---|---|---|
| FluxShell Android (based on Termux app) | GPL-3.0-only with documented exceptions (`LICENSE.md`, `termux-shared/LICENSE.md`) | Terminal Emulator for Android code: Apache-2.0; see `LICENSE.md` |
| FluxShell Desktop (C#/WPF) | GPL-3.0-only (`desktop/LICENSE.md`) | No third-party NuGet packages added; uses .NET 10 / WPF (MIT), OpenSSH client, ConPTY |
| FluxShell Relay (Node.js) | GPL-3.0-only (`relay/LICENSE.md`) | Zero npm dependencies; Node.js runtime (MIT), SQLite via `node:sqlite` (public domain), Docker image Node 24 (MIT); Caddy image (Apache-2.0) |
| ZXing core (`com.google.zxing:core:3.5.3`, Android) | Apache-2.0 | QR generation/scanning |
| AndroidX / Material / Jetpack (Android) | Apache-2.0 | Existing Termux/FluxShell dependencies |
| JCraft JSch fork (`com.jcraft.jsch`, Android) | BSD-style (see source headers) | SSH/SFTP |
| BouncyCastle (`org.bouncycastle`, if bundled by Android build) | MIT-style Bouncy Castle licence | Existing dependency |
| FLUX bootstrap packages (`app/src/main/assets/flux-migration`, Termux tools) | GPL-3.0 / individual package licences | Generated from FluxShell package sources, see `docs/fdroid/` |
| Inno Setup (build tool only, not distributed in source) | Inno Setup License | Used to compile `Setup.exe` |

FluxShell does not bundle any proprietary AI provider SDKs or API keys. Codex, OpenCode and model providers are installed and licensed separately by the user.
FluxShell не включает проприетарные SDK AI-провайдеров и API-ключи; Codex, OpenCode и модели устанавливаются и оплачиваются пользователем отдельно.
