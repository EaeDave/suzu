#!/usr/bin/env bash
# Two databases syncing through the real server: the Go server
# (server/cmd/suzu-server) on a free port with a throwaway SQLite file, both
# gone after.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
server_pid=""
cleanup() {
  [[ -n "$server_pid" ]] && kill "$server_pid" 2>/dev/null || true
  rm -rf "$tmp"
}
trap cleanup EXIT

(cd "$root/server" && go build -o "$tmp/suzu-server" ./cmd/suzu-server)

port="$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
token="sync-test-$$-token"
SUZU_DB="$tmp/server.db" SUZU_TOKEN="$token" PORT="$port" \
  "$tmp/suzu-server" >"$tmp/server.log" 2>&1 &
server_pid=$!
for _ in $(seq 60); do
  curl -sf "http://127.0.0.1:$port/health" >/dev/null 2>&1 && break
  sleep 0.25
done

test_qml="$tmp/SyncTest.qml"
sed -e "s|@ROOT@|$root|g" -e "s|@URL@|http://127.0.0.1:$port|g" -e "s|@TOKEN@|$token|g" "$root/tests/SyncTest.qml.in" >"$test_qml"

output="$(XDG_DATA_HOME="$tmp/data" timeout 60 quickshell --no-color --path "$test_qml" 2>&1 || true)"
if [[ "$output" != *"sync-test: ok"* ]]; then
  printf '%s\n' "$output" >&2
  printf -- '--- server log ---\n' >&2
  cat "$tmp/server.log" >&2
  exit 1
fi
printf '%s\n' 'sync-test: ok'
