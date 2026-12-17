#!/usr/bin/env bash
# The server's checks: format, vet, staticcheck, then the tests (with the race
# detector) against a throwaway Postgres in Docker, removed after.
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
cd "$here"
name="suzu-server-test-$$"
trap 'docker rm -f "$name" >/dev/null 2>&1 || true' EXIT

unformatted="$(gofmt -l .)"
if [[ -n "$unformatted" ]]; then
  printf 'not gofmt-formatted:\n%s\n' "$unformatted" >&2
  exit 1
fi
go vet ./...
go tool staticcheck ./...

docker run -d --name "$name" -e POSTGRES_PASSWORD=test -p 127.0.0.1::5432 postgres:17-alpine >/dev/null
port="$(docker port "$name" 5432/tcp | head -1 | sed 's/.*://')"
for _ in $(seq 60); do
  docker exec "$name" pg_isready -U postgres -h 127.0.0.1 >/dev/null 2>&1 && break
  sleep 0.5
done

# -p 1: the Postgres tests share one database and wipe it.
SUZU_TEST_THROWAWAY=1 TEST_DATABASE_URL="postgres://postgres:test@127.0.0.1:$port/postgres" \
  go test -race -count=1 -p 1 ./...
