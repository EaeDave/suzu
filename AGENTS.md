# Suzu

Omarchy shell plugin (`eaedave.suzu`): the bar clock's calendar plus the clicked day's tasks and reminders.

<!-- clean-code-agents:start -->
## Agent rules: non-inferable project facts only

### Commands (run these, never guess)
- Validate manifest: `omarchy plugin validate .`
- Render the widget and list QML errors: `omarchy agent look plugin .` (add `--set prop=value` per state)
- Test: `for t in tests/*-test.sh; do $t; done`, one script per area, ~1 s each (`sync-test.sh` ~5 s: real server on a throwaway SQLite file). Each drives a `tests/*.qml.in` harness headless with `quickshell --no-color --path`; root is `ShellRoot` and checks run from a `Timer`, or `Qt.quit()` is ignored and quickshell never exits.
- Android app (`android/`, Kotlin + Compose + Room, widget-only): JDK from `android/mise.toml`. `android/test/run.sh test lint assembleDebug` runs the JVM tests (Robolectric; the sync ones against the real server, skipped by a bare `./gradlew test`), lint and the debug APK (~2 min). Emulator and screenshots: the Android CLI (`android --no-metrics …`, skill `android-cli`).
- Server (`server/`, Go + SQLite via `modernc.org/sqlite`, the optional sync backend): `server/test/run.sh` runs gofmt, `go vet`, staticcheck (`go tool staticcheck`, pinned in `go.mod`) and `go test -race`, each store test on its own temp file (~10 s, no Docker). The Postgres import test (`internal/sqlite/import_test.go`) skips unless `SUZU_TEST_POSTGRES_URL` points at a throwaway Postgres (how in the file). Go comes from mise: `server/mise.toml` pins the version.

### Architecture
- Omarchy plugin layout: manifest and entry QML stay at the root; each new feature (tasks, reminders, storage) gets its own folder with its QML, JS and tests, and the root panel only composes them.
- Holidays: `holidays/br.json` is generated (`python3 holidays/build/build.py`, sources pinned by commit; Macaé curated in `holidays/build/macae-raw.json`), never edited by hand. It holds rules, never per-year dates. `holidays/Holidays.js` and `android/.../data/Holidays.kt` are one engine in two languages: change both together.
- The mark's drawing lives in `brand/BellShape.js` (`SuzuMark` still, `Bell` swinging and filling), `assets/suzu-mark.svg`, the app's `ic_mark.xml`, the ringing `bell_ring.xml` and `BELL_OUTLINE` in `ui/BellView.kt`: change them together. Its swing is `brand/Swing.js`, `ui/Swing.kt` and the keyframes of `bell_ring.xml`; `reminder.wav` and `important.wav` strike when it hits (`BellView.STRIKES`).
- Android app: one package per feature under `xyz.eaedave.suzu` (`data`, `sync`, `widget`, `edit`, `reminders`, `settings`, shared `ui`); features read and write only through the stores `Db.get(context)` returns, which port the plugin's `*Store.js` rules one to one.

### Verify before you declare done (targeted verification)
- Find the tests covering what you touch and run them first for a baseline.
- After the change re-run them, then validate and look. Never done on red. Android changes also run on the emulator (AVD `suzu-x6`, the POCO X6 screen): JVM tests miss Android-only failures.
- Existing tests are the specification: never weaken, skip, or delete one.
- New tests: state the contract first; a test counts only after it fails on the unfixed code. Bug fix gets a regression test.
- Never loosen input validation or error handling as a side effect.
- Refactors go in their own commit, never mixed into a fix or feature.

### Non-standard practices in this repo
- Motion: everything goes through `Style.duration(ms)`, 0 with Omarchy's animations off, and then every change shows at once. The existing QML tests run that way (`Style.reduceMotion`); `tests/motion-test.sh` runs them on. A check is saved at the click and only the list's reload waits.
- This repo is the live plugin folder, but the shell keeps edited QML cached: after a change run `omarchy-restart-shell` before looking, or the bar shows the old code.
- Work is tracked in Trail (project SUZU). Every change is tried live here first so the owner tests it on screen; commit, push and open the PR only after the owner approves it in chat.
- Root QML is a copy of Omarchy's clock (`$OMARCHY_PATH/shell/plugins/panels/clock`). `omarchy.clonedFrom` makes enabling Suzu replace the built-in clock and routes the `omarchy.clock` IPC target here; keep it.
- Storage is SQLite through `QtQuick.LocalStorage`, always; syncing with the server is optional and never replaces it (the panel and reminders keep working offline).
- The owner's server runs on his Coolify (project EaeDave, production) as the app `suzu-server` at `https://suzu.eaedave.xyz` (built from `main`; nothing deploys by itself: after merging a change to `server/`, start it with the MCP's `deployments.deployByTagOrUuid`), its data in `/data/suzu.db` on a persistent volume. Manage it through the executor MCP (`coolify_mcp_eaedave`). Its token is the app's `SUZU_TOKEN` env var, also in 1Password (vault EaeDave, "Suzu (servidor de sync)"); never in the repo or chat.
- A synced table or column lives in four places that must change together: a TaskStore migration, `TABLES` in `sync/SyncClient.js`, `tables` in `server/internal/syncing/schema.go`, and the app's Room entity plus migration (`android/.../data/Entities.kt`) with `TABLES` in `android/.../sync/SyncClient.kt`. Store writes never touch syncing: `sync_state` tells what is left to send.
- Do Not Disturb is asked with `omarchy-shell notifications isDnd`: Omarchy hands its services to its own plugins only.
- Reminders fire from the plugin by checking the database, never via `omarchy-reminder` (relative minutes only, lost on reboot, cannot cancel one).
- Push is optional and per installation: the server's four `FIREBASE_*` vars (all or none) and the app reads the Firebase setup from `GET /config` at runtime, so the repo has no `google-services.json` and one APK serves any server. The owner's project is `suzu-7499e`; its values are in 1Password ("Suzu (Firebase)").
- Trying an in-app update takes a release-signed build with a `versionName` below GitHub's latest release and a `versionCode` not above that release's; Android refuses the update over a debug build (another key).
- The APK's release key lives outside the repo: `SUZU_KEYSTORE=~/.local/share/suzu-secrets/keystore.properties` points at it (a file in the repo would break plugin validation if symlinked); 1Password item "Suzu (chave do APK Android)". Losing it means updates no longer install over the app.
- Plugin's own strings go in `i18n/<lang>.json` via `Commons.Translations`; the cloned code still reads Omarchy's `Commons.I18n` keys, which an Omarchy update can rename.

### Known failure points (defensive code required here, nowhere else)
- Task titles are user text: every `Text` showing them sets `textFormat: Text.PlainText`, and commands get them as array args to `Quickshell.execDetached`, never inside a shell string.
- Rows arriving from the sync server are outside input: only the columns in `SyncClient.TABLES` are written, always as SQL parameters; the server checks every row against `server/internal/syncing/schema.go` before storing it. On Android a malformed synced value (day, time, reminders) is skipped, never thrown: an exception in a receiver or alarm kills the app on every start.
- Glance widget: a `Row`/`Column` keeps at most 10 children and silently drops the rest; action callbacks must catch store errors, since Glance has no catch around them.
<!-- clean-code-agents:end -->
