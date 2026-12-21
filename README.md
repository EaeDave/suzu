<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/suzu-logo-dark.svg">
    <img src="assets/suzu-logo-light.svg" alt="鈴 Suzu" width="120">
  </picture>
</p>

# Suzu

*Suzu (鈴) is Japanese for "little bell".*

A calendar with tasks and reminders for the [Omarchy](https://omarchy.org) bar, in the spirit of TickTick. Suzu takes the place of Omarchy's clock: the bar still shows the time, and a click opens the calendar with the selected day's tasks next to it.

Two extras are optional and Suzu works fully without them: a [sync server](#sync-optional) of your own, and an [Android widget](#android-widget-optional) that shows the same calendar and tasks on your phone's home screen.

<p align="center">
  <img src="docs/media/panel.png" alt="The Suzu panel open from the bar: the month on the left, the day's habits and tasks on the right">
</p>

## In action

<table>
  <tr>
    <th>On the desktop</th>
    <th>On the phone</th>
  </tr>
  <tr>
    <td><img src="docs/media/panel-task.gif" width="480" alt="Adding a task with a coffee icon in the panel, then checking it off"></td>
    <td><img src="docs/media/phone-task.gif" width="216" alt="Picking a day on the Android widget, adding a task with an icon, then checking it off"></td>
  </tr>
</table>

With a [sync server](#sync-optional), both stay in step: a task checked on the phone leaves the desktop's list within seconds, and, with the phone's [instant updates](#android-widget-optional) set up, a task typed on the desktop reaches the phone within seconds too.

<p align="center">
  <img src="docs/media/sync.gif" alt="Desktop panel and Android widget side by side: a task checked on the phone disappears on the desktop, then a task added on the desktop appears on the phone">
</p>

## Install

```sh
omarchy plugin add https://github.com/EaeDave/suzu.git --enable
```

Suzu replaces the built-in clock on its own. You don't need to disable `omarchy.clock` first.

### Update

```sh
omarchy plugin update eaedave.suzu
```

### Remove

```sh
omarchy plugin remove eaedave.suzu
```

This brings Omarchy's own clock back.

## Use

| On the bar | |
| --- | --- |
| Left click | Open the calendar and tasks |
| Right click | Cycle the clock format |
| Middle click | Pick a timezone |

**Tasks**
- Type in **Add task** and press Enter. Next to the field you can set the time, up to 3 reminders, a repeat, a star for important tasks (they go to the top of the day), and a list.
- The face at the start of the field gives the task an icon, picked from a grid of 48 (✕ removes it). It shows before the title and, large, in the task's reminder.
- Click a task to edit it. Changes to icon, time, reminders, repeat, star and list are saved as soon as you pick them. Enter saves the title, Esc drops the typed title, and clicking anywhere else saves it.
- Click the box to complete a task. Right click a task for **Won't do** and **Delete**.
- Repeats: daily, weekdays, weekly on chosen days, monthly, or yearly. Completing a repeating task moves it to its next date.
- Completing, **Won't do** and a confirmed **Delete** each play a short sound.

**Lists**
- The rail left of the calendar holds your lists; » expands it, + adds one. A task's box takes its list's color.
- Click a list to show only its tasks and calendar dots; the choice stays after closing the panel. Right click a list to rename it, change its color, or delete it (its tasks stay, in no list).

**Settings**: the gear at the foot of the rail opens them. The speaker turns the task sounds on or off and sets their volume; the bell does the same for reminders (off means no notice at all). Releasing a volume plays a sample. The cloud turns syncing with your own server on or off (see [Sync](#sync-optional)). The language row picks English or Português for Suzu alone; Auto follows Omarchy's language. ‹ or Esc goes back.

**Reminders** arrive as Omarchy notifications with a sound, even when the panel is closed. Do Not Disturb keeps them silent. Reminders that came due while the computer was off show up as one notice the next time you log in.

**Keyboard**, with the calendar focused: ← → or `[` `]` change the month, ↑ ↓ or `{` `}` change the year, Enter or `t` jumps to today, `w` toggles the week start, and Esc closes the panel.

## Sync (optional)

Out of the box everything stays on your computer and needs no setup. If you run a Suzu server, Suzu can keep several computers in step through it:

1. Open the settings (the gear) and turn the cloud on.
2. Type the server's address (`https://…`) and its token, then **Connect**.

The line beside the cloud then shows when it last synced, or what went wrong (token refused, server unreachable). Once connected, the address and token hide behind the ✎, which brings them back to change them.

Suzu sends a change a few seconds after you make it, and the server tells every other computer (and phone) right away, so they update within seconds. It also syncs when the panel opens and every 5 minutes, in case a notice was missed. Without a connection it keeps working as before and sends the changes when the server is back. When two devices change the same thing, the most recent change wins. Each device warns for its own reminders.

### Run your own server

The server lives in [`server/`](server/) (Go, with its data in one SQLite file). With Docker:

```sh
cd server
export SUZU_TOKEN="$(openssl rand -base64 32)"   # the token you paste in Suzu
docker compose up -d
```

It listens on port 3000 over plain HTTP: put it behind HTTPS (a reverse proxy, Coolify, Caddy…) before pointing Suzu at it. Keep the token somewhere safe; it is the only key to your data. The reverse proxy must let a request stay open for about 30 seconds: that is how computers hear about changes at once.

The data is `suzu.db` in the `suzu-data` volume (`/data` in the container, or wherever `SUZU_DB` points); back up that volume. Without a volume at `/data`, every new container starts empty.

**Coming from the Postgres version.** Mount the volume at `/data` and keep `DATABASE_URL` set for one start: the server copies everything from Postgres into the new file, keeping each device's place, and logs `copied the data from Postgres`. Then remove `DATABASE_URL` and the Postgres database.

## Android widget (optional)

<p align="center">
  <img src="docs/media/phone.png" width="300" alt="The Suzu widget filling a page of the Android home screen">
</p>

An Android app (Android 12 or newer) that is only a home-screen widget: one widget filling a page, with the same calendar, dots, list filter, habits and the selected day's tasks as the panel, in Suzu's colors. You tick tasks, add habit steps, pick a day or a list right on the widget; tapping a task or **Add task** opens a small sheet over the home screen to create or edit it (time, reminders, repeat, list, star, icon, Won't do, Delete). Reminders ring on the phone too, even with the screen off, with the task's icon. The phone plays the panel's own sounds (the files in `sounds/`, built into the app) for the same actions, at the phone's system volume; **Sounds** in the app's settings turns them off. It speaks English and Portuguese, following the phone's language; on Android 13 and newer, **Language** in its settings picks one for Suzu alone.

It needs a [sync server](#run-your-own-server): the phone and your computers share data through it. Nothing else in Suzu changes if you skip it.

1. Download `suzu-<version>.apk` from the [releases](https://github.com/EaeDave/suzu/releases) and install it (allow installs from your browser or file manager when Android asks).
2. Open **Suzu**, type your server's address and token, then **Connect**.
3. Turn on what the permissions list asks for: notifications, alarms at the exact minute, and battery without restrictions.
4. **Add the widget to the home screen** and stretch it to a whole page.

**Instant updates (optional).** Without more setup the phone sends its changes at once and fetches the others when you use the widget or open the app, and every 15 minutes. For changes from your computers to reach the phone within seconds, give your server a [Firebase](https://firebase.google.com) project of your own (free) for Google's push service; nothing from your tasks goes through it, only a "something changed" signal:

1. In the [Firebase console](https://console.firebase.google.com), create a project (Google Analytics is not needed).
2. Add an **Android app** to it with the package name `xyz.eaedave.suzu`. You can skip the download and SDK steps.
3. Under *Project settings → General → Your apps*, note the app's **App ID**, the **Web API key** (or the API key shown in its `google-services.json`) and, under *Cloud Messaging*, the **Sender ID**.
4. Under *Project settings → Service accounts*, **Generate new private key**: a JSON file. It is a secret, like the server token.
5. Give the server these four variables (all of them, or none) and restart it:

| Variable | Value |
| --- | --- |
| `FIREBASE_SERVICE_ACCOUNT` | the whole content of the JSON key |
| `FIREBASE_APP_ID` | the App ID, `1:…:android:…` |
| `FIREBASE_API_KEY` | the API key |
| `FIREBASE_SENDER_ID` | the Sender ID (the project number) |

With `docker compose`, export them before `docker compose up -d`, e.g. `export FIREBASE_SERVICE_ACCOUNT="$(cat key.json)"`. The server logs `push on` when they are right. The phone picks them up the next time you tap **Connect**; the line under it then reads *push on*.

**Phones that stop apps in the background.** Xiaomi (HyperOS, MIUI), Samsung, OnePlus and others kill background apps by default, which delays updates and reminders. On a Xiaomi phone the app lists two more steps: allow **Autostart**, and lock Suzu in the recent apps (drag it down until the padlock shows). For other brands see [dontkillmyapp.com](https://dontkillmyapp.com).

## Sounds

The sounds ship in `sounds/`, all at the same loudness, and play through `pw-play` (PipeWire, part of Omarchy). `complete.wav` and `wont-do.wav` were made for Suzu. The other two come from the [freedesktop sound theme](https://gitlab.freedesktop.org/xdg/xdg-sound-theme), converted to mono and level-matched:

- `delete.wav` is *trash-empty* by Dr. Richard Boulanger et al ([Berklee44v10](http://www.archive.org/details/Berklee44v10)), licensed [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/).
- `reminder.wav` is *dialog-warning* (the theme's *window-attention*) by Ivica Bukvic, from the [Borealis sound theme](http://gnome-look.org/content/show.php/%22Borealis%22+sound+theme?content=12584), licensed [CC BY-SA](https://creativecommons.org/licenses/by-sa/3.0/); this converted copy is shared under the same license.

## Logo

The mark is 鈴 (*suzu*, "bell"), outlined from [Noto Sans CJK JP](https://github.com/notofonts/noto-cjk) Bold, Copyright 2014-2021 Adobe, with Reserved Font Name "Source", licensed under the SIL Open Font License 1.1 (full text in [`assets/OFL.txt`](assets/OFL.txt)). The files are in `assets/`; the panel draws the same outline from `brand/SuzuMark.qml`.

## Data

Tasks, lists and habits live in a local SQLite database at `~/.local/share/quickshell/QML/OfflineStorage/Databases/`, which the panel always uses. Without [sync](#sync-optional) nothing backs it up, so copy that folder if you reinstall your system. With sync on, the server holds a copy; the sync settings, including the token, stay in that local database. The Android app keeps its own copy on the phone, with the token stored encrypted.

## Development

Clone the repository into `~/.config/omarchy/plugins/eaedave.suzu` and run `omarchy plugin enable eaedave.suzu`. The shell caches QML, so restart it after each change:

```sh
omarchy-restart-shell
```

Checks (about a second each):

```sh
omarchy plugin validate .
for t in tests/*-test.sh; do "$t"; done
server/test/run.sh
```

The Android app lives in [`android/`](android/) (Kotlin, Jetpack Glance for the widget, Room). Java comes from [mise](https://mise.jdx.dev) (`android/mise.toml`) and the Android SDK from the [Android CLI](https://developer.android.com/tools/agents/android-cli) (`android sdk install platforms/android-36 build-tools/36.0.0 platform-tools`). Its tests run against a real server:

```sh
android/test/run.sh test lint assembleDebug
```

The debug APK lands in `android/app/build/outputs/apk/debug/`. A release build is signed with the key described by a properties file (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) at `$SUZU_KEYSTORE` or `android/keystore.properties`, both kept out of the repository, and works with any Suzu server: the Firebase settings come from the server, so one APK serves everyone.

## License

Suzu is released under the [Functional Source License 1.1, MIT Future License](LICENSE.md) (FSL-1.1-MIT). You may use, change and run it for any purpose, at home or at work, including your own sync server; what it does not allow is offering Suzu, or a product built from it that competes with it, as a commercial product or service. Each version becomes available under the MIT license two years after its release.

`BarWidget.qml`, `Panel.qml`, `Model.js` and `WallClock.qml` began as Omarchy's clock and keep its MIT license ([`LICENSE-OMARCHY.txt`](LICENSE-OMARCHY.txt)). The sounds and the logo's font keep the licenses given above in [Sounds](#sounds) and [Logo](#logo).

The Suzu name and logo are trademarks of David (EaeDave) and are not licensed for use by others beyond identifying the original project.
