#!/usr/bin/env bash
# Runs the server tests against a throwaway Postgres in Docker (removed after).
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
name="suzu-server-test-$$"
trap 'docker rm -f "$name" >/dev/null 2>&1 || true' EXIT

docker run -d --name "$name" -e POSTGRES_PASSWORD=test -p 127.0.0.1::5432 postgres:17-alpine >/dev/null
port="$(docker port "$name" 5432/tcp | head -1 | sed 's/.*://')"
for _ in $(seq 60); do
  docker exec "$name" pg_isready -U postgres -h 127.0.0.1 >/dev/null 2>&1 && break
  sleep 0.5
done

if [[ ! -d "$here/node_modules" ]]; then
  docker run --rm -u "$(id -u):$(id -g)" -e npm_config_cache=/tmp/npm -v "$here":/app -w /app node:22-alpine npm ci --no-audit --no-fund >/dev/null
fi
cd "$here"
SUZU_TEST_THROWAWAY=1 TEST_DATABASE_URL="postgres://postgres:test@127.0.0.1:$port/postgres" node --test test/
