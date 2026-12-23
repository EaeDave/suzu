# Installing and running Suzu

This file is for whoever sets Suzu up, usually an AI agent. Each part says what to run and how to check it worked. Only the first part is required; the rest is optional and independent.

| Part | Needed for | Where it runs |
| --- | --- | --- |
| [1. Desktop plugin](#1-desktop-plugin) | Suzu itself | The Omarchy machine |
| [2. Sync server](#2-sync-server) | Several computers, or the phone | Any host with Docker |
| [3. Android app](#3-android-app) | The home-screen widget | An Android 12+ phone, needs part 2 |
| [4. Instant updates on the phone](#4-instant-updates-on-the-phone) | Desktop changes reaching the phone within seconds | The server from part 2 |

## 1. Desktop plugin

Requires Omarchy. Suzu replaces the built-in clock on its own; do not disable `omarchy.clock` first.

```sh
omarchy plugin add https://github.com/EaeDave/suzu.git --enable
```

Check: the bar clock still shows the time, and a left click opens a month calendar with an **Add task** field on the right.

| Action | Command |
| --- | --- |
| Update | `omarchy plugin update eaedave.suzu` |
| Remove (brings Omarchy's clock back) | `omarchy plugin remove eaedave.suzu` |

After an update the shell may keep the old QML cached; run `omarchy-restart-shell`.

### Connecting the plugin to a server

Only after part 2. In the panel: the gear at the foot of the left rail opens the settings. Turn the cloud on, type the server address (`https://…`) and the token, then **Connect**.

Check: the line beside the cloud reads when it last synced. Errors show there too (token refused, server unreachable).

How it syncs: a change goes out a few seconds after it is made, and the server tells every other device at once. The panel also syncs when it opens and every 5 minutes. Offline it keeps working and sends the changes later. When two devices change the same thing, the newest change wins. Each device rings its own reminders.

## 2. Sync server

Go, with its data in one SQLite file. Source in [`server/`](server/).

```sh
cd server
export SUZU_TOKEN="$(openssl rand -base64 32)"   # the token every device uses
docker compose up -d
```

| Variable | Required | Meaning |
| --- | --- | --- |
| `SUZU_TOKEN` | yes | Shared secret. It is the only key to the data: store it in a password manager, never in the repository. |
| `SUZU_DB` | no | Path of the SQLite file. Default `/data/suzu.db`. |
| `PORT` | no | Default `3000`. |
| `GITHUB_TOKEN` | no | Only if the log shows `releases: check failed` with 403 or 429: other apps on the same address used up GitHub's 60 requests an hour. A token with no permissions is enough. |
| `FIREBASE_*` | no | See [part 4](#4-instant-updates-on-the-phone). |

Requirements:

- It speaks plain HTTP on port 3000. Put it behind HTTPS (a reverse proxy, Coolify, Caddy) before pointing any device at it.
- The proxy must let a request stay open for about 30 seconds; that long request is how devices hear about changes at once.
- Mount a volume at `/data` (the compose file uses the `suzu-data` volume). Without it, every new container starts empty. Back up that volume.

Check: `curl https://<host>/health` returns 200, and the log shows `suzu-server listening`.

**Coming from the Postgres version.** Mount the volume at `/data` and keep `DATABASE_URL` set for one start. The server copies everything into the new file, keeping each device's place, and logs `copied the data from Postgres`. Then remove `DATABASE_URL` and the Postgres database.

## 3. Android app

Android 12 or newer. The app is only a home-screen widget plus a settings screen, and it needs the server from part 2.

1. Download `suzu-<version>.apk` from the [releases](https://github.com/EaeDave/suzu/releases) and install it. Android asks to allow installs from the browser or file manager.
2. Open **Suzu**, type the server address and token, then **Connect**. Check: the line under it reads *Synced*.
3. Grant everything in the permissions list: notifications, alarms at the exact minute, battery without restrictions, bell over other apps (without this one the bell rings inside the notice). Check: the list shows 4/4 (7/7 on Xiaomi, with the steps below).
4. Tap **Add the widget to the home screen** and stretch it to a whole page.

Updates: the server looks for a new release on GitHub every 10 minutes and the phone shows a notification, once per version; with part 4 it arrives right away, without it at the next sync. Opening the app also checks GitHub at once: the **Version** section at the top shows the installed version and the result, and a newer release opens with what changed and a button that downloads and installs it right there. The first time, Android asks to allow installs from Suzu; Google Play Protect may offer to scan each new version. If the install is blocked or fails, the same screen offers the APK in the browser. The data stays, since every release is signed with the same key.

Without part 4, the phone sends its own changes at once and fetches the others when the widget is used, when the app opens, and every 15 minutes.

**Phones that kill background apps** (Xiaomi HyperOS/MIUI, Samsung, OnePlus and others) delay updates and reminders. On Xiaomi the app lists three extra steps: allow **Show on lock screen** and **Open new windows while running in the background** (or a starred task cannot light up the locked phone), allow **Autostart**, and lock Suzu in the recent apps (drag it down until the padlock shows). Other brands: [dontkillmyapp.com](https://dontkillmyapp.com).

## 4. Instant updates on the phone

Uses a Firebase project of your own (free) for Google's push service. Only a "something changed" signal goes through it, never task data. Skip this part and everything still works, just slower on the phone.

1. In the [Firebase console](https://console.firebase.google.com), create a project. Google Analytics is not needed.
2. Add an **Android app** with the package name `xyz.eaedave.suzu`. Skip the download and SDK steps.
3. Under *Project settings → General → Your apps*, note the **App ID** and the **Web API key** (or the API key in its `google-services.json`). Under *Cloud Messaging*, note the **Sender ID**.
4. Under *Project settings → Service accounts*, click **Generate new private key**. The JSON file is a secret, like the token.
5. Give the server all four variables (all or none) and restart it:

| Variable | Value |
| --- | --- |
| `FIREBASE_SERVICE_ACCOUNT` | the whole content of the JSON key |
| `FIREBASE_APP_ID` | the App ID, `1:…:android:…` |
| `FIREBASE_API_KEY` | the API key |
| `FIREBASE_SENDER_ID` | the Sender ID (the project number) |

With `docker compose`, export them before `docker compose up -d`, for example `export FIREBASE_SERVICE_ACCOUNT="$(cat key.json)"`.

Check: the server logs `push on`. On the phone, tap **Connect** again; the line under it then reads *push on*.

## Data and backups

| Where | What |
| --- | --- |
| Desktop | SQLite in `~/.local/share/quickshell/QML/OfflineStorage/Databases/`, always used, sync or not. The sync settings, token included, live there too. Without sync nothing backs it up: copy that folder before reinstalling the system. |
| Server | `suzu.db` in the `/data` volume. |
| Phone | The app's own database, with the token stored encrypted. |

## Using the panel

| On the bar | |
| --- | --- |
| Left click | Open the calendar and tasks |
| Right click | Cycle the clock format |
| Middle click | Pick a timezone |

- **Tasks:** type in **Add task** and press Enter. The buttons next to the field set the time, up to 3 reminders, a repeat, the star (starred tasks go to the top) and the list. The face at the start picks one of 48 icons. Click a task to edit it; right click for **Won't do** and **Delete**. Click the box to complete it.
- **Lists:** the rail left of the calendar. » expands it, + adds a list. Click one to filter tasks and calendar dots; right click to rename, recolor or delete it (its tasks stay, in no list).
- **Settings** (the gear): task sound and volume, reminder sound and volume (off means no notice), sync, the language (Auto follows Omarchy), and holidays: state and city (Brazil), commemorative dates on or off, and your own holidays, which sync. The Android app has the same holiday settings.
- **Reminders** arrive as Omarchy notifications with a sound. Do Not Disturb silences them. At the task's or habit's own time the bar's bell then stays out, for a day at most, until it is seen (a warning ahead of time only rings): a click on it, the panel opened, or the task or habit done, here or on another synced device.
- **Keyboard**, with the calendar focused: ← → or `[` `]` change the month, ↑ ↓ or `{` `}` change the year, Enter or `t` jumps to today, `w` toggles the week start, Esc closes.

Sounds play through `pw-play` (PipeWire, part of Omarchy).

## Development

Clone into `~/.config/omarchy/plugins/eaedave.suzu` and run `omarchy plugin enable eaedave.suzu`. The shell caches QML: run `omarchy-restart-shell` after each change.

```sh
omarchy plugin validate .
for t in tests/*-test.sh; do "$t"; done   # plugin, about a second each
server/test/run.sh                        # server, needs Docker
android/test/run.sh test lint assembleDebug
```

The Android app lives in [`android/`](android/) (Kotlin, Jetpack Glance, Room). Java comes from [mise](https://mise.jdx.dev) (`android/mise.toml`), the SDK from the [Android CLI](https://developer.android.com/tools/agents/android-cli): `android sdk install platforms/android-36 build-tools/36.0.0 platform-tools`. Its tests run against a real server.

The debug APK lands in `android/app/build/outputs/apk/debug/`. A release build is signed with the key described by a properties file (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) at `$SUZU_KEYSTORE` or `android/keystore.properties`, both outside the repository. One APK serves any server: the Firebase settings come from the server at runtime.
