set -eu
export LC_ALL=C
target=1.46.0+really1.45.0-18
expected=259dc433da8cf0b530a177722a61eb6aefbcc603130b7aae3c14f88ce526c39c
fail(){ echo "[FluxShell] $*" >&2; exit 1; }
[ "$#" -eq 1 ] || fail "Package path required"
deb="$1"
[ -f "$deb" ] || fail "Package missing"
actual=$(sha256sum < "$deb") || fail "Checksum unavailable"
[ "${actual%% *}" = "$expected" ] || fail "Checksum mismatch"
query(){ dpkg-query -W -f='${Status} ${Version}' termux-tools; }
state=$(query) || fail "Cannot read package database"
case "$state" in
  "install ok installed "*) installed=${state#install ok installed };;
  *) fail "Package is held or not fully installed";;
esac
if dpkg --compare-versions "$installed" ge "$target"; then echo "[FluxShell] Package already up to date"; exit 0; fi
dpkg --compare-versions "$installed" lt "$target" || fail "Invalid package version"
audit=$(dpkg --audit 2>&1) || fail "Package audit failed"
[ -z "$audit" ] || fail "Package database requires attention"
dpkg --no-act --refuse-downgrade --force-confold --install "$deb" || fail "Package preflight failed"
dpkg --refuse-downgrade --force-confold --install "$deb" || fail "Package update failed"
state=$(query) || fail "Cannot verify installed package"
case "$state" in "install ok installed "*) installed=${state#install ok installed };; *) fail "Package not fully installed";; esac
dpkg --compare-versions "$installed" ge "$target" || fail "Version verification failed"
audit=$(dpkg --audit 2>&1) || fail "Final package audit failed"
[ -z "$audit" ] || fail "Final package audit requires attention"
echo "[FluxShell] MIGRATION COMPLETE"
