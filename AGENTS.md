# Suzu

Omarchy shell plugin (`eaedave.suzu`): the bar clock's calendar plus the clicked day's tasks and reminders.

<!-- clean-code-agents:start -->
## Agent rules: non-inferable project facts only

### Commands (run these, never guess)
- Validate manifest: `omarchy plugin validate .`
- Render the widget and list QML errors: `omarchy agent look plugin .` (add `--set prop=value` per state)
- Test: `for t in tests/*-test.sh; do $t; done`, one script per area, ~1 s each (`sync-test.sh` ~5 s: real server plus Postgres in Docker). Each drives a `tests/*.qml.in` harness headless with `quickshell --no-color --path`; root is `ShellRoot` and checks run from a `Timer`, or `Qt.quit()` is ignored and quickshell never exits.
- Server (`server/`, Go + Postgres, the optional sync backend): `server/test/run.sh` runs gofmt, `go vet`, staticcheck (`go tool staticcheck`, pinned in `go.mod`) and `go test -race` against a throwaway Postgres container (~15 s, needs Docker). Go comes from mise: `server/mise.toml` pins the version.

### Architecture
- Omarchy plugin layout: manifest and entry QML stay at the root; each new feature (tasks, reminders, storage) gets its own folder with its QML, JS and tests, and the root panel only composes them.

### Verify before you declare done (targeted verification)
- Find the tests covering what you touch and run them first for a baseline.
- After the change re-run them, then validate and look. Never done on red.
- Existing tests are the specification: never weaken, skip, or delete one.
- New tests: state the contract first; a test counts only after it fails on the unfixed code. Bug fix gets a regression test.
- Never loosen input validation or error handling as a side effect.
- Refactors go in their own commit, never mixed into a fix or feature.

### Non-standard practices in this repo
- This repo is the live plugin folder, but the shell keeps edited QML cached: after a change run `omarchy-restart-shell` before looking, or the bar shows the old code.
- Work is tracked in Trail (project SUZU). Every change is tried live here first so the owner tests it on screen; commit, push and open the PR only after the owner approves it in chat.
- Root QML is a copy of Omarchy's clock (`$OMARCHY_PATH/shell/plugins/panels/clock`). `omarchy.clonedFrom` makes enabling Suzu replace the built-in clock and routes the `omarchy.clock` IPC target here; keep it.
- Storage is SQLite through `QtQuick.LocalStorage`, always; syncing with the server is optional and never replaces it (the panel and reminders keep working offline).
- The owner's server runs on his Coolify (project EaeDave, production) as the app `suzu-server` at `https://suzu.eaedave.xyz` (deploys `main`) with its own database `Postgres Suzu` (not public). Manage it through the executor MCP (`coolify_mcp_eaedave`). Its token is the app's `SUZU_TOKEN` env var, also in 1Password (vault EaeDave, "Suzu (servidor de sync)"); never in the repo or chat.
- A synced table or column lives in three places that must change together: a TaskStore migration, `TABLES` in `sync/SyncClient.js` and `tables` in `server/internal/syncing/schema.go`. Store writes never touch syncing: `sync_state` tells what is left to send.
- Reminders fire from the plugin by checking the database, never via `omarchy-reminder` (relative minutes only, lost on reboot, cannot cancel one).
- Plugin's own strings go in `i18n/<lang>.json` via `Commons.Translations`; the cloned code still reads Omarchy's `Commons.I18n` keys, which an Omarchy update can rename.

### Known failure points (defensive code required here, nowhere else)
- Task titles are user text: every `Text` showing them sets `textFormat: Text.PlainText`, and commands get them as array args to `Quickshell.execDetached`, never inside a shell string.
- Rows arriving from the sync server are outside input: only the columns in `SyncClient.TABLES` are written, always as SQL parameters; the server checks every row against `server/internal/syncing/schema.go` before storing it.
<!-- clean-code-agents:end -->
