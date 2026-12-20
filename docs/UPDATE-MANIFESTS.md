# FluxShell Update Manifests

Base URL: `https://fluxshell.github.io/fluxshell-repository/` (project GitHub Pages of `FluxShell/fluxshell-repository`).

## Channels

- `alpha` — prerelease builds: Android `0.1.0-alpha.4.5.5` (versionCode 30), Windows `0.1.0-alpha.8.7`.
- `stable` — stable builds only; currently `available: false` for both platforms (no stable release yet). Stable manifests never reference prerelease artifacts.

## Android (`FluxUpdater`, backward compatible)

- `app-update.json` — legacy endpoint read by existing app builds (`schema: 1`, `packageName: "com.fluxshell"`, `channel: "alpha"`, `versionCode`, `versionName`, `size`, `sha256`, `notes`; extra fields `url`, `releaseUrl`, `available`, `publishedAt` are ignored by old parsers). Updated to versionCode 30 / `0.1.0-alpha.4.5.5`.
- Legacy manifests without `schema`/`packageName` remain parseable for checking but cannot authorize an update (`Legacy manifest cannot authorize an update`).
- `app-update-alpha.json` — same as alpha endpoint; `app-update-stable.json` — stable channel (`available: false`).
- APK URL is derived as `https://github.com/FluxShell/fluxshell-releases/releases/download/v<versionName>/FluxShell-<versionName>-arm64.apk`; `FluxUpdater` verifies size, SHA-256, package name, versionCode/versionName and signing certificate before offering install. Installation requires user confirmation.
- F-Droid builds (`-PfluxshellFdroid=true`) set `FLUX_SELF_UPDATE=false` and never download/install APKs.

## Windows Desktop (`UpdateService`)

- `desktop-update-alpha.json`, `desktop-update-stable.json`, legacy alias `desktop-update.json`.
- Fields: `schema` (1), `product` (`FluxShell.Desktop`), `channel` (`alpha`|`stable`), `available`, `version`, `url` (official GitHub Releases URL), `releaseUrl`, `sha256`, `size`, `notes`, `publishedAt`.
- Client fetches only over HTTPS from the official manifest prefix without redirects, validates all fields and official URL prefixes, compares versions (stable > prerelease), downloads only on user request, verifies exact size and SHA-256, and never installs automatically. Authenticode presence is reported; alpha installers are unsigned, so SHA-256 is the authenticity check.

## Index

`update-channels.json` lists channels and manifest paths for website and clients.
