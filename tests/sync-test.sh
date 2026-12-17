#!/usr/bin/env bash
# Two databases syncing through the real server: a throwaway Postgres in Docker
# and server/src/main.js on a free port, both gone after.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
db="suzu-sync-test-$$"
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
if [[ ! -d "$root/server/node_modules" ]]; then
  docker run --rm -u "$(id -u):$(id -g)" -e npm_config_cache=/tmp/npm -v "$root/server":/app -w /app node:22-alpine npm ci --no-audit --no-fund >/dev/null
fi

port="$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
token="sync-test-$$-token"
DATABASE_URL="postgres://postgres:test@127.0.0.1:$pg_port/postgres" SUZU_TOKEN="$token" PORT="$port" \
  node "$root/server/src/main.js" >"$tmp/server.log" 2>&1 &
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
