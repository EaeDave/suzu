#!/usr/bin/env bash
# The server's checks: format, vet, staticcheck, then the tests with the race
# detector (each store test gets its own SQLite file).
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
cd "$here"

unformatted="$(gofmt -l .)"
if [[ -n "$unformatted" ]]; then
  printf 'not gofmt-formatted:\n%s\n' "$unformatted" >&2
  exit 1
fi
go vet ./...
go tool staticcheck ./...
go test -race -count=1 ./...
