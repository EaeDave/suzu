#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
shell="${OMARCHY_PATH:-/usr/share/omarchy}/shell"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# A config dir where `qs.Commons` and `qs.Ui` resolve to Omarchy's kit.
mkdir -p "$tmp/config"
ln -s "$shell/Commons" "$tmp/config/Commons"
ln -s "$shell/Ui" "$tmp/config/Ui"
ln -s "$root/tasks" "$tmp/config/tasks"
ln -s "$root/i18n" "$tmp/config/i18n"
ln -s "$root/lists" "$tmp/config/lists"
ln -s "$root/sounds" "$tmp/config/sounds"
ln -s "$root/brand" "$tmp/config/brand"
cp "$root/tests/TaskColumnTest.qml.in" "$tmp/config/shell.qml"

# Away from the running Hyprland, whose own animation switch would win.
output="$(env -u HYPRLAND_INSTANCE_SIGNATURE XDG_DATA_HOME="$tmp/data" QT_QPA_PLATFORM=offscreen timeout 30 quickshell --no-color --path "$tmp/config" 2>&1 || true)"
if [[ "$output" != *"task-column-test: ok"* ]]; then
  printf '%s\n' "$output" >&2
  exit 1
fi
printf '%s\n' 'task-column-test: ok'
