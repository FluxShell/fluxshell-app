#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}"
NDK="${1:-$SDK/ndk/29.0.14206865}"
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
OUT="${2:-$ROOT/app/src/main/jniLibs/arm64-v8a/libflux-askpass.so}"
SRC="$ROOT/app/src/main/cpp/flux-askpass.c"
test -x "$BIN/aarch64-linux-android21-clang"
mkdir -p "$(dirname "$OUT")"
test ! -L "$OUT"
TMP="$(mktemp "$(dirname "$OUT")/.flux-askpass-XXXXXX")"
trap 'rm -f -- "$TMP"' EXIT
"$BIN/aarch64-linux-android21-clang" -std=gnu11 -Wall -Wextra -Werror -Os -fPIE -pie -fstack-protector-strong -Wl,-z,relro,-z,now "$SRC" -o "$TMP"
"$BIN/llvm-readelf" -h "$TMP" | grep -E "Machine:.*AArch64"
"$BIN/llvm-readelf" -lW "$TMP" | grep -F "/system/bin/linker64"
chmod 755 "$TMP"
if test -e "$OUT"; then cmp -s "$TMP" "$OUT" || { echo "STOP: Existing binary differs"; exit 1; }; else mv -- "$TMP" "$OUT"; fi
echo "FLUX ASKPASS BUILD: PASS"
