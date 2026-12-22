.pragma library
.import QtQuick.LocalStorage 2.0 as Sql
.import "Repeat.js" as Repeat
.import "Icons.js" as Icons
.import "Ids.js" as Ids

// Tasks live in the SQLite database Qt bundles (QtQuick.LocalStorage), one
// row per task. Every function takes the handle open() returns, so a test can
// point at its own database.

var DB_NAME = "eaedave.suzu"
var MAX_TITLE = 500
var DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/
var TIME_PATTERN = /^([01]\d|2[0-3]):[0-5]\d$/
// Minutes before the task's time a reminder can fire: at time, 5, 10 and 30
// minutes, 1 hour, 1 day.
var REMIND_OFFSETS = [0, 5, 10, 30, 60, 1440]
// More than three warnings for one task is noise (TickTick allows 2 free, 5 paid).
var MAX_REMINDERS = 3

// time is the task's HH:MM on its day. notified_at is the moment up to which
// its reminders are handled: the last one sent, or when the task moved to
// another day, so a moved task never warns for a time already past.
// remind_offset is replaced by reminders in v4. repeat holds a Repeat.js rule.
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

// series_id ties a done copy of a repeating task to the task it came from, so
// unchecking the copy can move the task back. Copies made before v2 are tied
// to the open task with the same title and rule.
var SCHEMA_V2 = [
  "ALTER TABLE tasks ADD COLUMN series_id INTEGER",
  "UPDATE tasks SET series_id = (SELECT s.id FROM tasks s WHERE s.done_at IS NULL AND s.repeat = tasks.repeat AND s.title = tasks.title ORDER BY s.id LIMIT 1) "
    + "WHERE done_at IS NOT NULL AND repeat IS NOT NULL"
]

// wont_do marks a closed task (done_at set) as not done, TickTick's Won't Do.
var SCHEMA_V3 = [
  "ALTER TABLE tasks ADD COLUMN wont_do INTEGER NOT NULL DEFAULT 0"
]

// reminders holds a task's warnings as minutes before its time, ascending and
// comma separated ("0,5,10"), replacing the single remind_offset.
var SCHEMA_V4 = [
  "ALTER TABLE tasks ADD COLUMN reminders TEXT",
  "UPDATE tasks SET reminders = CAST(remind_offset AS TEXT) WHERE remind_offset IS NOT NULL",
  "ALTER TABLE tasks DROP COLUMN remind_offset"
]

// Lists group tasks ("Contas a pagar"): a task is in one list or none
// (list_id NULL). A list's color is a theme palette name (lists/ListStore.js).
// prefs keeps small choices across restarts, like the list filter.
var SCHEMA_V5 = [
  "CREATE TABLE lists (id INTEGER PRIMARY KEY, name TEXT NOT NULL, color TEXT NOT NULL, position INTEGER NOT NULL, created_at TEXT NOT NULL)",
  "CREATE UNIQUE INDEX lists_name ON lists (name COLLATE NOCASE)",
  "ALTER TABLE tasks ADD COLUMN list_id INTEGER",
  "CREATE INDEX tasks_list ON tasks (list_id)",
  "CREATE TABLE prefs (key TEXT PRIMARY KEY, value TEXT)"
]

// The four priorities (0 none to 3 high) become one star: important (1) or
// not (0). Only High was a real "do this first", so it alone keeps the star.
var SCHEMA_V6 = [
  "UPDATE tasks SET priority = CASE WHEN priority = 3 THEN 1 ELSE 0 END",
  "ALTER TABLE tasks RENAME COLUMN priority TO important"
]

// icon is a key from Icons.js shown before the title and in the reminder;
// NULL is none.
var SCHEMA_V7 = [
  "ALTER TABLE tasks ADD COLUMN icon TEXT"
]

// Habits (habits/HabitStore.js): a daily goal ("12 copos") on some weekdays
// ("0,1,...,6", 0 = Sunday). habit_logs holds what was done on a day and the
// goal that day had, so changing the goal never rewrites past days.
var SCHEMA_V8 = [
  "CREATE TABLE habits (id INTEGER PRIMARY KEY, title TEXT NOT NULL, icon TEXT, mode TEXT NOT NULL, goal REAL NOT NULL, unit TEXT NOT NULL DEFAULT '', step REAL NOT NULL, days TEXT NOT NULL, position INTEGER NOT NULL, archived_at TEXT, created_day TEXT NOT NULL, created_at TEXT NOT NULL)",
  "CREATE TABLE habit_logs (habit_id INTEGER NOT NULL, day TEXT NOT NULL, amount REAL NOT NULL, goal REAL NOT NULL, PRIMARY KEY (habit_id, day))"
]

// A habit's reminder times (HH:MM, many a day) and which were sent on a day,
// with the notice's id so the next one replaces it, and the shell session the
// id belongs to (Omarchy numbers notices afresh when the shell restarts).
// times_since is when the times last changed: a time already past then does
// not warn that day.
var SCHEMA_V9 = [
  "ALTER TABLE habits ADD COLUMN times_since TEXT",
  "CREATE TABLE habit_times (habit_id INTEGER NOT NULL, time TEXT NOT NULL, PRIMARY KEY (habit_id, time))",
  "CREATE TABLE habit_notified (habit_id INTEGER NOT NULL, day TEXT NOT NULL, time TEXT NOT NULL, notification_id INTEGER, session TEXT, PRIMARY KEY (habit_id, day, time))"
]

// A version 4 UUID in SQL, the same shape Ids.newId() makes.
var UUID_SQL = "lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || "
  + "substr('89ab', abs(random()) % 4 + 1, 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))"
var NOW_SQL = "strftime('%Y-%m-%dT%H:%M:%fZ', 'now')"

// Ready to sync between computers: ids become UUIDs (Ids.js), every row that
// syncs (tasks, lists, habits, habit_logs, habit_times) records when it last
// changed (updated_at) and is deleted by marking it (deleted_at), so the
// deletion can travel too. A log or a reminder time takes the id
// "<habit id>:<day or time>", so two computers land on the same row. What
// stays on this computer keeps no stamps: prefs, habit_notified and a task's
// notified_at (each computer warns on its own). Rows keep their rowid order,
// which stands for the order they were made.
var SCHEMA_V10 = [
  "CREATE TEMP TABLE map_tasks (old INTEGER PRIMARY KEY, new TEXT NOT NULL)",
  "INSERT INTO map_tasks SELECT id, " + UUID_SQL + " FROM tasks",
  "CREATE TEMP TABLE map_lists (old INTEGER PRIMARY KEY, new TEXT NOT NULL)",
  "INSERT INTO map_lists SELECT id, " + UUID_SQL + " FROM lists",
  "CREATE TEMP TABLE map_habits (old INTEGER PRIMARY KEY, new TEXT NOT NULL)",
  "INSERT INTO map_habits SELECT id, " + UUID_SQL + " FROM habits",

  "CREATE TABLE tasks_v10 (id TEXT PRIMARY KEY, title TEXT NOT NULL, day TEXT NOT NULL, important INTEGER NOT NULL DEFAULT 0, done_at TEXT, time TEXT, "
    + "notified_at TEXT, repeat TEXT, created_at TEXT NOT NULL, series_id TEXT, wont_do INTEGER NOT NULL DEFAULT 0, reminders TEXT, list_id TEXT, icon TEXT, "
    + "updated_at TEXT NOT NULL, deleted_at TEXT)",
  "INSERT INTO tasks_v10 (id, title, day, important, done_at, time, notified_at, repeat, created_at, series_id, wont_do, reminders, list_id, icon, updated_at) "
    + "SELECT m.new, t.title, t.day, t.important, t.done_at, t.time, t.notified_at, t.repeat, t.created_at, "
    + "(SELECT s.new FROM map_tasks s WHERE s.old = t.series_id), t.wont_do, t.reminders, (SELECT l.new FROM map_lists l WHERE l.old = t.list_id), t.icon, t.created_at "
    + "FROM tasks t JOIN map_tasks m ON m.old = t.id ORDER BY t.id",
  "DROP TABLE tasks",
  "ALTER TABLE tasks_v10 RENAME TO tasks",
  "CREATE INDEX tasks_day ON tasks (day)",
  "CREATE INDEX tasks_list ON tasks (list_id)",

  // Names stay unique among the lists in use, checked in ListStore: an index
  // would refuse a deleted name and two computers making the same list.
  "CREATE TABLE lists_v10 (id TEXT PRIMARY KEY, name TEXT NOT NULL, color TEXT NOT NULL, position INTEGER NOT NULL, created_at TEXT NOT NULL, updated_at TEXT NOT NULL, deleted_at TEXT)",
  "INSERT INTO lists_v10 (id, name, color, position, created_at, updated_at) SELECT m.new, l.name, l.color, l.position, l.created_at, l.created_at "
    + "FROM lists l JOIN map_lists m ON m.old = l.id ORDER BY l.id",
  "DROP TABLE lists",
  "ALTER TABLE lists_v10 RENAME TO lists",

  "CREATE TABLE habits_v10 (id TEXT PRIMARY KEY, title TEXT NOT NULL, icon TEXT, mode TEXT NOT NULL, goal REAL NOT NULL, unit TEXT NOT NULL DEFAULT '', step REAL NOT NULL, "
    + "days TEXT NOT NULL, position INTEGER NOT NULL, archived_at TEXT, created_day TEXT NOT NULL, created_at TEXT NOT NULL, times_since TEXT, updated_at TEXT NOT NULL, deleted_at TEXT)",
  "INSERT INTO habits_v10 (id, title, icon, mode, goal, unit, step, days, position, archived_at, created_day, created_at, times_since, updated_at) "
    + "SELECT m.new, h.title, h.icon, h.mode, h.goal, h.unit, h.step, h.days, h.position, h.archived_at, h.created_day, h.created_at, h.times_since, h.created_at "
    + "FROM habits h JOIN map_habits m ON m.old = h.id ORDER BY h.id",
  "DROP TABLE habits",
  "ALTER TABLE habits_v10 RENAME TO habits",

  "CREATE TABLE habit_logs_v10 (id TEXT PRIMARY KEY, habit_id TEXT NOT NULL, day TEXT NOT NULL, amount REAL NOT NULL, goal REAL NOT NULL, updated_at TEXT NOT NULL, deleted_at TEXT)",
  "INSERT INTO habit_logs_v10 (id, habit_id, day, amount, goal, updated_at) SELECT m.new || ':' || l.day, m.new, l.day, l.amount, l.goal, " + NOW_SQL + " "
    + "FROM habit_logs l JOIN map_habits m ON m.old = l.habit_id",
  "DROP TABLE habit_logs",
  "ALTER TABLE habit_logs_v10 RENAME TO habit_logs",
  "CREATE INDEX habit_logs_habit ON habit_logs (habit_id, day)",

  "CREATE TABLE habit_times_v10 (id TEXT PRIMARY KEY, habit_id TEXT NOT NULL, time TEXT NOT NULL, updated_at TEXT NOT NULL, deleted_at TEXT)",
  "INSERT INTO habit_times_v10 (id, habit_id, time, updated_at) SELECT m.new || ':' || t.time, m.new, t.time, " + NOW_SQL + " "
    + "FROM habit_times t JOIN map_habits m ON m.old = t.habit_id",
  "DROP TABLE habit_times",
  "ALTER TABLE habit_times_v10 RENAME TO habit_times",
  "CREATE INDEX habit_times_habit ON habit_times (habit_id)",

  "CREATE TABLE habit_notified_v10 (habit_id TEXT NOT NULL, day TEXT NOT NULL, time TEXT NOT NULL, notification_id INTEGER, session TEXT, PRIMARY KEY (habit_id, day, time))",
  "INSERT INTO habit_notified_v10 SELECT m.new, n.day, n.time, n.notification_id, n.session FROM habit_notified n JOIN map_habits m ON m.old = n.habit_id",
  "DROP TABLE habit_notified",
  "ALTER TABLE habit_notified_v10 RENAME TO habit_notified",

  // The saved list filter held a list's number (JSON); "none" stays.
  "UPDATE prefs SET value = COALESCE((SELECT '\"' || m.new || '\"' FROM map_lists m WHERE m.old = CAST(prefs.value AS INTEGER)), 'null') "
    + "WHERE key = 'lists.filter' AND value GLOB '[0-9]*'",

  "DROP TABLE map_tasks",
  "DROP TABLE map_lists",
  "DROP TABLE map_habits"
]

// What the sync server holds of each row (sync/SyncClient.js): the updated_at
// it last has. A row whose own updated_at differs, or that has none here, is
// a change still to send. Kept apart so no write elsewhere has to know about
// syncing.
var SCHEMA_V11 = [
  "CREATE TABLE sync_state (tbl TEXT NOT NULL, id TEXT NOT NULL, updated_at TEXT NOT NULL, PRIMARY KEY (tbl, id))"
]

// Holidays the owner adds by hand (holidays/HolidayStore.js); yearly 1
// repeats the day's month and day every year. Synced like the lists.
var SCHEMA_V12 = [
  "CREATE TABLE custom_holidays (id TEXT PRIMARY KEY, day TEXT NOT NULL, name TEXT NOT NULL, yearly INTEGER NOT NULL, created_at TEXT NOT NULL, updated_at TEXT NOT NULL, deleted_at TEXT)"
]

// Until when the bell that waits was seen (waiting, see), in one row, "bell".
// Synced, so a click on one device puts the bell away on the others; apart from
// the tasks, or seeing one here could undo an edit made elsewhere.
var SCHEMA_V13 = [
  "CREATE TABLE bell_seen (id TEXT PRIMARY KEY, at TEXT NOT NULL, updated_at TEXT NOT NULL, deleted_at TEXT)"
]

// MIGRATIONS[i] takes the database from version i to i + 1.
var MIGRATIONS = [SCHEMA_V1, SCHEMA_V2, SCHEMA_V3, SCHEMA_V4, SCHEMA_V5, SCHEMA_V6, SCHEMA_V7, SCHEMA_V8, SCHEMA_V9, SCHEMA_V10, SCHEMA_V11, SCHEMA_V12, SCHEMA_V13]

// A list filter: null shows every task, NO_LIST the tasks in no list, a list
// id that list's tasks.
var NO_LIST = "none"

function open(name) {
  var dbName = name || DB_NAME
  var db = Sql.LocalStorage.openDatabaseSync(dbName, "", "Suzu tasks", 1000000)
  for (var version = Number(db.version || 0); version < MIGRATIONS.length; version++) {
    var steps = MIGRATIONS[version]
    db.changeVersion(db.version, String(version + 1), function(tx) {
      for (var i = 0; i < steps.length; i++) tx.executeSql(steps[i])
    })
    db = Sql.LocalStorage.openDatabaseSync(dbName, String(version + 1), "Suzu tasks", 1000000)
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

// Stored as 1 or 0.
function checkImportant(important) {
  if (important !== true && important !== false) throw new Error("task important is " + JSON.stringify(important) + ", expected true or false")
  return important ? 1 : 0
}

function checkId(id) {
  return Ids.check(id, "task")
}

function nowIso(now) {
  return now || new Date().toISOString()
}

// "" or null is no time; otherwise a 24-hour HH:MM.
function checkTime(time) {
  if (time === undefined || time === null || time === "") return null
  var text = String(time)
  if (!TIME_PATTERN.test(text)) throw new Error("task time is " + JSON.stringify(time) + ", expected HH:MM in 24 hours")
  return text
}

// A list of minutes before the task's time, stored ascending as "0,5,10"; empty
// is no reminder (null). Reminders count from the time, so they need one.
function checkReminders(reminders, time) {
  if (reminders === undefined || reminders === null) return null
  if (!Array.isArray(reminders)) throw new Error("task reminders are " + JSON.stringify(reminders) + ", expected a list of minutes")
  if (reminders.length === 0) return null
  if (reminders.length > MAX_REMINDERS) throw new Error("task has " + reminders.length + " reminders, expected at most " + MAX_REMINDERS)
  var values = reminders.map(Number).sort(function(a, b) { return a - b })
  for (var i = 0; i < values.length; i++) {
    if (REMIND_OFFSETS.indexOf(values[i]) === -1) throw new Error("task reminder is " + JSON.stringify(reminders[i]) + ", expected one of " + REMIND_OFFSETS.join(", ") + " minutes")
    if (i > 0 && values[i] === values[i - 1]) throw new Error("task reminder " + values[i] + " is repeated, expected each at most once")
  }
  if (time === null) throw new Error("task reminder has no time, expected a time to count from")
  return values.join(",")
}

function remindersOf(text) {
  return text ? String(text).split(",").map(Number) : []
}

// null (or "") is no list; otherwise the id of a list in use.
function checkListId(tx, listId) {
  if (listId === undefined || listId === null || listId === "") return null
  var key = String(listId)
  if (!Ids.PATTERN.test(key)) throw new Error("task list is " + JSON.stringify(listId) + ", expected a list id")
  if (tx.executeSql("SELECT 1 FROM lists WHERE id = ? AND deleted_at IS NULL", [key]).rows.length === 0) throw new Error("task list " + key + " does not exist")
  return key
}

// The SQL condition for a list filter, to AND into a WHERE. Deleted tasks
// never show.
function filterSql(filter) {
  if (filter === undefined || filter === null) return { sql: "deleted_at IS NULL", args: [] }
  if (filter === NO_LIST) return { sql: "deleted_at IS NULL AND list_id IS NULL", args: [] }
  return { sql: "deleted_at IS NULL AND list_id = ?", args: [String(filter)] }
}

// "" or null is no icon; otherwise a key from Icons.js.
function checkIcon(icon) {
  if (icon === undefined || icon === null || icon === "") return null
  if (!Icons.has(icon)) throw new Error("task icon is " + JSON.stringify(icon) + ", expected a key from Icons.js")
  return String(icon)
}

function checkRepeat(repeat) {
  if (repeat === undefined || repeat === null || repeat === "") return null
  Repeat.parse(repeat)
  return String(repeat)
}

function dueAt(row) {
  var day = row.day.split("-").map(Number)
  var time = row.time ? row.time.split(":").map(Number) : [12, 0]
  return new Date(day[0], day[1] - 1, day[2], time[0], time[1])
}

function dueStamp(row) {
  return dueAt(row).toISOString()
}

// The day `n` days after `key` (both "YYYY-MM-DD").
function shiftDay(key, n) {
  var parts = key.split("-")
  var at = new Date(Number(parts[0]), Number(parts[1]) - 1, Number(parts[2]) + n, 12)
  return doneOnOf(at.toISOString())
}

// The local day (YYYY-MM-DD) a closed task was done, "" while open; done_at
// is UTC, so a task checked at 23:00 must not land on the next day.
function doneOnOf(doneAt) {
  var at = doneAt ? new Date(doneAt) : null
  if (!at || isNaN(at.getTime())) return ""
  var pad = function(n) { return (n < 10 ? "0" : "") + n }
  return at.getFullYear() + "-" + pad(at.getMonth() + 1) + "-" + pad(at.getDate())
}

function taskOf(row) {
  return {
    id: row.id, title: row.title, day: row.day, important: row.important === 1, repeat: row.repeat || "",
    time: row.time || "", reminders: remindersOf(row.reminders), listId: row.list_id || null,
    // A key dropped from the set reads as no icon.
    icon: Icons.has(row.icon) ? row.icon : "",
    done: row.done_at !== null && row.done_at !== undefined, wontDo: !!row.wont_do,
    doneOn: doneOnOf(row.done_at)
  }
}

function rowsOf(result) {
  var out = []
  for (var i = 0; i < result.rows.length; i++) out.push(taskOf(result.rows.item(i)))
  return out
}

function create(db, title, day, important, repeat, time, reminders, listId, icon, now) {
  var text = cleanTitle(title)
  var mark = checkIcon(icon)
  var key = checkDay(day)
  var star = checkImportant(important === undefined ? false : important)
  var rule = checkRepeat(repeat)
  var at = checkTime(time)
  var remind = checkReminders(reminders, at)
  // A repeating task starts on the first day its rule falls on (Weekdays picked
  // on a Saturday starts Monday), so it never sits on a day outside the rule.
  if (rule && !Repeat.occursOn(key, rule)) key = Repeat.nextDate(key, rule)
  var id = Ids.newId()
  var stamp = nowIso(now)
  db.transaction(function(tx) {
    var list = checkListId(tx, listId)
    tx.executeSql("INSERT INTO tasks (id, title, day, important, repeat, time, reminders, list_id, icon, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", [id, text, key, star, rule, at, remind, list, mark, stamp, stamp])
  })
  return id
}

// The day's own tasks, open important ones first; on today also the open tasks
// left behind on earlier days. A repeating task is one row on its next date,
// as in TickTick: later dates show nothing until it is checked. `filter`
// narrows to a list (see NO_LIST); task `keepId`, when given, shows even
// outside it (the edited task, moved to another list).
function listDay(db, day, todayKey, filter, keepId) {
  var key = checkDay(day)
  var where = filterSql(filter)
  if (keepId && filter !== undefined && filter !== null)
    where = { sql: "(" + where.sql + " OR (id = ? AND deleted_at IS NULL))", args: where.args.concat([String(keepId)]) }
  var out = { overdue: [], open: [], done: [], doneHere: [] }
  db.readTransaction(function(tx) {
    // A day reads as a timeline: starred first, then by time, the ones without one last.
    var own = rowsOf(tx.executeSql("SELECT * FROM tasks WHERE day = ? AND " + where.sql + " ORDER BY important DESC, COALESCE(time, '') = '', time, rowid", [key].concat(where.args)))
    for (var i = 0; i < own.length; i++) (own[i].done ? out.done : out.open).push(own[i])
    // Done on this day but due on another, shown here only for reference.
    // done_at is a UTC stamp: the window takes the day either side, then the
    // local day decides.
    var near = rowsOf(tx.executeSql("SELECT * FROM tasks WHERE done_at >= ? AND done_at < ? AND day <> ? AND wont_do = 0 AND " + where.sql + " ORDER BY done_at, rowid", [shiftDay(key, -1), shiftDay(key, 2), key].concat(where.args)))
    for (var j = 0; j < near.length; j++) {
      if (near[j].doneOn !== key) continue
      near[j].doneHere = true
      out.doneHere.push(near[j])
    }
    if (key === todayKey)
      out.overdue = rowsOf(tx.executeSql("SELECT * FROM tasks WHERE day < ? AND done_at IS NULL AND " + where.sql + " ORDER BY day, important DESC, COALESCE(time, '') = '', time, rowid", [key].concat(where.args)))
  })
  return out
}

// What is left for today across every list, for the count on the bar: the
// open tasks of today plus the late ones (today's list without the done),
// and whether any of them is late.
function pendingCount(db, todayKey) {
  var key = checkDay(todayKey)
  var out = { count: 0, late: false }
  db.readTransaction(function(tx) {
    var row = tx.executeSql("SELECT COUNT(*) AS n, COALESCE(SUM(day < ?), 0) AS late FROM tasks WHERE day <= ? AND done_at IS NULL AND deleted_at IS NULL", [key, key]).rows.item(0)
    out = { count: row.n, late: row.late > 0 }
  })
  return out
}

// How much of today is done, across every list: what the panel's bell holds.
// Today's own tasks and the late ones, open or done today; Won't Do ones leave
// both sides, and one of another day done today is not part of today.
function todayProgress(db, todayKey) {
  var key = checkDay(todayKey)
  var out = { done: 0, total: 0 }
  db.readTransaction(function(tx) {
    var open = tx.executeSql("SELECT COUNT(*) AS n FROM tasks WHERE day <= ? AND done_at IS NULL AND deleted_at IS NULL", [key]).rows.item(0).n
    // done_at is a UTC stamp: the window takes the day either side of a late
    // one, then the local day decides (as in listDay).
    var closed = tx.executeSql("SELECT day, done_at FROM tasks WHERE done_at IS NOT NULL AND wont_do = 0 AND deleted_at IS NULL AND (day = ? OR (day < ? AND done_at >= ? AND done_at < ?))", [key, key, shiftDay(key, -1), shiftDay(key, 2)]).rows
    for (var i = 0; i < closed.length; i++)
      if (closed.item(i).day === key || doneOnOf(closed.item(i).done_at) === key) out.done++
    out.total = open + out.done
  })
  return out
}

// Open tasks per day between two keys, for the dots under the calendar days:
// the count, whether the day is past with one still open, and the list of
// each task (null for none), so a dot can take its list's color. `filter`
// narrows to a list and adds its done tasks' lists in doneLists.
function monthMarks(db, fromKey, toKey, todayKey, filter) {
  var from = checkDay(fromKey)
  var to = checkDay(toKey)
  var where = filterSql(filter)
  var marks = {}
  db.readTransaction(function(tx) {
    // A list filter also brings its done tasks (not Won't Do), on the day
    // they were due: there the question is which days have one, not only
    // what is left.
    var filtered = filter !== undefined && filter !== null
    var state = filtered ? "(done_at IS NULL OR wont_do = 0)" : "done_at IS NULL"
    var result = tx.executeSql("SELECT day, list_id, done_at FROM tasks WHERE " + state + " AND day BETWEEN ? AND ? AND " + where.sql + " ORDER BY day, important DESC, rowid", [from, to].concat(where.args))
    for (var i = 0; i < result.rows.length; i++) {
      var row = result.rows.item(i)
      if (!marks[row.day]) marks[row.day] = { count: 0, overdue: false, lists: [], doneLists: [] }
      if (row.done_at) {
        marks[row.day].doneLists.push(row.list_id || null)
        continue
      }
      // Only open tasks make a past day late.
      marks[row.day].overdue = row.day < todayKey
      marks[row.day].count++
      marks[row.day].lists.push(row.list_id || null)
    }
  })
  return marks
}

// The first date after `day` the series falls on that it was not already done.
function nextOpenDate(tx, seriesId, day, rule) {
  var next = Repeat.nextDate(day, rule)
  while (tx.executeSql("SELECT 1 FROM tasks WHERE series_id = ? AND day = ? AND done_at IS NOT NULL AND deleted_at IS NULL", [seriesId, next]).rows.length > 0)
    next = Repeat.nextDate(next, rule)
  return next
}

function rowById(tx, key) {
  var found = tx.executeSql("SELECT * FROM tasks WHERE id = ? AND deleted_at IS NULL", [key])
  if (found.rows.length === 0) throw new Error("task id " + key + " does not exist")
  return found.rows.item(0)
}

function isClosed(row) {
  return row.done_at !== null && row.done_at !== undefined
}

// Closes a task as done or won't do. A repeating task keeps a closed copy on
// its day and moves to its next date counted from that day (the due date, as
// TickTick does), so an overdue one shows once instead of piling up.
// `doneAt` is when it was done (now, or its due day for a late one marked
// done on time); everything else is stamped with `stamp`, the real now.
// Returns the closed row's id: the task's own, or its copy's.
function closeRow(tx, row, stamp, wontDo, doneAt) {
  var closed = doneAt || stamp
  if (!row.repeat) {
    tx.executeSql("UPDATE tasks SET done_at = ?, wont_do = ?, updated_at = ? WHERE id = ?", [closed, wontDo ? 1 : 0, stamp, row.id])
    return row.id
  }
  var copy = Ids.newId()
  tx.executeSql("INSERT INTO tasks (id, title, day, important, done_at, wont_do, repeat, time, reminders, list_id, icon, series_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", [copy, row.title, row.day, row.important, closed, wontDo ? 1 : 0, row.repeat, row.time, row.reminders, row.list_id, row.icon, row.id, stamp, stamp])
  tx.executeSql("UPDATE tasks SET day = ?, notified_at = ?, updated_at = ? WHERE id = ?", [nextOpenDate(tx, row.id, row.day, row.repeat), stamp, stamp, row.id])
  return copy
}

// Reopening a closed copy of a repeating task undoes it: the copy goes and the
// task moves back to that day if it was later. A copy whose task was deleted
// becomes a one-off. Reminders already past stay quiet either way.
function reopenRow(tx, row, stamp) {
  if (row.series_id && tx.executeSql("SELECT 1 FROM tasks WHERE id = ? AND deleted_at IS NULL", [row.series_id]).rows.length > 0) {
    tx.executeSql("UPDATE tasks SET deleted_at = ?, updated_at = ? WHERE id = ?", [stamp, stamp, row.id])
    tx.executeSql("UPDATE tasks SET day = ?, notified_at = ?, updated_at = ? WHERE id = ? AND day > ?", [row.day, stamp, stamp, row.series_id, row.day])
    return
  }
  tx.executeSql("UPDATE tasks SET done_at = NULL, wont_do = 0, repeat = NULL, series_id = NULL, notified_at = ?, updated_at = ? WHERE id = ?", [stamp, stamp, row.id])
}

// Checks or unchecks a task; unchecking also reopens a Won't Do one.
// `onDue` true marks a late task done on its due day (at its time, or noon
// local without one) instead of now: it was done then, only checked late.
// Returns the id that unchecks it again: a repeating task's closed copy has
// one of its own.
function setDone(db, id, done, now, onDue) {
  var key = checkId(id)
  var stamp = nowIso(now)
  var closed = key
  db.transaction(function(tx) {
    var row = rowById(tx, key)
    if (done && !isClosed(row)) closed = closeRow(tx, row, stamp, false, onDue ? dueStamp(row) : null)
    else if (!done && isClosed(row)) reopenRow(tx, row, stamp)
  })
  return closed
}

// Closes an open task without counting it as done (TickTick's Won't Do).
function setWontDo(db, id, now) {
  var key = checkId(id)
  var stamp = nowIso(now)
  db.transaction(function(tx) {
    var row = rowById(tx, key)
    if (!isClosed(row)) closeRow(tx, row, stamp, true)
  })
}

function find(db, id) {
  var key = checkId(id)
  var task = null
  db.readTransaction(function(tx) { task = taskOf(rowById(tx, key)) })
  return task
}

// Changes an open task: `fields` holds any of title, time, reminders, repeat,
// important, listId and icon, validated as in create. A closed task is history and refuses.
// A new time, reminders or day count from now, so a time already past stays
// quiet; a task that gains a repeat moves to the first day of its rule, one
// that loses it stays a one-off where it is (its closed copies stay).
function update(db, id, fields, now) {
  var key = checkId(id)
  var stamp = nowIso(now)
  db.transaction(function(tx) {
    var row = rowById(tx, key)
    if (isClosed(row)) throw new Error("task id " + key + " is closed, expected an open task to edit")
    var has = function(name) { return Object.prototype.hasOwnProperty.call(fields, name) }
    var title = has("title") ? cleanTitle(fields.title) : row.title
    var time = has("time") ? checkTime(fields.time) : row.time
    // Reminders count from the time, so clearing it drops them.
    var reminders = has("reminders") ? checkReminders(fields.reminders, time)
      : time === null ? null : row.reminders
    var rule = has("repeat") ? checkRepeat(fields.repeat) : row.repeat
    var important = has("important") ? checkImportant(fields.important) : row.important
    var list = has("listId") ? checkListId(tx, fields.listId) : row.list_id
    var icon = has("icon") ? checkIcon(fields.icon) : row.icon
    var day = rule && rule !== row.repeat && !Repeat.occursOn(row.day, rule) ? Repeat.nextDate(row.day, rule) : row.day
    var notified = day !== row.day || time !== row.time || reminders !== row.reminders ? stamp : row.notified_at
    tx.executeSql("UPDATE tasks SET title = ?, time = ?, reminders = ?, repeat = ?, important = ?, list_id = ?, icon = ?, day = ?, notified_at = ?, updated_at = ? WHERE id = ?",
      [title, time, reminders, rule, important, list, icon, day, notified, stamp, key])
  })
}

// Open tasks with a time and reminders, for the reminder clock. `since` is the
// moment up to which their reminders are handled.
function pendingReminders(db) {
  var out = []
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT id, title, day, time, important, reminders, icon, notified_at, created_at FROM tasks WHERE done_at IS NULL AND deleted_at IS NULL AND time IS NOT NULL AND reminders IS NOT NULL")
    for (var i = 0; i < result.rows.length; i++) {
      var row = result.rows.item(i)
      out.push({ id: row.id, title: row.title, day: row.day, time: row.time, important: row.important === 1, reminders: remindersOf(row.reminders), icon: Icons.has(row.icon) ? row.icon : "", since: row.notified_at || row.created_at })
    }
  })
  return out
}

// Marks the task's reminders up to `firedAt` (ISO) handled. This computer's
// own bookkeeping: it does not count as a change to sync.
function markNotified(db, id, firedAt) {
  var key = checkId(id)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE tasks SET notified_at = ? WHERE id = ?", [firedAt, key])
  })
}

// How long a task waits to be seen; past it, being late says enough.
var WAIT_MS = 24 * 60 * 60 * 1000

// The moment (ms) what rang until then is seen or too old to wait.
function waitsSince(db, nowMs) {
  var since = nowMs - WAIT_MS
  db.readTransaction(function(tx) {
    var seen = tx.executeSql("SELECT at FROM bell_seen WHERE id = 'bell' AND deleted_at IS NULL").rows
    if (seen.length > 0) since = Math.max(since, Date.parse(seen.item(0).at) || 0)
  })
  return since
}

// The open tasks whose own time came and was warned here, and that were not
// seen yet: what the bell waits with, oldest first. That warning leaves the very
// time in notified_at (markNotified). An edit, a sync or a repeat leaves when it
// came: a task that got a time already gone never rang here, and does not wait.
function waiting(db, nowMs) {
  var out = []
  var today = doneOnOf(new Date(nowMs).toISOString())
  var since = waitsSince(db, nowMs)
  db.readTransaction(function(tx) {
    var rows = tx.executeSql("SELECT * FROM tasks WHERE done_at IS NULL AND deleted_at IS NULL AND time IS NOT NULL AND notified_at IS NOT NULL AND day BETWEEN ? AND ? ORDER BY day, time, rowid",
      [shiftDay(today, -1), today]).rows
    for (var i = 0; i < rows.length; i++) {
      var row = rows.item(i)
      // NaN for a malformed synced day or time, which then never waits.
      var at = dueAt(row).getTime()
      if (at > since && at <= nowMs && Date.parse(row.notified_at) === at) out.push(taskOf(row))
    }
  })
  return out
}

// Everything that rang until now is seen.
function see(db, now) {
  var stamp = nowIso(now)
  db.transaction(function(tx) {
    tx.executeSql("INSERT INTO bell_seen (id, at, updated_at) VALUES ('bell', ?, ?) ON CONFLICT (id) DO UPDATE SET at = excluded.at, updated_at = excluded.updated_at, deleted_at = NULL", [stamp, stamp])
  })
}

// Deleting marks the task, so the deletion can sync.
function remove(db, id, now) {
  var key = checkId(id)
  var stamp = nowIso(now)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE tasks SET deleted_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", [stamp, stamp, key])
  })
}
