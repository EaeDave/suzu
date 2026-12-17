.pragma library
.import "../tasks/Repeat.js" as Repeat
.import "../tasks/Icons.js" as Icons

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
var MODES = ["once", "goal"]
var ALL_DAYS = [0, 1, 2, 3, 4, 5, 6]
var DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/

function checkId(id) {
  var value = Number(id)
  if (!(value > 0) || Math.floor(value) !== value) throw new Error("habit id is " + JSON.stringify(id) + ", expected a positive integer")
  return value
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

// Validates what the form sends ({ title, icon, mode, goal, unit, step, days })
// and returns the row to store. A "once" habit has goal and step 1, no unit.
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
  var row = { title: title, icon: icon, mode: mode, goal: 1, unit: "", step: 1, days: days.sort().join(",") }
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
    createdDay: item.created_day
  }
}

// `today` is the day the habit starts counting from.
function create(db, fields, today, now) {
  var row = clean(fields)
  var start = checkDay(today)
  var id = 0
  db.transaction(function(tx) {
    var position = Number(tx.executeSql("SELECT COALESCE(MAX(position), 0) + 1 AS p FROM habits").rows.item(0).p)
    id = Number(tx.executeSql("INSERT INTO habits (title, icon, mode, goal, unit, step, days, position, created_day, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
      [row.title, row.icon || null, row.mode, row.goal, row.unit, row.step, row.days, position, start, now || new Date().toISOString()]).insertId)
  })
  return id
}

// A new goal applies from `today` on: today's log follows it, older days keep
// the goal they had.
function update(db, id, fields, today) {
  var key = checkId(id)
  var row = clean(fields)
  var from = checkDay(today)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE habits SET title = ?, icon = ?, mode = ?, goal = ?, unit = ?, step = ?, days = ? WHERE id = ?",
      [row.title, row.icon || null, row.mode, row.goal, row.unit, row.step, row.days, key])
    tx.executeSql("UPDATE habit_logs SET goal = ? WHERE habit_id = ? AND day >= ?", [row.goal, key, from])
  })
}

// Every habit for the Habits page, in order: the active ones, or the archived.
function habits(db, archived) {
  var out = []
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT * FROM habits WHERE archived_at IS " + (archived ? "NOT NULL" : "NULL") + " ORDER BY position, id")
    for (var i = 0; i < result.rows.length; i++) out.push(rowOf(result.rows.item(i)))
  })
  return out
}

function habit(db, id) {
  var key = checkId(id)
  var found = null
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT * FROM habits WHERE id = ?", [key])
    if (result.rows.length > 0) found = rowOf(result.rows.item(0))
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
      + "LEFT JOIN habit_logs l ON l.habit_id = h.id AND l.day = ? "
      + "WHERE h.archived_at IS NULL AND h.created_day <= ? ORDER BY h.position, h.id", [key, key])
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
// the habit's goal as that day's goal. Returns the amount stored.
function setAmount(db, id, day, amount) {
  var key = checkId(id)
  var dayKey = checkDay(day)
  var value = Number(amount)
  if (!isFinite(value)) throw new Error("habit amount is " + JSON.stringify(amount) + ", expected a number")
  value = round(Math.max(0, value))
  db.transaction(function(tx) {
    var current = tx.executeSql("SELECT goal FROM habits WHERE id = ?", [key])
    if (current.rows.length === 0) throw new Error("habit " + key + " does not exist")
    var goal = current.rows.item(0).goal
    tx.executeSql("INSERT INTO habit_logs (habit_id, day, amount, goal) VALUES (?, ?, ?, ?) ON CONFLICT (habit_id, day) DO UPDATE SET amount = excluded.amount", [key, dayKey, value, goal])
  })
  return value
}

// Adds `delta` (the step, or minus it) to `day`'s amount.
function add(db, id, day, delta) {
  var key = checkId(id)
  var dayKey = checkDay(day)
  var amount = 0
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT amount FROM habit_logs WHERE habit_id = ? AND day = ?", [key, dayKey])
    if (result.rows.length > 0) amount = result.rows.item(0).amount
  })
  return setAmount(db, key, dayKey, amount + Number(delta))
}

// Archived habits leave the days and the reminders but keep their history.
function setArchived(db, id, archived, now) {
  var key = checkId(id)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE habits SET archived_at = ? WHERE id = ?", [archived ? (now || new Date().toISOString()) : null, key])
  })
}

// Deleting takes the history with it.
function remove(db, id) {
  var key = checkId(id)
  db.transaction(function(tx) {
    tx.executeSql("DELETE FROM habit_logs WHERE habit_id = ?", [key])
    tx.executeSql("DELETE FROM habits WHERE id = ?", [key])
  })
}
