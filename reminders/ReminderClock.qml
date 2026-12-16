import QtQuick
import Quickshell
import qs.Commons as Commons
import "../tasks/TaskStore.js" as TaskStore
import "../tasks/Icons.js" as Icons
import "../lists/ListStore.js" as ListStore
import "Reminders.js" as Reminders
import "../sounds"

// Sends each task reminder as an Omarchy notification when it falls due, with
// the panel open or closed. Checks every 30 seconds; after a suspend the timer
// fires on wake, so a reminder that came due while asleep arrives then. The
// first check after the shell starts gathers what came due while it was off
// into one notice. A bar per monitor each runs one: checks run one at a time
// on the shell's thread and mark what they send, so the next finds it handled.
Item {
  id: root

  property var db: TaskStore.open()
  property string omarchyPath: Quickshell.env("OMARCHY_PATH") || "/usr/share/omarchy"
  property bool running: true
  // Played once per check that sends anything; "" plays nothing. It ships
  // with the plugin, at the same loudness as the task sounds.
  property string sound: sfx.file("reminder")
  property alias player: sfx.player
  Sfx { id: sfx }
  // Tests swap these for a fixed clock and a recorder.
  property var now: function() { return Date.now() }
  property bool started: false

  // The arguments of each notification, just before it is sent.
  signal sent(var args)
  signal chimed()

  Commons.Translations { id: strings; directory: Qt.resolvedUrl("../i18n") }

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
  function chime() {
    if (root.sound === "") return
    root.chimed()
    var volume = (Number(ListStore.pref(root.db, "reminders.volume", 100)) / 100).toFixed(2)
    Quickshell.execDetached(["sh", "-c", '[ "$("$1" notifications isDnd 2>/dev/null)" = on ] || exec "$2" --volume "$4" "$3"', "suzu-chime",
      root.omarchyPath + "/bin/omarchy-shell", root.player, root.sound, volume])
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

  function check() {
    var nowMs = root.now()
    var due = Reminders.due(TaskStore.pendingReminders(root.db), nowMs)
    due.forEach(function(entry) { TaskStore.markNotified(root.db, entry.task.id, new Date(entry.fireAt).toISOString()) })
    var missed = !root.started && due.length > 1
    root.started = true
    // Reminders off in the settings: marked as handled, so turning them back
    // on does not bring a pile of old ones, and nothing is shown or played.
    if (ListStore.pref(root.db, "reminders.on", true) === false) return
    if (due.length > 0) root.chime()
    if (!missed) {
      due.forEach(function(entry) { root.notice(entry, nowMs) })
      return
    }
    due.sort(function(a, b) { return a.at - b.at })
    root.send(strings.t("remindMissed").arg(due.length), due.map(function(entry) {
      return entry.task.time + "  " + Reminders.escapeBody(entry.task.title)
    }).join("\n"))
  }

  Timer {
    running: root.running
    repeat: true
    triggeredOnStart: true
    interval: 30000
    onTriggered: root.check()
  }
}
