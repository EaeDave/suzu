import QtQuick
import Quickshell
import Quickshell.Io
import qs.Commons as Commons
import "../i18n"
import "../tasks/TaskStore.js" as TaskStore
import "../tasks/Icons.js" as Icons
import "../lists/ListStore.js" as ListStore
import "../habits/HabitStore.js" as HabitStore
import "Reminders.js" as Reminders
import "../sounds"

// Sends each task reminder as an Omarchy notification when it falls due, with
// the panel open or closed. Checks as each minute turns, when every reminder
// falls, and on the half minute: one that came due while the computer slept
// arrives then. The first check after the shell starts gathers what came due
// while it was off into one notice. A bar per monitor each runs one: checks run
// one at a time on the shell's thread and mark what they send, so the next finds
// it handled.
//
// Habits warn at their times while the day's goal is not met: the notice shows
// the progress and a button that adds a step on that day (through the clock's
// IPC, habitStep). Each notice replaces the habit's last one that day.
Item {
  id: root

  property var db: TaskStore.open()
  property string omarchyPath: Quickshell.env("OMARCHY_PATH") || "/usr/share/omarchy"
  property bool running: true
  // Played once per check that sends anything, by the bar when its bell rings
  // (barChimes); "" plays nothing. They ship with the plugin, as loud as the
  // task sounds: a starred task at its own time has a bigger, lower bell.
  property string sound: sfx.file("reminder")
  property string importantSound: sfx.file("important")
  property alias player: sfx.player
  Sfx { id: sfx }
  // Tests swap these for a fixed clock and a recorder.
  property var now: function() { return Date.now() }
  property bool started: false

  // The arguments of each notification, just before it is sent.
  signal sent(var args)
  signal chimed()
  // A notice goes out now, for the bar's bell to ring and chime (barChimes);
  // important when it is a starred task's own time.
  signal struck(bool important)
  property bool barChimes: false
  // A habit's notice stays till its step or ✕, as fetching the water takes longer
  // than a notice does; not where the bar's bell waits with it.
  property bool habitsStay: true
  // A sound played for a step from a notice's button.
  signal stepSounded(string name)

  readonly property QtObject strings: Lang

  // The glyph leads the notice (Omarchy draws it large beside a body); the
  // bell unless the task has its own icon.
  function send(headline, description, glyph) {
    var args = [root.omarchyPath + "/bin/omarchy-notification-send", "-g", glyph || "\u{F009C}", "-u", "normal", "--app-name", "Suzu", headline, description]
    root.sent(args)
    Quickshell.execDetached(args)
  }

  // Omarchy's notifications are silent, so the sound is ours. Do Not Disturb
  // hides the notice and silences it too; the check runs in the spawned shell,
  // which gets only fixed paths, never task text. No -q: it hides the answer.
  // The volume comes from the settings (0 to 100), read at each chime.
  function chime(important) {
    var sound = important ? root.importantSound : root.sound
    if (sound === "") return
    root.chimed()
    var volume = (Number(ListStore.pref(root.db, "reminders.volume", 100)) / 100).toFixed(2)
    Quickshell.execDetached(["sh", "-c", '[ "$("$1" notifications isDnd 2>/dev/null)" = on ] || exec "$2" --volume "$4" "$3"', "suzu-chime",
      root.omarchyPath + "/bin/omarchy-shell", root.player, sound, volume])
  }

  // The panel's sound for something done from a notice or the bell's tag, under
  // the panel's settings: the click is yours, Do Not Disturb or not.
  function soundDone() {
    if (ListStore.pref(root.db, "sound.on", true) === false) return
    root.stepSounded("complete")
    Quickshell.execDetached(sfx.command("complete", Number(ListStore.pref(root.db, "sound.volume", 100)) / 100))
  }

  function notice(entry, nowMs) {
    var rel = Reminders.relative(entry.at, nowMs, {
      remindNow: strings.t("remindNow"),
      remindIn: strings.t("remindIn"),
      remindInHour: strings.t("remindInHour"),
      remindTomorrow: strings.t("remindTomorrow")
    })
    root.send(Reminders.safeHeadline(entry.task.title), entry.task.time + (rel ? " · " + rel : ""), Icons.glyph(entry.task.icon))
  }

  function pad2(n) {
    return (n < 10 ? "0" : "") + n
  }

  // The local day of a moment, as YYYY-MM-DD.
  function dayKeyOf(ms) {
    var d = new Date(ms)
    return d.getFullYear() + "-" + root.pad2(d.getMonth() + 1) + "-" + root.pad2(d.getDate())
  }

  // "5/12 copos", escaped (the body is markup); a "once" habit says done or
  // nothing.
  function habitProgress(habit) {
    if (habit.mode === "once") return habit.done ? strings.t("habitDone") : ""
    return Reminders.escapeBody(String(habit.amount) + "/" + String(habit.goal) + (habit.unit !== "" ? " " + habit.unit : ""))
  }

  // A notice for a habit, new or replacing `replaceId`; -p prints its id
  // (a replaced notice that already closed comes back under a new one).
  // A reminder can be `sticky` (habitsStay); the update after a step confirms
  // and leaves on its own. While the goal is not met, a button adds a step
  // through the clock's IPC; its words are fixed, the habit's text never reaches
  // a command.
  function habitArgs(habit, body, replaceId, day, sticky) {
    var args = [root.omarchyPath + "/bin/omarchy-notification-send", "-p"]
    if (replaceId > 0) args.push("-r", String(replaceId))
    if (sticky) args.push("--sticky")
    args.push("-g", Icons.glyph(habit.icon) || "\u{F08C9}", "-u", "normal", "--app-name", "Suzu", Reminders.safeHeadline(habit.title), body)
    if (!habit.done) {
      var label = habit.mode === "once" ? strings.t("habitDoneAction")
        : "+" + String(habit.step) + (habit.unit !== "" ? " " + habit.unit : "")
      args.push("--action", label, root.omarchyPath + "/bin/omarchy-shell", "omarchy.clock", "habitStep", String(habit.id), day)
    }
    return args
  }

  // Every notice keeps the id Omarchy prints, so the next one replaces it.
  Component {
    id: idReader

    Process {
      id: reader
      property string habitId: ""
      property string day: ""
      property string time: ""
      running: true
      stdout: StdioCollector {
        onStreamFinished: {
          HabitStore.setNotificationId(root.db, reader.habitId, reader.day, reader.time, text.trim(), Reminders.SESSION)
          reader.destroy()
        }
      }

      // A notifier that never starts ends neither stream nor process.
      property Timer giveUp: Timer {
        running: true
        interval: 30000
        onTriggered: reader.destroy()
      }
    }
  }

  // `time` is the reminder the notice is for; "" is the habit's latest one
  // that day (an update from its button).
  function sendHabit(args, habitId, day, time) {
    root.sent(args)
    idReader.createObject(root, { command: args, habitId: habitId, day: day, time: time })
  }

  // The notice's button: one step on the notice's day (a 23:50 notice clicked
  // after midnight counts for its own day), and the notice shows the new
  // progress in place (or anew, when its id is from before a restart).
  // Returns false when the habit is not on that day.
  function stepHabit(id, day) {
    var dayKey = /^\d{4}-\d{2}-\d{2}$/.test(String(day)) ? String(day) : root.dayKeyOf(root.now())
    var before = HabitStore.forDay(root.db, dayKey).filter(function(h) { return h.id === String(id) })[0]
    if (!before) return false
    // shortcut: a sticky notice is not told when the panel meets the goal, so
    // its button can be stale; clicking it then only shows the true progress
    // (no step, no sound). Refresh it from the panel if this bites.
    if (before.done) {
      root.sendHabit(root.habitArgs(before, root.habitProgress(before), HabitStore.lastNotificationId(root.db, before.id, dayKey, Reminders.SESSION), dayKey), before.id, dayKey, "")
      return true
    }
    var habit = HabitStore.step(root.db, id, dayKey)
    if (!habit) return false
    root.soundDone()
    var notice = HabitStore.lastNotificationId(root.db, habit.id, dayKey, Reminders.SESSION)
    root.sendHabit(root.habitArgs(habit, root.habitProgress(habit), notice, dayKey), habit.id, dayKey, "")
    return true
  }

  function check() {
    var nowMs = root.now()
    var due = Reminders.due(TaskStore.pendingReminders(root.db), nowMs)
    due.forEach(function(entry) { TaskStore.markNotified(root.db, entry.task.id, new Date(entry.fireAt).toISOString()) })
    var today = root.dayKeyOf(nowMs)
    var habitsDue = Reminders.habitsDue(HabitStore.remindersForDay(root.db, today), today, nowMs)
    habitsDue.forEach(function(entry) { HabitStore.markNotified(root.db, entry.habit.id, today, entry.times) })
    // A habit whose goal is met stays quiet; its times are handled all the same.
    var habitNotices = habitsDue.filter(function(entry) { return !entry.habit.done })
    var missed = !root.started && due.length > 1
    root.started = true
    // Reminders off in the settings: marked as handled, so turning them back
    // on does not bring a pile of old ones, and nothing is shown or played.
    if (ListStore.pref(root.db, "reminders.on", true) === false) return
    if (due.length > 0 || habitNotices.length > 0) {
      var important = due.some(function(entry) { return entry.task.important && entry.fireAt === entry.at })
      if (root.barChimes) root.struck(important)
      else root.chime(important)
    }
    habitNotices.forEach(function(entry) {
      var progress = root.habitProgress(entry.habit)
      var last = HabitStore.lastNotificationId(root.db, entry.habit.id, today, Reminders.SESSION)
      root.sendHabit(root.habitArgs(entry.habit, entry.latest + (progress !== "" ? " · " + progress : ""), last, today, root.habitsStay), entry.habit.id, today, entry.latest)
    })
    if (!missed) {
      due.forEach(function(entry) { root.notice(entry, nowMs) })
      return
    }
    due.sort(function(a, b) { return a.at - b.at })
    root.send(strings.t("remindMissed").arg(due.length), due.map(function(entry) {
      return entry.task.time + "  " + Reminders.escapeBody(entry.task.title)
    }).join("\n"))
  }

  // Arms the next check by the clock, and again after a wake or a clock change
  // (BarWidget.resync): a timer armed before one rings late.
  function resync() {
    tick.interval = 30000 - root.now() % 30000
    tick.restart()
  }

  // Armed before the check: one that fails (a locked database) is not the last.
  Timer {
    id: tick
    running: root.running
    interval: 1
    onTriggered: {
      root.resync()
      root.check()
    }
  }
}
