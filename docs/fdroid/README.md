# FluxShell F-Droid build

License: GPL-3.0-only, with documented component exceptions.
Architecture: arm64-v8a.
Requirements: Java 21, Android SDK 36 and the configured Android NDK.

Build unsigned release:
./gradlew -PfluxshellFdroid=true :app:assembleRelease

The F-Droid configuration disables application self-update checks. APK downloading and installation have been removed from both configurations.

Bootstrap inventory: 94 packages. All 407 ELF files match local DEB payloads by SHA-256.
This verifies binary correspondence, not independent source reproducibility.
Independent build verification and public source provenance remain pending.

Before building, run: `bash scripts/fetch-flux-bootstrap.sh`.

The bootstrap is retrieved from the pinned Alpha 3.4 release and verified against SHA-256.

Public package source snapshot: https://github.com/FluxShell/fluxshell-packages/tree/3b5fa615a6f4a342b34e4b2318a7962e23c1c7bb

## Alpha 4.5.3 update (Android 0.1.0-alpha.4.5.3, versionCode 28)

- Source tree updated to the current FluxShell Android application (SSH/SFTP/tmux, Flux AI, Sync 2.0 E2EE, FluxShell Remote client, built-in offline help). Root structure (`app/`, `fastlane/`, `gradle/`, `terminal-emulator/`, `terminal-view/`, `termux-shared/`) is unchanged for F-Droid.
- F-Droid build: `./gradlew -PfluxshellFdroid=true :app:assembleRelease`. With `fluxshellFdroid=true`, `BuildConfig.FLUX_SELF_UPDATE` is `false`: in-app self-update checks/downloads are disabled (the earlier statement that APK downloading is removed from both configurations is superseded — the regular build keeps optional self-update UI, the F-Droid build disables it).
- Before building run `bash scripts/fetch-flux-bootstrap.sh` (pinned archive, SHA-256 verified, `*.zip` is git-ignored) and optionally `bash scripts/build-flux-askpass.sh` (native `libflux-askpass.so`). The earlier alpha 3.5 provenance notes and `binaries.sha256` below describe the 3.5 snapshot; update binary hashes for a new F-Droid release only after F-Droid itself builds it.
- The signed APK attached to GitHub Releases (`FluxShell-0.1.0-alpha.4.5.3-arm64.apk`) is signed with the existing FluxShell release certificate (SHA-256 `ac3a688b867bce138ab9c43140e28a850919b8d44eca7bf1106920581e8b555f`), not with the F-Droid key; F-Droid builds and signs its own APK from this source tree.
- Security: the historical Termux public test keystore (`app/testkey_untrusted.jks`) is no longer part of the source tree; no real keystore, signing password, API key or private key is stored in the repository.

## Alpha 4.5.4 update (Android 0.1.0-alpha.4.5.4, versionCode 29)

- Root structure (`app/`, `fastlane/`, `gradle/`, `terminal-emulator/`, `terminal-view/`, `termux-shared/`) is unchanged for F-Droid; source tree contains the `https_required` Relay URL fix (URL saved before sign-in, empty URL reports `relay_not_configured`, non-standard HTTPS ports supported).
- F-Droid build: `./gradlew -PfluxshellFdroid=true :app:assembleRelease` (disables in-app self-update via `FLUX_SELF_UPDATE=false`). Before building run `bash scripts/fetch-flux-bootstrap.sh` and optionally `bash scripts/build-flux-askpass.sh`.
- The GitHub Releases APK `FluxShell-0.1.0-alpha.4.5.4-arm64.apk` (versionCode 29) is signed with the existing FluxShell release certificate (SHA-256 `ac3a688b867bce138ab9c43140e28a850919b8d44eca7bf1106920581e8b555f`, v1/v2/v3), not with the F-Droid key; F-Droid builds and signs its own APK from this source tree. No keystore, signing password or other secret is included.


## Update manifests and F-Droid

- F-Droid builds use `-PfluxshellFdroid=true` (`FLUX_SELF_UPDATE=false`): in-app update checks/downloads are disabled and the app never installs APKs from the update manifest.
- The release build's update endpoint `https://fluxshell.github.io/fluxshell-repository/app-update.json` remains schema 1 and points to Android `0.1.0-alpha.4.5.4` (versionCode 29); explicit alpha/stable channels are in `app-update-alpha.json`, `app-update-stable.json` and `update-channels.json` (see `docs/UPDATE-MANIFESTS.md`).


## Alpha 4.5.5 update (Android 0.1.0-alpha.4.5.5, versionCode 30)

- F-Droid-compatible root structure is unchanged; sources include Relay client error/reconnect fixes. F-Droid build: `./gradlew -PfluxshellFdroid=true :app:assembleRelease` (self-update disabled). QA builds use `-PfluxshellQa=true` (separate `com.fluxshell.qa` applicationId) and are not intended for F-Droid.
- GitHub Releases APK `FluxShell-0.1.0-alpha.4.5.5-arm64.apk` is signed with the existing FluxShell release certificate (`ac3a688b…b555f`, v1/v2/v3), not with the F-Droid key. No keystore or password is included.
