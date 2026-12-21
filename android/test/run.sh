#!/usr/bin/env bash
# The app's JVM tests with the sync server up: the Go server
# (server/cmd/suzu-server) on a free port with a throwaway SQLite file, both
# gone after.
# Arguments are Gradle tasks (default: test), e.g. test/run.sh test lint assembleDebug.
set -euo pipefail

android="$(cd "$(dirname "$0")/.." && pwd)"
root="$(dirname "$android")"
tmp="$(mktemp -d)"
server_pid=""
cleanup() {
  [[ -n "$server_pid" ]] && kill "$server_pid" 2>/dev/null || true
  rm -rf "$tmp"
}
trap cleanup EXIT

(cd "$root/server" && mise x -- go build -o "$tmp/suzu-server" ./cmd/suzu-server)

port="$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
token="android-test-$$-token"
SUZU_DB="$tmp/server.db" SUZU_TOKEN="$token" PORT="$port" \
  "$tmp/suzu-server" >"$tmp/server.log" 2>&1 &
server_pid=$!
for _ in $(seq 60); do
  curl -sf "http://127.0.0.1:$port/health" >/dev/null 2>&1 && break
  sleep 0.25
done

cd "$android"
if ! SUZU_TEST_URL="http://127.0.0.1:$port" SUZU_TEST_TOKEN="$token" mise x -- ./gradlew --console=plain "${@:-test}"; then
  printf -- '--- server log ---\n' >&2
  cat "$tmp/server.log" >&2
  exit 1
fi
