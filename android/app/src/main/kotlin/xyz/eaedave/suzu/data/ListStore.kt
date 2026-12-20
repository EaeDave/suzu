package xyz.eaedave.suzu.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** A list in use and how many open tasks it holds. `color` is a palette name (ListStore.COLORS). */
data class TaskList(val id: String, val name: String, val color: String, val open: Int)

/** Lists and the small local preferences, ported from lists/ListStore.js. */
class ListStore internal constructor(private val db: Db) {
  companion object {
    const val MAX_NAME = 40
    /** In this order new lists take them; a palette name, so it follows the theme. */
    val COLORS = listOf("red", "yellow", "green", "cyan", "blue", "magenta")
    private val SPACES = Regex("[\\s\\p{Zs}\\u2028\\u2029\\uFEFF]+") // JS \s; Android ICU rejects (?U)

    fun cleanName(name: String?): String {
      val text = (name ?: "").replace(SPACES, " ").trim()
      if (text == "") throw StoreError("list name is empty, expected some text")
      if (text.length > MAX_NAME) throw StoreError("list name has ${text.length} characters, expected at most $MAX_NAME")
      return text
    }

    fun checkColor(color: String?): String {
      if (color !in COLORS) throw StoreError("list color is ${json(color)}, expected one of ${COLORS.joinToString(", ")}")
      return color!!
    }

    /** The first palette color no list uses yet, or the least used one. */
    fun nextColor(used: List<String>): String = COLORS.minBy { c -> used.count { it == c } }
  }

  // Names are unique ignoring case among the lists in use.
  private fun checkFree(tx: Tx, name: String, exceptId: String) {
    if (tx.exists("SELECT 1 FROM lists WHERE name = ? COLLATE NOCASE AND id != ? AND deleted_at IS NULL", name, exceptId)) {
      throw StoreError("list \"$name\" already exists, expected a new name")
    }
  }

  /** Every list in use in order, with how many open tasks it holds. */
  fun lists(): List<TaskList> = db.read { tx ->
    tx.rows(
      "SELECT l.id, l.name, l.color, (SELECT COUNT(*) FROM tasks t WHERE t.list_id = l.id AND t.done_at IS NULL AND t.deleted_at IS NULL) AS open " +
        "FROM lists l WHERE l.deleted_at IS NULL ORDER BY l.position, l.rowid",
    ).map { TaskList(it["id"].str()!!, it["name"].str()!!, it["color"].str()!!, it["open"].long().toInt()) }
  }

  /** Returns the new list's id; without a color it takes the next free one. */
  fun create(name: String, color: String? = null, now: String? = null): String {
    val text = cleanName(name)
    val id = Ids.newId()
    val stamp = nowIso(now)
    db.write { tx ->
      checkFree(tx, text, "")
      val hue = color?.let { checkColor(it) } ?: nextColor(tx.rows("SELECT color FROM lists WHERE deleted_at IS NULL").map { it["color"].str()!! })
      val position = tx.first("SELECT COALESCE(MAX(position), 0) + 1 AS p FROM lists")!!["p"].long()
      tx.exec("INSERT INTO lists (id, name, color, position, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)", id, text, hue, position, stamp, stamp)
    }
    return id
  }

  fun rename(id: String, name: String, now: String? = null) {
    val key = Ids.check(id, "list")
    val text = cleanName(name)
    db.write { tx ->
      checkFree(tx, text, key)
      tx.exec("UPDATE lists SET name = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", text, nowIso(now), key)
    }
  }

  fun setColor(id: String, color: String, now: String? = null) {
    val key = Ids.check(id, "list")
    val hue = checkColor(color)
    db.write { tx -> tx.exec("UPDATE lists SET color = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", hue, nowIso(now), key) }
  }

  /** Deleting a list keeps its tasks, in no list; the list is marked so the deletion can sync. */
  fun remove(id: String, now: String? = null) {
    val key = Ids.check(id, "list")
    val stamp = nowIso(now)
    db.write { tx ->
      tx.exec("UPDATE tasks SET list_id = NULL, updated_at = ? WHERE list_id = ?", stamp, key)
      tx.exec("UPDATE lists SET deleted_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", stamp, stamp, key)
    }
  }

  /** A local preference (JSON), or null when unset. */
  fun pref(key: String): JsonElement? = db.read { tx ->
    tx.first("SELECT value FROM prefs WHERE key = ?", key)?.get("value").str()?.let { Json.parseToJsonElement(it) }
  }

  fun setPref(key: String, value: JsonElement) {
    db.write { tx -> tx.exec("INSERT OR REPLACE INTO prefs (key, value) VALUES (?, ?)", key, value.toString()) }
  }
}
