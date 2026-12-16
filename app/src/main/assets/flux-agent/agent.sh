set -eu
umask 077
D="$HOME/.ssh/fluxshell-agent"
export SSH_AUTH_SOCK="$D/agent.sock"
case "${1:-status}" in
start) mkdir -p "$D"; test ! -L "$D"; chmod 700 "$D"; command -v flock >/dev/null || { echo "flock unavailable"; exit 1; }
command -v timeout >/dev/null || exit 1
L="$D/agent.lock"
test ! -L "$L"
if [ -e "$L" ]; then test -f "$L"; fi
exec 9>>"$L"
flock -n 9 || { echo "Agent already running"; exit 1; }
test ! -L "$SSH_AUTH_SOCK"
if [ -e "$SSH_AUTH_SOCK" ]; then
 test -S "$SSH_AUTH_SOCK"
 R=0
 M=$(LC_ALL=C timeout 3 ssh-add -l 2>&1) || R=$?
 test "$R" -eq 2
 test "$M" = "Error connecting to agent: Connection refused"
 rm -- "$SSH_AUTH_SOCK"
 echo "Stale socket recovered"
fi
 exec ssh-agent -D -a "$SSH_AUTH_SOCK" -t 900;;
status)
 R=0
 LC_ALL=C timeout 3 ssh-add -l >/dev/null 2>&1 || R=$?
 case "$R" in
 0) echo AGENT_READY_WITH_KEYS;;
 1) echo AGENT_NO_VISIBLE_KEYS;;
 2) echo AGENT_UNAVAILABLE;;
 *) echo AGENT_STATUS_UNKNOWN;;
 esac;;
list) exec ssh-add -l;;
add|remove)
 name=${2-}
 case "$name" in ""|[!A-Za-z0-9_]*|*[!A-Za-z0-9_.-]*|*.pub) exit 2;; esac
 test "${#name}" -le 64
 key="$HOME/.ssh/$name"
 test -f "$key" && test ! -L "$key" || exit 2
 if [ "$1" = add ]; then exec ssh-add -t 900 "$key"; else exec ssh-add -d "$key"; fi;;
clear) exec ssh-add -D;;
lock) exec ssh-add -x;;
unlock) exec ssh-add -X;;
*) exit 2;;
esac
