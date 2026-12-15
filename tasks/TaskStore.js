.pragma library
.import QtQuick.LocalStorage 2.0 as Sql

// Tasks live in the SQLite database Qt bundles (QtQuick.LocalStorage), one
// row per task. Every function takes the handle open() returns, so a test can
// point at its own database.

var DB_NAME = "eaedave.suzu"
var MAX_TITLE = 500
var DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/

// time, remind_offset, notified_at and repeat are unused for now: the
// recurrence (SUZU-3) and reminder (SUZU-4) cards fill them without a migration.
var SCHEMA_V1 = [
  "CREATE TABLE IF NOT EXISTS tasks ("
    + "id INTEGER PRIMARY KEY, "
    + "title TEXT NOT NULL, "
    + "day TEXT NOT NULL, "
    + "priority INTEGER NOT NULL DEFAULT 0, "
    + "done_at TEXT, "
    + "time TEXT, "
    + "remind_offset INTEGER, "
    + "notified_at TEXT, "
    + "repeat TEXT, "
    + "created_at TEXT NOT NULL)",
  "CREATE INDEX IF NOT EXISTS tasks_day ON tasks (day)"
]

function open(name) {
  var dbName = name || DB_NAME
  var db = Sql.LocalStorage.openDatabaseSync(dbName, "", "Suzu tasks", 1000000)
  if (db.version === "") {
    db.changeVersion("", "1", function(tx) {
      for (var i = 0; i < SCHEMA_V1.length; i++) tx.executeSql(SCHEMA_V1[i])
    })
    db = Sql.LocalStorage.openDatabaseSync(dbName, "1", "Suzu tasks", 1000000)
  }
  return db
}

function cleanTitle(title) {
  var text = String(title === undefined || title === null ? "" : title).replace(/\s+/g, " ").trim()
  if (text === "") throw new Error("task title is empty, expected some text")
  if (text.length > MAX_TITLE) throw new Error("task title has " + text.length + " characters, expected at most " + MAX_TITLE)
  return text
}

function checkDay(day) {
  var text = String(day)
  if (!DAY_PATTERN.test(text)) throw new Error("task day is " + JSON.stringify(day) + ", expected YYYY-MM-DD")
  return text
}

// 0 none, 1 low, 2 medium, 3 high.
function checkPriority(priority) {
  var value = Number(priority)
  if (value !== 0 && value !== 1 && value !== 2 && value !== 3) throw new Error("task priority is " + JSON.stringify(priority) + ", expected 0, 1, 2 or 3")
  return value
}

function checkId(id) {
  var value = Number(id)
  if (!(value > 0) || Math.floor(value) !== value) throw new Error("task id is " + JSON.stringify(id) + ", expected a positive integer")
  return value
}

function nowIso(now) {
  return now || new Date().toISOString()
}

function rowsOf(result) {
  var out = []
  for (var i = 0; i < result.rows.length; i++) {
    var row = result.rows.item(i)
    out.push({ id: row.id, title: row.title, day: row.day, priority: row.priority, done: row.done_at !== null && row.done_at !== undefined })
  }
  return out
}

function create(db, title, day, priority, now) {
  var text = cleanTitle(title)
  var key = checkDay(day)
  var level = checkPriority(priority || 0)
  var id = 0
  db.transaction(function(tx) {
    id = Number(tx.executeSql("INSERT INTO tasks (title, day, priority, created_at) VALUES (?, ?, ?, ?)", [text, key, level, nowIso(now)]).insertId)
  })
  return id
}

// The day's own tasks, open ones by priority; on today also the open tasks
// left behind on earlier days.
function listDay(db, day, todayKey) {
  var key = checkDay(day)
  var out = { overdue: [], open: [], done: [] }
  db.readTransaction(function(tx) {
    var own = rowsOf(tx.executeSql("SELECT * FROM tasks WHERE day = ? ORDER BY priority DESC, id", [key]))
    for (var i = 0; i < own.length; i++) (own[i].done ? out.done : out.open).push(own[i])
    if (key === todayKey)
      out.overdue = rowsOf(tx.executeSql("SELECT * FROM tasks WHERE day < ? AND done_at IS NULL ORDER BY day, priority DESC, id", [key]))
  })
  return out
}

// Open tasks per day between two keys, for the dots under the calendar days.
function monthMarks(db, fromKey, toKey, todayKey) {
  var marks = {}
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT day, COUNT(*) AS n FROM tasks WHERE done_at IS NULL AND day BETWEEN ? AND ? GROUP BY day", [checkDay(fromKey), checkDay(toKey)])
    for (var i = 0; i < result.rows.length; i++) {
      var row = result.rows.item(i)
      marks[row.day] = { count: row.n, overdue: row.day < todayKey }
    }
  })
  return marks
}

function setDone(db, id, done, now) {
  var key = checkId(id)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE tasks SET done_at = ? WHERE id = ?", [done ? nowIso(now) : null, key])
  })
}

function setPriority(db, id, priority) {
  var key = checkId(id)
  var level = checkPriority(priority)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE tasks SET priority = ? WHERE id = ?", [level, key])
  })
}

function remove(db, id) {
  var key = checkId(id)
  db.transaction(function(tx) {
    tx.executeSql("DELETE FROM tasks WHERE id = ?", [key])
  })
}
