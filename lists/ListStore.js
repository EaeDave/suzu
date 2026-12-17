.pragma library
.import "../tasks/Ids.js" as Ids

// Lists ("Contas a pagar") and the small preferences kept with them, in the
// same database as the tasks (tasks/TaskStore.js opens it and holds the
// schema). Every function takes that handle.

var MAX_NAME = 40
// A list's color is a theme palette name, so it follows the theme; ListColors
// in lists/ turns it into a color. In this order new lists take them.
var COLORS = ["red", "yellow", "green", "cyan", "blue", "magenta"]

function cleanName(name) {
  var text = String(name === undefined || name === null ? "" : name).replace(/\s+/g, " ").trim()
  if (text === "") throw new Error("list name is empty, expected some text")
  if (text.length > MAX_NAME) throw new Error("list name has " + text.length + " characters, expected at most " + MAX_NAME)
  return text
}

function checkColor(color) {
  if (COLORS.indexOf(color) === -1) throw new Error("list color is " + JSON.stringify(color) + ", expected one of " + COLORS.join(", "))
  return color
}

function checkId(id) {
  return Ids.check(id, "list")
}

function stampOf(now) {
  return now || new Date().toISOString()
}

// Names are unique ignoring case among the lists in use, so "Casa" and "casa"
// are one list.
function checkFree(tx, name, exceptId) {
  if (tx.executeSql("SELECT 1 FROM lists WHERE name = ? COLLATE NOCASE AND id != ? AND deleted_at IS NULL", [name, exceptId || ""]).rows.length > 0)
    throw new Error("list \"" + name + "\" already exists, expected a new name")
}

// Every list in use in order, with how many open tasks it holds.
function lists(db) {
  var out = []
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT l.id, l.name, l.color, (SELECT COUNT(*) FROM tasks t WHERE t.list_id = l.id AND t.done_at IS NULL AND t.deleted_at IS NULL) AS open "
      + "FROM lists l WHERE l.deleted_at IS NULL ORDER BY l.position, l.rowid")
    for (var i = 0; i < result.rows.length; i++) {
      var row = result.rows.item(i)
      out.push({ id: row.id, name: row.name, color: row.color, open: row.open })
    }
  })
  return out
}

// The first palette color no list uses yet, or the least used one.
function nextColor(existing) {
  var uses = COLORS.map(function(color) { return existing.filter(function(l) { return l.color === color }).length })
  return COLORS[uses.indexOf(Math.min.apply(null, uses))]
}

function create(db, name, color, now) {
  var text = cleanName(name)
  var id = Ids.newId()
  var stamp = stampOf(now)
  db.transaction(function(tx) {
    checkFree(tx, text, "")
    var used = tx.executeSql("SELECT color FROM lists WHERE deleted_at IS NULL")
    var existing = []
    for (var i = 0; i < used.rows.length; i++) existing.push({ color: used.rows.item(i).color })
    var hue = color === undefined || color === null ? nextColor(existing) : checkColor(color)
    var position = Number(tx.executeSql("SELECT COALESCE(MAX(position), 0) + 1 AS p FROM lists").rows.item(0).p)
    tx.executeSql("INSERT INTO lists (id, name, color, position, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)", [id, text, hue, position, stamp, stamp])
  })
  return id
}

function rename(db, id, name, now) {
  var key = checkId(id)
  var text = cleanName(name)
  db.transaction(function(tx) {
    checkFree(tx, text, key)
    tx.executeSql("UPDATE lists SET name = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", [text, stampOf(now), key])
  })
}

function setColor(db, id, color, now) {
  var key = checkId(id)
  var hue = checkColor(color)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE lists SET color = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", [hue, stampOf(now), key])
  })
}

// Deleting a list keeps its tasks: they move to no list. The list is marked,
// so the deletion can sync.
function remove(db, id, now) {
  var key = checkId(id)
  var stamp = stampOf(now)
  db.transaction(function(tx) {
    tx.executeSql("UPDATE tasks SET list_id = NULL, updated_at = ? WHERE list_id = ?", [stamp, key])
    tx.executeSql("UPDATE lists SET deleted_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", [stamp, stamp, key])
  })
}

// Small choices kept across restarts (the list filter, the rail open or not),
// as JSON.
function pref(db, key, fallback) {
  var value = fallback
  db.readTransaction(function(tx) {
    var result = tx.executeSql("SELECT value FROM prefs WHERE key = ?", [String(key)])
    if (result.rows.length > 0) value = JSON.parse(result.rows.item(0).value)
  })
  return value
}

function setPref(db, key, value) {
  db.transaction(function(tx) {
    tx.executeSql("INSERT OR REPLACE INTO prefs (key, value) VALUES (?, ?)", [String(key), JSON.stringify(value)])
  })
}
