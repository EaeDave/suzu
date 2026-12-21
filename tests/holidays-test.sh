#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

test_qml="$tmp/HolidaysTest.qml"
sed "s|@ROOT@|$root|g" "$root/tests/HolidaysTest.qml.in" >"$test_qml"

# A throwaway XDG_DATA_HOME keeps the test database away from the real tasks.
output="$(XDG_DATA_HOME="$tmp/data" timeout 30 quickshell --no-color --path "$test_qml" 2>&1 || true)"
if [[ "$output" != *"holidays-test: ok"* ]]; then
  printf '%s\n' "$output" >&2
  exit 1
fi
printf '%s\n' 'holidays-test: ok'
