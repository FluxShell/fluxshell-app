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
