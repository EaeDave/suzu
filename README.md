<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/suzu-logo-dark.svg">
    <img src="assets/suzu-logo-light.svg" alt="鈴 Suzu" width="120">
  </picture>
</p>

# Suzu

*Suzu (鈴) is Japanese for "little bell".*

A calendar with tasks and reminders for the [Omarchy](https://omarchy.org) bar, in the spirit of TickTick. Suzu takes the place of Omarchy's clock: the bar still shows the time, and a click opens the calendar with the selected day's tasks next to it.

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

**Settings**: the gear at the foot of the rail opens them. The speaker turns the task sounds on or off and sets their volume; the bell does the same for reminders (off means no notice at all). Releasing a volume plays a sample. ‹ or Esc goes back.

**Reminders** arrive as Omarchy notifications with a sound, even when the panel is closed. Do Not Disturb keeps them silent. Reminders that came due while the computer was off show up as one notice the next time you log in.

**Keyboard**, with the calendar focused: ← → or `[` `]` change the month, ↑ ↓ or `{` `}` change the year, Enter or `t` jumps to today, `w` toggles the week start, and Esc closes the panel.

## Sounds

The sounds ship in `sounds/`, all at the same loudness, and play through `pw-play` (PipeWire, part of Omarchy). `complete.wav` and `wont-do.wav` were made for Suzu. The other two come from the [freedesktop sound theme](https://gitlab.freedesktop.org/xdg/xdg-sound-theme), converted to mono and level-matched:

- `delete.wav` is *trash-empty* by Dr. Richard Boulanger et al ([Berklee44v10](http://www.archive.org/details/Berklee44v10)), licensed [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/).
- `reminder.wav` is *dialog-warning* (the theme's *window-attention*) by Ivica Bukvic, from the [Borealis sound theme](http://gnome-look.org/content/show.php/%22Borealis%22+sound+theme?content=12584), licensed [CC BY-SA](https://creativecommons.org/licenses/by-sa/3.0/); this converted copy is shared under the same license.

## Logo

The mark is 鈴 (*suzu*, "bell"), outlined from [Noto Sans CJK JP](https://github.com/notofonts/noto-cjk) Bold, Copyright 2014-2021 Adobe, with Reserved Font Name "Source", licensed under the SIL Open Font License 1.1 (full text in [`assets/OFL.txt`](assets/OFL.txt)). The files are in `assets/`; the panel draws the same outline from `brand/SuzuMark.qml`.

## Data

Tasks live in a local SQLite database at `~/.local/share/quickshell/QML/OfflineStorage/Databases/`. It is not synced or backed up, so copy that folder if you reinstall your system.

## Development

Clone the repository into `~/.config/omarchy/plugins/eaedave.suzu` and run `omarchy plugin enable eaedave.suzu`. The shell caches QML, so restart it after each change:

```sh
omarchy-restart-shell
```

Checks (about a second each):

```sh
omarchy plugin validate .
tests/tasks-test.sh
tests/repeat-test.sh
tests/task-column-test.sh
tests/reminders-test.sh
tests/settings-test.sh
```
