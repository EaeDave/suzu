#!/usr/bin/env bash
# Two databases syncing through the real server: the Go server
# (server/cmd/suzu-server) on a free port with a throwaway SQLite file, both
# gone after.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
server_pid=""
old_pid=""
cleanup() {
  [[ -n "$server_pid" ]] && kill "$server_pid" 2>/dev/null || true
  [[ -n "$old_pid" ]] && kill "$old_pid" 2>/dev/null || true
  rm -rf "$tmp"
}
trap cleanup EXIT

(cd "$root/server" && go build -o "$tmp/suzu-server" ./cmd/suzu-server)

free_port() { python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])'; }

port="$(free_port)"
token="sync-test-$$-token"
SUZU_DB="$tmp/server.db" SUZU_TOKEN="$token" PORT="$port" \
  "$tmp/suzu-server" >"$tmp/server.log" 2>&1 &
server_pid=$!
for _ in $(seq 60); do
  curl -sf "http://127.0.0.1:$port/health" >/dev/null 2>&1 && break
  sleep 0.25
done

# A server from before bell_seen, refusing in the words v0.1.10 uses, and any
# other row it does not like in its own.
old_port="$(free_port)"
python3 - "$old_port" >/dev/null 2>&1 <<'PY' &
import json, sys
from http.server import BaseHTTPRequestHandler, HTTPServer

class Old(BaseHTTPRequestHandler):
    def do_POST(self):
        tables = [c["table"] for c in json.loads(self.rfile.read(int(self.headers["Content-Length"])))["changes"]]
        status, answer = 200, {"rev": 1, "more": False, "changes": []}
        if "habits" in tables:
            status, answer = 400, {"error": "changes[0].habits.title is missing, expected text"}
        elif "bell_seen" in tables:
            status, answer = 400, {"error": 'changes[%d].table is "bell_seen", expected one of tasks, lists, habits, habit_logs, habit_times, custom_holidays' % tables.index("bell_seen")}
        body = json.dumps(answer).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

HTTPServer(("127.0.0.1", int(sys.argv[1])), Old).serve_forever()
PY
old_pid=$!
for _ in $(seq 40); do
  (exec 3<>"/dev/tcp/127.0.0.1/$old_port") 2>/dev/null && break
  sleep 0.1
done

test_qml="$tmp/SyncTest.qml"
sed -e "s|@ROOT@|$root|g" -e "s|@OLD_URL@|http://127.0.0.1:$old_port|g" -e "s|@URL@|http://127.0.0.1:$port|g" -e "s|@TOKEN@|$token|g" "$root/tests/SyncTest.qml.in" >"$test_qml"

output="$(XDG_DATA_HOME="$tmp/data" timeout 60 quickshell --no-color --path "$test_qml" 2>&1 || true)"
if [[ "$output" != *"sync-test: ok"* ]]; then
  printf '%s\n' "$output" >&2
  printf -- '--- server log ---\n' >&2
  cat "$tmp/server.log" >&2
  exit 1
fi
printf '%s\n' 'sync-test: ok'
