.pragma library

// Keeps this computer's SQLite and the Suzu server (server/) in step. The
// SQLite stays the panel's database; syncing only sends the rows that changed
// here and applies the rows that changed elsewhere, the most recent change
// winning, as the server decides.
//
// What the server last holds of each row lives in sync_state (TaskStore v11):
// a row whose updated_at differs from it, or that is missing there, is still
// to send. Applying a row from the server records its stamp too, so it is not
// sent back.
//
// A `.pragma library` file is one instance for the whole shell: `shared` is
// seen by every bar's Sync, so only one syncs at a time and all of them see
// its result.

// The synced columns, as the server takes them (server/internal/syncing/schema.go). A
// task's notified_at and the habit_notified and prefs tables stay here.
var TABLES = {
  lists: ["id", "name", "color", "position", "created_at", "updated_at", "deleted_at"],
  tasks: ["id", "title", "day", "important", "done_at", "time", "repeat", "created_at", "series_id", "wont_do", "reminders", "list_id", "icon", "updated_at", "deleted_at"],
  habits: ["id", "title", "icon", "mode", "goal", "unit", "step", "days", "position", "archived_at", "created_day", "created_at", "times_since", "updated_at", "deleted_at"],
  habit_logs: ["id", "habit_id", "day", "amount", "goal", "updated_at", "deleted_at"],
  habit_times: ["id", "habit_id", "time", "updated_at", "deleted_at"],
  custom_holidays: ["id", "day", "name", "yearly", "created_at", "updated_at", "deleted_at"],
  bell_seen: ["id", "at", "updated_at", "deleted_at"]
}

// A server from before bell_seen refuses the whole request over it, in these words.
function refusesBell(status, text) {
  return status === 400 && text.indexOf('.table is \\"bell_seen\\"') !== -1
}

// Rows per request: well under the server's 1000 and its 5 MB.
var BATCH = 200

// wait is the shell's one open GET /sync/wait (Sync.qml), not opened again
// before waitAfter.
var shared = { busy: false, busySince: 0, revision: 0, lastOk: 0, lastAt: "", error: "", failures: 0, lastAttempt: 0,
  wait: null, waitFailures: 0, waitAfter: 0 }

// The sync choices kept in prefs: on or off, the server's address and token,
// and the server the stamps in sync_state belong to.
function settings(db) {
  var out = { on: false, url: "", token: "", server: "", rev: 0 }
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT key, value FROM prefs WHERE key LIKE 'sync.%'")
    for (var i = 0; i < result.rows.length; i++) {
      var row = result.rows.item(i)
      var value = JSON.parse(row.value)
      if (row.key === "sync.on") out.on = value === true
      else if (row.key === "sync.url") out.url = String(value || "")
      else if (row.key === "sync.token") out.token = String(value || "")
      else if (row.key === "sync.server") out.server = String(value || "")
      else if (row.key === "sync.rev") out.rev = Number(value) || 0
    }
  })
  return out
}

function setPref(tx, key, value) {
  tx.executeSql("INSERT OR REPLACE INTO prefs (key, value) VALUES (?, ?)", [key, JSON.stringify(value)])
}

// "https://suzu.example.com/" → "https://suzu.example.com"; "" when it is not
// an http(s) address.
function cleanUrl(url) {
  var text = String(url === undefined || url === null ? "" : url).trim().replace(/\/+$/, "")
  return /^https?:\/\/[^\s/]+(\/\S*)?$/.test(text) ? text : ""
}

// Saves the server to sync with and turns syncing on. A different server
// starts over: nothing here is known to be there yet.
function connect(db, url, token) {
  var address = cleanUrl(url)
  if (address === "") throw new Error("sync server is " + JSON.stringify(url) + ", expected an http(s) address")
  var secret = String(token === undefined || token === null ? "" : token).trim()
  if (secret === "") throw new Error("sync token is empty, expected the server's token")
  db.transaction(function(tx) {
    var current = tx.executeSql("SELECT value FROM prefs WHERE key = 'sync.server'")
    var server = current.rows.length > 0 ? JSON.parse(current.rows.item(0).value) : ""
    if (server !== address) {
      tx.executeSql("DELETE FROM sync_state")
      setPref(tx, "sync.rev", 0)
      setPref(tx, "sync.server", address)
    }
    setPref(tx, "sync.url", address)
    setPref(tx, "sync.token", secret)
    setPref(tx, "sync.on", true)
  })
  shared.failures = 0
  shared.error = ""
}

function setOn(db, on) {
  db.transaction(function(tx) { setPref(tx, "sync.on", on === true) })
  if (!on) shared.error = ""
}

function rowFrom(table, item) {
  var row = {}
  var columns = TABLES[table]
  for (var i = 0; i < columns.length; i++) row[columns[i]] = item[columns[i]] === undefined ? null : item[columns[i]]
  return row
}

function dirtySql(table, what) {
  return "SELECT " + what + " FROM " + table + " t LEFT JOIN sync_state s ON s.tbl = '" + table + "' AND s.id = t.id "
    + "WHERE s.updated_at IS NULL OR s.updated_at <> t.updated_at"
}

// How many rows are still to send.
function dirtyCount(db) {
  var n = 0
  db.readTransaction(function(tx) {
    for (var table in TABLES) n += Number(tx.executeSql(dirtySql(table, "COUNT(*) AS n")).rows.item(0).n)
  })
  return n
}

// Up to `limit` rows still to send, as [{ table, row }].
function pending(db, limit) {
  var out = []
  var max = limit || BATCH
  db.readTransaction(function(tx) {
    for (var table in TABLES) {
      if (out.length >= max) break
      var columns = TABLES[table].map(function(c) { return "t." + c }).join(", ")
      var result = tx.executeSql(dirtySql(table, columns) + " ORDER BY t.rowid LIMIT ?", [max - out.length])
      for (var i = 0; i < result.rows.length; i++) out.push({ table: table, row: rowFrom(table, result.rows.item(i)) })
    }
  })
  return out
}

function remember(tx, table, id, updatedAt) {
  tx.executeSql("INSERT OR REPLACE INTO sync_state (tbl, id, updated_at) VALUES (?, ?, ?)", [table, id, updatedAt])
}

// The server took what was sent (or answers with what beat it, applied next).
function markSent(db, changes) {
  db.transaction(function(tx) {
    for (var i = 0; i < changes.length; i++) remember(tx, changes[i].table, changes[i].row.id, changes[i].row.updated_at)
  })
}

// Applies the server's rows: each replaces the row here only when it is newer.
// A task that arrives new, or with another day, time or reminders, counts its
// reminders from `now`: the computer it was made on already warned for the
// times gone by. Returns how many rows changed.
function apply(db, changes, now) {
  var changed = 0
  var stamp = now || new Date().toISOString()
  db.transaction(function(tx) {
    for (var i = 0; i < changes.length; i++) {
      var table = changes[i].table
      if (!Object.prototype.hasOwnProperty.call(TABLES, table)) continue
      var row = rowFrom(table, changes[i].row)
      var columns = TABLES[table]
      var names = columns.slice()
      var values = columns.map(function(c) { return row[c] })
      var updates = columns.filter(function(c) { return c !== "id" }).map(function(c) { return c + " = excluded." + c })
      if (table === "tasks") {
        names.push("notified_at")
        values.push(stamp)
        updates.push("notified_at = CASE WHEN tasks.day IS NOT excluded.day OR tasks.time IS NOT excluded.time OR tasks.reminders IS NOT excluded.reminders "
          + "THEN excluded.notified_at ELSE tasks.notified_at END")
      }
      var marks = names.map(function() { return "?" }).join(", ")
      var result = tx.executeSql("INSERT INTO " + table + " (" + names.join(", ") + ") VALUES (" + marks + ") "
        + "ON CONFLICT (id) DO UPDATE SET " + updates.join(", ") + " WHERE excluded.updated_at > " + table + ".updated_at", values)
      if (result.rowsAffected > 0) changed++
      remember(tx, table, row.id, row.updated_at)
    }
  })
  if (changed > 0) shared.revision++
  return changed
}

// The server no longer holds what sync_state says (it was rebuilt or restored:
// its cursor went back), so every row here is to send again.
function forgetSent(db) {
  db.transaction(function(tx) { tx.executeSql("DELETE FROM sync_state") })
}

function setRev(db, rev) {
  db.transaction(function(tx) { setPref(tx, "sync.rev", Number(rev) || 0) })
}

// The wait after `failures` failed syncs in a row: 30 s, doubling, at most
// 5 minutes.
function backoff(failures) {
  return failures <= 0 ? 0 : Math.min(300000, 30000 * Math.pow(2, failures - 1))
}

// A failed request in words for the settings line.
function errorOf(status) {
  if (status === 401) return "token"
  if (status === 0) return "offline"
  return "server"
}
