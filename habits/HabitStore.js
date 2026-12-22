.pragma library
.import "../tasks/Repeat.js" as Repeat
.import "../tasks/Icons.js" as Icons
.import "../tasks/Ids.js" as Ids

// Habits ("Beber água, 12 copos a day") and what was done on each day, in the
// same database as the tasks (tasks/TaskStore.js opens it and holds the
// schema). Every function takes that handle.
//
// A habit is "once" (done in one go: the goal is 1) or "goal" (reach an amount
// in some unit, step by step). It falls on some weekdays and counts from the
// day it was made. Each day's log keeps the goal that day had.

var MAX_TITLE = 60
var MAX_UNIT = 16
var MAX_GOAL = 100000
// Reminder times a habit can have in a day: enough for water every 40 min.
var MAX_TIMES = 24
var MODES = ["once", "goal"]
var ALL_DAYS = [0, 1, 2, 3, 4, 5, 6]
var DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/
var TIME_PATTERN = /^([01]\d|2[0-3]):[0-5]\d$/

function checkId(id) {
  return Ids.check(id, "habit")
}

function stampOf(now) {
  return now || new Date().toISOString()
}

function checkDay(day) {
  var text = String(day)
  if (!DAY_PATTERN.test(text)) throw new Error("habit day is " + JSON.stringify(day) + ", expected YYYY-MM-DD")
  return text
}

// Amounts are user numbers like 0.25 l: three decimals is plenty, and it keeps
// 0.1 + 0.2 from showing as 0.30000000000000004.
function round(value) {
  return Math.round(value * 1000) / 1000
}

function checkAmount(value, name, max) {
  var number = Number(value)
  if (!(number > 0) || number > max) throw new Error("habit " + name + " is " + JSON.stringify(value) + ", expected a number above 0 and at most " + max)
  return round(number)
}

function minutesOf(time) {
  var parts = String(time).split(":")
  return Number(parts[0]) * 60 + Number(parts[1])
}

function timeOf(minutes) {
  var h = Math.floor(minutes / 60)
  var m = minutes % 60
  return (h < 10 ? "0" : "") + h + ":" + (m < 10 ? "0" : "") + m
}

function checkTime(time, name) {
  var text = String(time)
  if (!TIME_PATTERN.test(text)) throw new Error("habit " + name + " is " + JSON.stringify(time) + ", expected HH:MM in 24 hours")
  return text
}

// `count` times spread evenly from `from` to `to`, both included, on 5-minute
// marks, without repeats: 08:00 to 22:00 twelve times is about every 76 min.
// One time is `from` alone.
function spreadTimes(from, to, count) {
  var start = minutesOf(checkTime(from, "first time"))
  var end = minutesOf(checkTime(to, "last time"))
  var n = Number(count)
  if (!(n >= 1 && n <= MAX_TIMES) || Math.floor(n) !== n) throw new Error("habit reminder count is " + JSON.stringify(count) + ", expected a whole number from 1 to " + MAX_TIMES)
  if (n === 1) return [timeOf(start)]
  if (end <= start) throw new Error("habit last time " + to + " is not after the first " + from + ", expected a later time")
  var out = []
  for (var i = 0; i < n; i++) {
    // The ends stay as typed; the ones between fall on 5-minute marks.
    var minutes = i === 0 ? start : i === n - 1 ? end
      : Math.min(end, Math.max(start, Math.round((start + (end - start) * i / (n - 1)) / 5) * 5))
    var time = timeOf(minutes)
    if (out.indexOf(time) === -1) out.push(time)
  }
  return out.sort()
}

function cleanTimes(times) {
  var list = Array.isArray(times) ? times.map(function(t) { return checkTime(t, "reminder time") }) : []
  var unique = list.filter(function(t, i) { return list.indexOf(t) === i }).sort()
  if (unique.length > MAX_TIMES) throw new Error("habit has " + unique.length + " reminder times, expected at most " + MAX_TIMES)
  return unique
}

// Validates what the form sends ({ title, icon, mode, goal, unit, step, days,
// times }) and returns the row to store. A "once" habit has goal and step 1,
// no unit. times (reminders, HH:MM) may be left out: none.
function clean(fields) {
  var title = String(fields.title === undefined || fields.title === null ? "" : fields.title).replace(/\s+/g, " ").trim()
  if (title === "") throw new Error("habit title is empty, expected some text")
  if (title.length > MAX_TITLE) throw new Error("habit title has " + title.length + " characters, expected at most " + MAX_TITLE)
  var icon = fields.icon ? String(fields.icon) : ""
  if (icon !== "" && !Icons.has(icon)) throw new Error("habit icon is " + JSON.stringify(icon) + ", expected a key from Icons.js")
  var mode = String(fields.mode)
  if (MODES.indexOf(mode) === -1) throw new Error("habit mode is " + JSON.stringify(fields.mode) + ", expected one of " + MODES.join(", "))
  var days = Array.isArray(fields.days) ? fields.days.map(Number) : []
  var validDays = days.length > 0 && days.every(function(d, i) { return ALL_DAYS.indexOf(d) !== -1 && days.indexOf(d) === i })
  if (!validDays) throw new Error("habit days are " + JSON.stringify(fields.days) + ", expected distinct weekdays 0-6, at least one")
  var row = { title: title, icon: icon, mode: mode, goal: 1, unit: "", step: 1, days: days.sort().join(","), times: cleanTimes(fields.times) }
  if (mode === "goal") {
    row.goal = checkAmount(fields.goal, "goal", MAX_GOAL)
    row.step = checkAmount(fields.step, "step", row.goal)
    row.unit = String(fields.unit === undefined || fields.unit === null ? "" : fields.unit).replace(/\s+/g, " ").trim()
    if (row.unit.length > MAX_UNIT) throw new Error("habit unit has " + row.unit.length + " characters, expected at most " + MAX_UNIT)
  }
  return row
}

function weekdayOf(day) {
  return Repeat.toUtc(day).getUTCDay()
}

function timesIn(tx, id) {
  var result = tx.executeSql("SELECT time FROM habit_times WHERE habit_id = ? AND deleted_at IS NULL ORDER BY time", [id])
  var out = []
  for (var i = 0; i < result.rows.length; i++) out.push(result.rows.item(i).time)
  return out
}

// A time keeps the id "<habit id>:<time>", so dropping it marks the row and
// adding it back brings the same row back.
function writeTimes(tx, id, times, stamp) {
  var marks = times.map(function() { return "?" }).join(", ")
  tx.executeSql("UPDATE habit_times SET deleted_at = ?, updated_at = ? WHERE habit_id = ? AND deleted_at IS NULL" + (times.length > 0 ? " AND time NOT IN (" + marks + ")" : ""),
    [stamp, stamp, id].concat(times))
  for (var i = 0; i < times.length; i++)
    tx.executeSql("INSERT INTO habit_times (id, habit_id, time, updated_at) VALUES (?, ?, ?, ?) "
      + "ON CONFLICT (id) DO UPDATE SET deleted_at = NULL, updated_at = excluded.updated_at WHERE habit_times.deleted_at IS NOT NULL",
      [id + ":" + times[i], id, times[i], stamp])
}

function rowOf(item) {
  return {
    id: item.id,
    title: item.title,
    icon: item.icon || "",
    mode: item.mode,
    goal: item.goal,
    unit: item.unit,
    step: item.step,
    days: item.days.split(",").map(Number),
    archived: item.archived_at !== null && item.archived_at !== undefined,
    createdDay: item.created_day,
    timesSince: item.times_since || ""
  }
}

// `today` is the day the habit starts counting from; its reminders count
// from `now`, so a time already past today does not warn.
function create(db, fields, today, now) {
  var row = clean(fields)
  var start = checkDay(today)
  var moment = stampOf(now)
  var id = Ids.newId()
  db.transaction(function(tx) {
    var position = Number(tx.executeSql("SELECT COALESCE(MAX(position), 0) + 1 AS p FROM habits").rows.item(0).p)
    tx.executeSql("INSERT INTO habits (id, title, icon, mode, goal, unit, step, days, position, created_day, created_at, times_since, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
      [id, row.title, row.icon || null, row.mode, row.goal, row.unit, row.step, row.days, position, start, moment, moment, moment])
    writeTimes(tx, id, row.times, moment)
  })
  return id
}

// A new goal applies from `today` on: today's log follows it, older days keep
// the goal they had. Changed reminder times, or days that may now hold today,
// count from `now`, so a time already past does not warn.
function update(db, id, fields, today, now) {
  var key = checkId(id)
  var row = clean(fields)
  var from = checkDay(today)
  var stamp = stampOf(now)
  db.transaction(function(tx) {
    var before = tx.executeSql("SELECT days FROM habits WHERE id = ? AND deleted_at IS NULL", [key])
    // Deleted meanwhile (on another computer, once synced): nothing to edit.
    if (before.rows.length === 0) return
    var daysChanged = before.rows.item(0).days !== row.days
    tx.executeSql("UPDATE habits SET title = ?, icon = ?, mode = ?, goal = ?, unit = ?, step = ?, days = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL",
      [row.title, row.icon || null, row.mode, row.goal, row.unit, row.step, row.days, stamp, key])
    tx.executeSql("UPDATE habit_logs SET goal = ?, updated_at = ? WHERE habit_id = ? AND day >= ? AND deleted_at IS NULL", [row.goal, stamp, key, from])
    var timesChanged = timesIn(tx, key).join() !== row.times.join()
    if (timesChanged) writeTimes(tx, key, row.times, stamp)
    if (timesChanged || daysChanged) tx.executeSql("UPDATE habits SET times_since = ? WHERE id = ?", [stamp, key])
  })
}

// Every habit for the Habits page, in order: the active ones, or the archived.
function habits(db, archived) {
  var out = []
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT * FROM habits WHERE deleted_at IS NULL AND archived_at IS " + (archived ? "NOT NULL" : "NULL") + " ORDER BY position, rowid")
    for (var i = 0; i < result.rows.length; i++) {
      var row = rowOf(result.rows.item(i))
      row.times = timesIn(tx, row.id)
      out.push(row)
    }
  })
  return out
}

function habit(db, id) {
  var key = checkId(id)
  var found = null
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT * FROM habits WHERE id = ? AND deleted_at IS NULL", [key])
    if (result.rows.length > 0) {
      found = rowOf(result.rows.item(0))
      found.times = timesIn(tx, key)
    }
  })
  return found
}

// The habits that fall on `day`: active, made on or before it, on its
// weekday. Each carries that day's amount and goal and whether it is done;
// the done ones go last.
function forDay(db, day) {
  var key = checkDay(day)
  var weekday = weekdayOf(key)
  var out = []
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT h.*, l.amount AS log_amount, l.goal AS log_goal FROM habits h "
      + "LEFT JOIN habit_logs l ON l.habit_id = h.id AND l.day = ? AND l.deleted_at IS NULL "
      + "WHERE h.deleted_at IS NULL AND h.archived_at IS NULL AND h.created_day <= ? ORDER BY h.position, h.rowid", [key, key])
    for (var i = 0; i < result.rows.length; i++) {
      var item = result.rows.item(i)
      var row = rowOf(item)
      if (row.days.indexOf(weekday) === -1) continue
      row.amount = item.log_amount === null || item.log_amount === undefined ? 0 : item.log_amount
      // A once habit is done with 1, even on a day logged while it was a goal.
      if (row.mode === "goal" && item.log_goal !== null && item.log_goal !== undefined) row.goal = item.log_goal
      row.done = row.amount >= row.goal
      out.push(row)
    }
  })
  return out.filter(function(h) { return !h.done }).concat(out.filter(function(h) { return h.done }))
}

// Sets the amount done on `day`, never below 0. The first log of a day takes
// the habit's goal as that day's goal. Returns the amount stored. A day's log
// has the id "<habit id>:<day>", so two computers write the same row.
function setAmount(db, id, day, amount, now) {
  var key = checkId(id)
  var dayKey = checkDay(day)
  var value = Number(amount)
  if (!isFinite(value)) throw new Error("habit amount is " + JSON.stringify(amount) + ", expected a number")
  value = round(Math.max(0, value))
  var stamp = stampOf(now)
  db.transaction(function(tx) {
    var current = tx.executeSql("SELECT goal FROM habits WHERE id = ? AND deleted_at IS NULL", [key])
    if (current.rows.length === 0) throw new Error("habit " + key + " does not exist")
    var goal = current.rows.item(0).goal
    tx.executeSql("INSERT INTO habit_logs (id, habit_id, day, amount, goal, updated_at) VALUES (?, ?, ?, ?, ?, ?) "
      + "ON CONFLICT (id) DO UPDATE SET amount = excluded.amount, updated_at = excluded.updated_at", [key + ":" + dayKey, key, dayKey, value, goal, stamp])
  })
  return value
}

// Adds `delta` (the step, or minus it) to `day`'s amount.
function add(db, id, day, delta, now) {
  var key = checkId(id)
  var dayKey = checkDay(day)
  var amount = 0
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT amount FROM habit_logs WHERE id = ? AND deleted_at IS NULL", [key + ":" + dayKey])
    if (result.rows.length > 0) amount = result.rows.item(0).amount
  })
  return setAmount(db, key, dayKey, amount + Number(delta), now)
}

// Archived habits leave the days and the reminders but keep their history.
// Restored, their reminders count from `now`: times past while archived stay
// quiet.
function setArchived(db, id, archived, now) {
  var key = checkId(id)
  var moment = stampOf(now)
  db.transaction(function(tx) {
    if (archived) tx.executeSql("UPDATE habits SET archived_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", [moment, moment, key])
    else tx.executeSql("UPDATE habits SET archived_at = NULL, times_since = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", [moment, moment, key])
  })
}

// Deleting takes the history and the reminders with it: the habit, its logs
// and its times are marked, so the deletion can sync; which notices this
// computer sent goes for good.
function remove(db, id, now) {
  var key = checkId(id)
  var stamp = stampOf(now)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE habit_logs SET deleted_at = ?, updated_at = ? WHERE habit_id = ? AND deleted_at IS NULL", [stamp, stamp, key])
    tx.executeSql("UPDATE habit_times SET deleted_at = ?, updated_at = ? WHERE habit_id = ? AND deleted_at IS NULL", [stamp, stamp, key])
    tx.executeSql("DELETE FROM habit_notified WHERE habit_id = ?", [key])
    tx.executeSql("UPDATE habits SET deleted_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", [stamp, stamp, key])
  })
}

// The habits of `day` that have reminder times, as forDay gives them, each
// with its times, the ones already sent that day and when its times began.
function remindersForDay(db, day) {
  var key = checkDay(day)
  var habitsOfDay = forDay(db, key)
  var out = []
  db.readTransaction(function(tx) {
    for (var i = 0; i < habitsOfDay.length; i++) {
      var times = timesIn(tx, habitsOfDay[i].id)
      if (times.length === 0) continue
      var sent = tx.executeSql("SELECT time FROM habit_notified WHERE habit_id = ? AND day = ?", [habitsOfDay[i].id, key])
      var notified = []
      for (var j = 0; j < sent.rows.length; j++) notified.push(sent.rows.item(j).time)
      out.push({ habit: habitsOfDay[i], times: times, notified: notified, since: habitsOfDay[i].timesSince })
    }
  })
  return out
}

// The habits that warned on `day` after `since` (ms) and got no step, nor other
// times, from then on, each once, at its latest time: what the bar's bell waits
// with, besides the tasks (TaskStore.waiting).
function waiting(db, day, since, nowMs) {
  var key = checkDay(day)
  var parts = key.split("-").map(Number)
  var open = forDay(db, key).filter(function(h) { return !h.done })
  var out = []
  db.readTransaction(function(tx) {
    for (var i = 0; i < open.length; i++) {
      var last = tx.executeSql("SELECT MAX(time) AS time FROM habit_notified WHERE habit_id = ? AND day = ? AND time <> ''", [open[i].id, key]).rows.item(0).time
      if (!last) continue
      var minutes = minutesOf(last)
      var at = new Date(parts[0], parts[1] - 1, parts[2], Math.floor(minutes / 60), minutes % 60).getTime()
      var log = tx.executeSql("SELECT updated_at FROM habit_logs WHERE id = ?", [open[i].id + ":" + key]).rows
      if (at <= since || at > nowMs || at <= Date.parse(open[i].timesSince) || (log.length > 0 && Date.parse(log.item(0).updated_at) >= at)) continue
      open[i].time = last
      out.push(open[i])
    }
  })
  return out
}

// Marks `times` of `day` as handled, so no check sends them again.
function markNotified(db, id, day, times) {
  var key = checkId(id)
  var dayKey = checkDay(day)
  db.transaction(function(tx) {
    for (var i = 0; i < times.length; i++)
      tx.executeSql("INSERT OR IGNORE INTO habit_notified (habit_id, day, time) VALUES (?, ?, ?)", [key, dayKey, checkTime(times[i], "reminder time")])
  })
}

// The id Omarchy gave the notice sent for `time` ("" for the habit's latest
// that day) in shell `session`, so later ones replace it.
function setNotificationId(db, id, day, time, notificationId, session) {
  var value = Number(notificationId)
  if (!(value > 0) || Math.floor(value) !== value) return
  var key = checkId(id)
  var dayKey = checkDay(day)
  var owner = String(session)
  db.transaction(function(tx) {
    if (time === "")
      tx.executeSql("UPDATE habit_notified SET notification_id = ?, session = ? WHERE habit_id = ? AND day = ? AND time = (SELECT MAX(time) FROM habit_notified WHERE habit_id = ? AND day = ?)", [value, owner, key, dayKey, key, dayKey])
    else
      tx.executeSql("UPDATE habit_notified SET notification_id = ?, session = ? WHERE habit_id = ? AND day = ? AND time = ?", [value, owner, key, dayKey, checkTime(time, "reminder time")])
  })
}

// The latest notice of the habit on `day`, or 0. An id from another shell
// session is 0 too: after a restart it may name somebody else's notice.
function lastNotificationId(db, id, day, session) {
  var found = 0
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT notification_id, session FROM habit_notified WHERE habit_id = ? AND day = ? AND notification_id IS NOT NULL ORDER BY time DESC LIMIT 1", [checkId(id), checkDay(day)])
    if (result.rows.length > 0 && result.rows.item(0).session === String(session)) found = Number(result.rows.item(0).notification_id)
  })
  return found
}

// The last 7 days up to `today` and the streak of every active habit, by id,
// from one read of the logs: { week: [{ day, weekday, off, fraction, done }],
// streak }. A day is off before the habit was made or off its weekdays; done
// means that day's goal was met (a "once" habit: 1). The streak counts the
// days in a row with the goal met, back from yesterday, skipping off days;
// today adds one once met and, still open, takes none away.
function weekAndStreak(db, today) {
  var end = checkDay(today)
  var out = {}
  db.readTransaction(function(tx) {
    var habitRows = tx.executeSql("SELECT * FROM habits WHERE archived_at IS NULL AND deleted_at IS NULL")
    var logs = tx.executeSql("SELECT l.habit_id, l.day, l.amount, l.goal FROM habit_logs l JOIN habits h ON h.id = l.habit_id "
      + "WHERE h.archived_at IS NULL AND h.deleted_at IS NULL AND l.deleted_at IS NULL AND l.day <= ?", [end])
    var byHabit = {}
    for (var i = 0; i < logs.rows.length; i++) {
      var log = logs.rows.item(i)
      if (!byHabit[log.habit_id]) byHabit[log.habit_id] = {}
      byHabit[log.habit_id][log.day] = log
    }
    for (var h = 0; h < habitRows.rows.length; h++) {
      var habit = rowOf(habitRows.rows.item(h))
      var days = byHabit[habit.id] || {}
      var stateOf = function(day) {
        var off = day < habit.createdDay || habit.days.indexOf(weekdayOf(day)) === -1
        var log = days[day]
        var goal = habit.mode === "once" ? 1 : (log ? log.goal : habit.goal)
        var amount = log ? log.amount : 0
        return { day: day, weekday: weekdayOf(day), off: off, fraction: off ? 0 : Math.min(1, amount / goal), done: !off && amount >= goal }
      }
      var week = []
      for (var d = 6; d >= 0; d--) week.push(stateOf(Repeat.addDays(end, -d)))
      var streak = stateOf(end).done ? 1 : 0
      for (var cursor = Repeat.addDays(end, -1); cursor >= habit.createdDay; cursor = Repeat.addDays(cursor, -1)) {
        var state = stateOf(cursor)
        if (state.off) continue
        if (!state.done) break
        streak++
      }
      out[habit.id] = { week: week, streak: streak }
    }
  })
  return out
}

// One step on `day` (a "once" habit: done). Returns the habit as forDay gives
// it afterwards, or null when it does not fall on that day.
function step(db, id, day) {
  var key = String(id)
  var habitOfDay = forDay(db, day).filter(function(h) { return h.id === key })[0]
  if (!habitOfDay) return null
  if (habitOfDay.mode === "once") setAmount(db, habitOfDay.id, day, 1)
  else add(db, habitOfDay.id, day, habitOfDay.step)
  return forDay(db, day).filter(function(h) { return h.id === key })[0]
}
