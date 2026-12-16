#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
dest=app/src/main/cpp/bootstrap-aarch64.zip
expected=5a499ec8d5e1b8b4771586e663bac098e8c9f2eab0c672947986ead6b9ad374f
url=https://github.com/FluxShell/fluxshell-releases/releases/download/v0.1.0-alpha.3.4/bootstrap-aarch64.zip
check() { printf "%s  %s\n" "$expected" "$1" | sha256sum -c -; }
if [ -e "$dest" ]; then check "$dest"; exit 0; fi
tmp=$(mktemp "${dest}.XXXXXX")
cleanup() { rm -f -- "$tmp"; }
trap cleanup EXIT
curl --fail --location --proto "=https" --proto-redir "=https" --retry 3 --output "$tmp" "$url"
check "$tmp"
mv -- "$tmp" "$dest"
