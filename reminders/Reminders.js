.pragma library

// When reminders fall due. A task's reminders are minutes before its HH:MM on
// its day, in local time. `since` is the moment up to which its reminders are
// already handled (the last one sent, or when the task was made or moved), so
// a reminder fires once and never for a time before the task existed.

var MINUTE = 60000

// This shell's run: a library is loaded once per shell, so every bar shares
// it, and a restart makes a new one. Notice ids are only good within it.
var SESSION = String(Date.now()) + "-" + Math.floor(Math.random() * 1e9)

// `daysBefore` moves by calendar days, so it keeps the clock time across a
// daylight saving change where 24 hours would not.
function taskAt(day, time, daysBefore) {
  var d = String(day).split("-")
  var t = String(time).split(":")
  return new Date(Number(d[0]), Number(d[1]) - 1, Number(d[2]) - (daysBefore || 0), Number(t[0]), Number(t[1])).getTime()
}

// When a reminder `offset` minutes before fires: whole days as calendar days.
function fireTime(task, at, offset) {
  return offset % 1440 === 0 ? taskAt(task.day, task.time, offset / 1440) : at - offset * MINUTE
}

// One entry per task with a reminder due by `nowMs`: the latest one, so a task
// whose several reminders all passed while the computer slept warns once.
function due(tasks, nowMs) {
  var out = []
  for (var i = 0; i < tasks.length; i++) {
    var task = tasks[i]
    var at = taskAt(task.day, task.time)
    var since = Date.parse(task.since)
    var fireAt = -1
    for (var j = 0; j < task.reminders.length; j++) {
      var fire = fireTime(task, at, task.reminders[j])
      if (fire > since && fire <= nowMs && fire > fireAt) fireAt = fire
    }
    if (fireAt !== -1) out.push({ task: task, at: at, fireAt: fireAt })
  }
  return out
}

// Habit reminders due on `day` by `nowMs`, from HabitStore.remindersForDay:
// per habit, every time come due that was not sent yet and came after its
// times were set, and the latest of them, the only one to warn (several
// passed while asleep warn once).
function habitsDue(entries, day, nowMs) {
  var out = []
  for (var i = 0; i < entries.length; i++) {
    var entry = entries[i]
    var since = entry.since ? Date.parse(entry.since) : 0
    var due = []
    var latest = ""
    for (var j = 0; j < entry.times.length; j++) {
      var time = entry.times[j]
      var fire = taskAt(day, time)
      if (fire > since && fire <= nowMs && entry.notified.indexOf(time) === -1) {
        due.push(time)
        if (time > latest) latest = time
      }
    }
    if (due.length > 0) out.push({ habit: entry.habit, times: due, latest: latest })
  }
  return out
}

// The notice body is markup (bold and the like, entities decoded), so a title
// listed there is escaped to read as typed.
function escapeBody(text) {
  return String(text).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
}

// omarchy-notification-send reads options until the headline, so a title such
// as "-u" or "--sticky" would be taken for one; a zero-width space before a
// leading dash keeps it text without changing how it looks.
function safeHeadline(text) {
  var s = String(text)
  return s.charAt(0) === "-" ? "\u200B" + s : s
}

// How far the task's time is from now, for the notice: "now", "in 10 min",
// "in 1 hour", "tomorrow"; "" once it passed (the time alone says it).
// `strings` maps the keys remindNow, remindIn, remindInHour, remindTomorrow.
function relative(at, nowMs, strings) {
  var minutes = Math.round((at - nowMs) / MINUTE)
  if (minutes < 0) return ""
  if (minutes === 0) return strings.remindNow
  if (minutes < 60) return strings.remindIn.replace("%1", minutes)
  if (minutes === 60) return strings.remindInHour
  var day = new Date(at)
  var tomorrow = new Date(nowMs)
  tomorrow.setDate(tomorrow.getDate() + 1)
  if (day.toDateString() === tomorrow.toDateString()) return strings.remindTomorrow
  return ""
}
