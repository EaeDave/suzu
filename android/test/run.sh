#!/usr/bin/env bash
# The app's JVM tests with the sync server up: a throwaway Postgres in Docker
# and the Go server (server/cmd/suzu-server) on a free port, both gone after.
# Arguments are Gradle tasks (default: test), e.g. test/run.sh test lint assembleDebug.
set -euo pipefail

android="$(cd "$(dirname "$0")/.." && pwd)"
root="$(dirname "$android")"
tmp="$(mktemp -d)"
db="suzu-android-test-$$"
server_pid=""
cleanup() {
  [[ -n "$server_pid" ]] && kill "$server_pid" 2>/dev/null || true
  docker rm -f "$db" >/dev/null 2>&1 || true
  rm -rf "$tmp"
}
trap cleanup EXIT

docker run -d --name "$db" -e POSTGRES_PASSWORD=test -p 127.0.0.1::5432 postgres:17-alpine >/dev/null
pg_port="$(docker port "$db" 5432/tcp | head -1 | sed 's/.*://')"
for _ in $(seq 60); do
  docker exec "$db" pg_isready -U postgres -h 127.0.0.1 >/dev/null 2>&1 && break
  sleep 0.5
done
(cd "$root/server" && mise x -- go build -o "$tmp/suzu-server" ./cmd/suzu-server)

port="$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
token="android-test-$$-token"
DATABASE_URL="postgres://postgres:test@127.0.0.1:$pg_port/postgres" SUZU_TOKEN="$token" PORT="$port" \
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
