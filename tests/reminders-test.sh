#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
shell="${OMARCHY_PATH:-/usr/share/omarchy}/shell"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# A config dir where `qs.Commons` resolves to Omarchy's kit.
mkdir -p "$tmp/config"
ln -s "$shell/Commons" "$tmp/config/Commons"
ln -s "$shell/Ui" "$tmp/config/Ui"
ln -s "$root/tasks" "$tmp/config/tasks"
ln -s "$root/reminders" "$tmp/config/reminders"
ln -s "$root/i18n" "$tmp/config/i18n"
ln -s "$root/lists" "$tmp/config/lists"
ln -s "$root/sounds" "$tmp/config/sounds"
cp "$root/tests/RemindersTest.qml.in" "$tmp/config/shell.qml"

# Fakes in FAKE_OMARCHY/bin. The notifier adds a dot to calls per run and logs
# its arguments, each ended by \x1f (a body may hold newlines); with -p it
# prints an id, like the real one. The player logs the sound it was given.
# omarchy-shell answers isDnd with FAKE_DND, which the detached chime inherits;
# like the real one, -q prints nothing.
mkdir -p "$tmp/omarchy/bin"
ln -s "$root/habits" "$tmp/config/habits"
cat >"$tmp/omarchy/bin/omarchy-notification-send" <<EOF
#!/usr/bin/env bash
printf '%s\x1f' "\$@" >>"$tmp/sent.log"
printf '.' >>"$tmp/calls"
for arg in "\$@"; do [[ "\$arg" == -p ]] && { printf '%s\n' "\$((100 + \$(wc -c <"$tmp/calls")))"; break; }; done
exit 0
EOF
cat >"$tmp/omarchy/bin/fake-player" <<EOF
#!/usr/bin/env bash
printf '%s\n' "\$*" >>"$tmp/played"
EOF
cat >"$tmp/omarchy/bin/omarchy-shell" <<'EOF'
#!/usr/bin/env bash
[[ "$1" == -q ]] && exit 0
[[ "$*" == "notifications isDnd" ]] && printf '%s' "$FAKE_DND"
EOF
chmod +x "$tmp/omarchy/bin/"*

fail() {
  printf 'reminders-test: FAIL %s\n' "$1" >&2
  exit 1
}

# Detached children finish after quickshell quits; wait until a file has
# `want` units (count by `wc` flag), then a little longer for strays.
settle() {
  for _ in $(seq 20); do
    [[ "$(wc "$1" <"$2")" -ge "$3" ]] && break
    sleep 0.1
  done
  sleep 0.3
}

run_case() {
  rm -rf "$tmp/data" "$tmp/sent.log" "$tmp/calls" "$tmp/played"
  touch "$tmp/sent.log" "$tmp/calls" "$tmp/played"
  # New York has daylight saving, for the 1-day-before case across a change.
  output="$(TZ=America/New_York FAKE_DND="$1" FAKE_OMARCHY="$tmp/omarchy" XDG_DATA_HOME="$tmp/data" QT_QPA_PLATFORM=offscreen timeout 30 quickshell --no-color --path "$tmp/config" 2>&1 || true)"
  if [[ "$output" != *"reminders-test: ok"* ]]; then
    printf '%s\n' "$output" >&2
    exit 1
  fi
  sent="$(sed -n 's/.*reminders-test: ok sent=\([0-9]*\).*/\1/p' <<<"$output")"
  chimes="$(sed -n 's/.*reminders-test: ok sent=[0-9]* chimes=\([0-9]*\).*/\1/p' <<<"$output")"
  steps="$(sed -n 's/.*reminders-test: ok sent=[0-9]* chimes=[0-9]* steps=\([0-9]*\).*/\1/p' <<<"$output")"
  settle -c "$tmp/calls" "$sent"
  if [[ "$1" == off ]]; then settle -l "$tmp/played" "$((chimes + steps))"; else settle -l "$tmp/played" "$steps"; fi
  return 0
}

run_case off
# The notices were really run, each once.
[[ "$(wc -c <"$tmp/calls")" -eq "$sent" ]] || fail "fake notifier ran $(wc -c <"$tmp/calls") times, expected $sent"
# The two-line body arrives as one argument, right after its headline.
[[ "$(<"$tmp/sent.log")" == *$'\x1f2 missed reminders\x1f09:00  &lt;b&gt;x&lt;/b&gt; &amp; y\n09:30  -u\x1f'* ]] ||
  fail "the missed notice did not reach the notifier as headline and one body argument"
# Each chime played the plugin's own sound once, a file that is there, at the
# settings' volume: full, but one at 50. Each step from a notice's button
# played the complete sound.
[[ "$(grep -cxE -- "--volume [01]\.[0-9][0-9] $tmp/config/sounds/(reminder|important).wav" "$tmp/played")" -eq "$chimes" ]] ||
  fail "the reminder sounds played $(grep -cE '(reminder|important).wav' "$tmp/played") times, expected $chimes: $(sort -u "$tmp/played")"
# A starred task at its own time, once here, has a sound of its own.
[[ "$(grep -c important.wav "$tmp/played")" -eq 1 && -s "$tmp/config/sounds/important.wav" ]] || fail "the starred sound played $(grep -c important.wav "$tmp/played") times, expected 1"
[[ "$(grep -cx -- "--volume [01]\.[0-9][0-9] $tmp/config/sounds/complete.wav" "$tmp/played")" -eq "$steps" && "$(wc -l <"$tmp/played")" -eq "$((chimes + steps))" ]] ||
  fail "the player ran $(wc -l <"$tmp/played") times, expected $chimes chimes and $steps steps: $(sort | uniq -c <"$tmp/played")"
[[ "$(grep -c -- "--volume 0.50 .*reminder.wav" "$tmp/played")" -eq 1 ]] || fail "the reminders volume did not reach the player: $(sort | uniq -c <"$tmp/played")"
[[ "$(grep -c -- "--volume 0.50 .*complete.wav" "$tmp/played")" -eq 1 ]] || fail "the sounds volume did not reach a step's sound: $(sort | uniq -c <"$tmp/played")"
[[ -s "$tmp/config/sounds/reminder.wav" ]] || fail "the reminder sound is missing from the plugin"

# Do Not Disturb: the notices still go (Omarchy hides them), their sound does
# not; a step clicked on a notice still answers with its sound.
run_case on
[[ "$(wc -c <"$tmp/calls")" -eq "$sent" ]] || fail "with Do Not Disturb the notifier ran $(wc -c <"$tmp/calls") times, expected $sent"
! grep -qE '(reminder|important).wav' "$tmp/played" || fail "the reminder sound played with Do Not Disturb on"
[[ "$(wc -l <"$tmp/played")" -eq "$steps" ]] || fail "with Do Not Disturb the steps played $(wc -l <"$tmp/played") sounds, expected $steps"

printf '%s\n' 'reminders-test: ok'
