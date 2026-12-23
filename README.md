<p align="center">
  <img src="assets/suzu-icon.svg" alt="Suzu" width="120">
</p>

<h1 align="center">Suzu</h1>

<p align="center">
  Your day, one click from the clock.<br>
  A calendar with tasks, habits and reminders for the <a href="https://omarchy.org">Omarchy</a> bar, with a widget to match on your phone.
</p>

<p align="center">
  <img src="docs/media/panel.png" alt="The Suzu panel open from the bar: the month on the left, the day's habits and tasks on the right">
</p>

Suzu (鈴) means "little bell" in Japanese. I wanted TickTick's calendar where I already look all day, the clock in the bar, without opening an app or a browser tab. So Suzu takes the clock's place: the bar still shows the time, and a click opens the month with the day's tasks next to it.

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

Check a task on the phone and it leaves the desktop a moment later. Type one on the desktop and it shows up on the phone.

<p align="center">
  <img src="docs/media/sync.gif" alt="Desktop panel and Android widget side by side: a task checked on the phone disappears on the desktop, then a task added on the desktop appears on the phone">
</p>

## What it does

- **Tasks by day.** Time, a star for what matters, an icon, a list with its own color. The calendar marks the days that have something.
- **Repeats.** Daily, weekdays, chosen days of the week, monthly or yearly. Finish one and it moves to the next date.
- **Habits.** Drink 8 glasses, read 20 pages: tap + and watch the bar fill.
- **Reminders that ring.** Up to three per task, with a sound, even with the panel closed. Missed ones wait for you at the next login.
- **A real bell.** The one by the date fills as the day gets done and rings when you check off the last task there. When something is due, the bar's bell drops down on a thread, rings, and stays peeking out until you've seen it: point at it to read what rang and check it off right there, or click to send it back up. A starred task gets a bigger, deeper bell, and after two minutes with nobody at the computer it takes the whole screen. In a fullscreen window you only hear it, and Do Not Disturb keeps it away. `omarchy toggle animations` turns the motion off. On Android the bell comes down from behind the notice, and a starred task lights up a locked phone.
- **Holidays where you live.** Pick your state and city in Brazil and the calendar marks national, state and city holidays and days off, each with the law behind it, plus dates like Mother's Day. Add your own when the city decrees a long weekend.
- **A widget, not an app.** On Android the whole thing lives on your home screen: tick, add and edit without opening anything.
- **Yours, offline first.** Everything works with no account and no internet. Sync is a small server you run yourself, if you want it.

It speaks English and Portuguese, and you can pick one for Suzu alone.

## How it fits together

```mermaid
flowchart LR
  desk["Omarchy panel<br>(its own database)"] <-->|optional| server["Your Suzu server"]
  phone["Android widget<br>(its own database)"] <-->|optional| server
```

Each device keeps its own full copy, so nothing stops when the network does. The server only keeps them in step.

## Get started

```sh
omarchy plugin add https://github.com/EaeDave/suzu.git --enable
```

That's the whole desktop setup. The phone app is in the [releases](https://github.com/EaeDave/suzu/releases).

For the sync server, the Android app and everything else, point your AI agent at [`INSTALL.md`](INSTALL.md). It has every step and how to check each one.

## Credits

The sound `delete.wav` comes from the [freedesktop sound theme](https://gitlab.freedesktop.org/xdg/xdg-sound-theme): *trash-empty* by Dr. Richard Boulanger et al ([Berklee44v10](http://www.archive.org/details/Berklee44v10), [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)). `complete.wav`, `wont-do.wav`, `reminder.wav` and `important.wav` were made for Suzu.

Holiday data comes from [feriados-municipais-br](https://github.com/phsa7/feriados-municipais-br) (CC0) and [feriados-brasil](https://github.com/joaopbini/feriados-brasil) (MIT, [`holidays/LICENSE-feriados-brasil.txt`](holidays/LICENSE-feriados-brasil.txt)), turned into yearly rules by [`holidays/build/build.py`](holidays/build/build.py). Macaé's dates were read from the city's own laws and gazette.

## License

[Functional Source License 1.1, MIT Future License](LICENSE.md) (FSL-1.1-MIT). Use it, change it and run it for anything, at home or at work, your own sync server included. What it does not allow is selling Suzu, or something built from it that competes with it, as a product or service. Each version turns MIT two years after its release.

`BarWidget.qml`, `Panel.qml`, `Model.js` and `WallClock.qml` began as Omarchy's clock and keep its MIT license ([`LICENSE-OMARCHY.txt`](LICENSE-OMARCHY.txt)). The Suzu name and logo are trademarks of David (EaeDave) and are not licensed beyond identifying the original project.
