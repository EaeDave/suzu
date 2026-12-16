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
- Click a task to edit it. Changes to time, reminders, repeat, star and list are saved as soon as you pick them. Enter saves the title, Esc drops the typed title, and clicking anywhere else saves it.
- Click the box to complete a task. Right click a task for **Won't do** and **Delete**.
- Repeats: daily, weekdays, weekly on chosen days, monthly, or yearly. Completing a repeating task moves it to its next date.

**Lists**
- The rail left of the calendar holds your lists; » expands it, + adds one. A task's box takes its list's color.
- Click a list to show only its tasks and calendar dots; the choice stays after closing the panel. Right click a list to rename it, change its color, or delete it (its tasks stay, in no list).

**Reminders** arrive as Omarchy notifications with a sound, even when the panel is closed. Do Not Disturb keeps them silent. Reminders that came due while the computer was off show up as one notice the next time you log in.

**Keyboard**, with the calendar focused: ← → or `[` `]` change the month, ↑ ↓ or `{` `}` change the year, Enter or `t` jumps to today, `w` toggles the week start, and Esc closes the panel.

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
```
