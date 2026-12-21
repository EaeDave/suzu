.pragma library
.import "../tasks/Ids.js" as Ids

// The owner's own holidays ("Folga da empresa") and the holiday choices of
// this computer, in the same database as the tasks (tasks/TaskStore.js opens
// it and holds the schema). custom_holidays syncs; the prefs holidays.uf,
// holidays.city and holidays.commemorative stay here. Holidays.js turns both
// into each day's entries.

var MAX_NAME = 60
var DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/

// br.json parsed, once for the whole shell (HolidayData.qml loads it).
var shared = { data: null }

function stampOf(now) {
  return now || new Date().toISOString()
}

function cleanName(name) {
  var text = String(name === undefined || name === null ? "" : name).replace(/\s+/g, " ").trim()
  if (text === "") throw new Error("holiday name is empty, expected some text")
  if (text.length > MAX_NAME) throw new Error("holiday name has " + text.length + " characters, expected at most " + MAX_NAME)
  return text
}

// A real calendar day as YYYY-MM-DD (2026-02-30 is refused).
function checkDay(day) {
  var text = String(day)
  var parts = text.split("-").map(Number)
  var date = new Date(Date.UTC(parts[0], parts[1] - 1, parts[2]))
  if (!DAY_PATTERN.test(text) || date.getUTCMonth() !== parts[1] - 1 || date.getUTCDate() !== parts[2])
    throw new Error("holiday day is " + JSON.stringify(day) + ", expected a date as YYYY-MM-DD")
  return text
}

// Every holiday in use, by month and day.
function list(db) {
  var out = []
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT id, day, name, yearly FROM custom_holidays WHERE deleted_at IS NULL ORDER BY substr(day, 6), day, rowid")
    for (var i = 0; i < result.rows.length; i++) {
      var row = result.rows.item(i)
      out.push({ id: row.id, day: row.day, name: row.name, yearly: Number(row.yearly) === 1 ? 1 : 0 })
    }
  })
  return out
}

function add(db, day, name, yearly, now) {
  var key = checkDay(day)
  var text = cleanName(name)
  var id = Ids.newId()
  var stamp = stampOf(now)
  db.transaction(function(tx) {
    tx.executeSql("INSERT INTO custom_holidays (id, day, name, yearly, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
      [id, key, text, yearly ? 1 : 0, stamp, stamp])
  })
  return id
}

// Marked, so the deletion can sync.
function remove(db, id, now) {
  var key = Ids.check(id, "holiday")
  var stamp = stampOf(now)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE custom_holidays SET deleted_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", [stamp, stamp, key])
  })
}

// Holidays.js options: the state and city chosen here, commemorative dates on
// unless turned off, and the own holidays.
function options(db) {
  var out = { uf: "", city: "", commemorative: true, custom: list(db) }
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT key, value FROM prefs WHERE key LIKE 'holidays.%'")
    for (var i = 0; i < result.rows.length; i++) {
      var row = result.rows.item(i)
      var value = JSON.parse(row.value)
      if (row.key === "holidays.uf") out.uf = String(value || "")
      else if (row.key === "holidays.city") out.city = String(value || "")
      else if (row.key === "holidays.commemorative") out.commemorative = value !== false
    }
  })
  return out
}
