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

Public package source snapshot: https://github.com/FluxShell/fluxshell-packages/tree/68f010f804b042b07256fbdbd9e8a27992721139

## Alpha 3.5 provenance correction

The embedded termux-tools r17 checksum has been verified against the published APK and source snapshot. The embedded flux-ssh script matches the supplied package source. Revision 17 remains a local repack, not an independently reproduced package build. Full source reproducibility remains unverified.

The historical package source branch contains all 10670 archived files, with two line-ending normalizations and 231 additional historical files. Independent package rebuild remains pending.

## Native helper compilation

Run `bash scripts/build-flux-askpass.sh` before assembling the F-Droid variant. Repeated local native builds are byte-identical. The rebuilt helper differs from the published Alpha 3.5 helper. APK reproducibility and Android runtime validation remain pending.
