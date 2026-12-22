package xyz.eaedave.suzu.sync

import java.io.IOException
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.Tx
import xyz.eaedave.suzu.data.nowIso

/** One row to send or that arrived: its table and its synced columns. */
data class Change(val table: String, val row: JsonObject)

/** The Firebase client setup the server hands out on GET /config. */
data class PushConfig(val projectId: String, val appId: String, val apiKey: String, val senderId: String)

/** The sync choices kept in prefs. `lastAt` and `error` describe the last sync ("" when none). */
data class SyncSettings(
  val on: Boolean = false,
  val url: String = "",
  val token: String = "",
  val server: String = "",
  val rev: Long = 0,
  val lastAt: String = "",
  val error: String = "",
  val push: PushConfig? = null,
)

/**
 * How a sync ended: ok, off (nothing to sync with) or the failure word of [SyncClient.errorOf].
 * `release` is the newest release of the app as the server knows it, when it is not this version.
 */
data class SyncResult(val status: String, val changed: Int = 0, val release: JsonObject? = null) {
  val ok get() = status == OK

  companion object {
    const val OK = "ok"
    const val OFF = "off"
  }
}

/**
 * Keeps the phone's database and the Suzu server in step, ported from
 * sync/SyncClient.js and sync/Sync.qml: send the rows sync_state says are
 * still to send, in batches, and apply what changed elsewhere, the most recent
 * change winning. [cipher] keeps the token unreadable at rest; [appVersion]
 * asks the server for a newer release along with the rows ("" asks nothing).
 */
class SyncClient(
  private val db: Db,
  private val transport: Transport = HttpTransport(),
  private val cipher: TokenCipher = TokenCipher.PLAIN,
  private val appVersion: String = "",
) {
  companion object {
    /** The synced columns, as the server takes them (server/internal/syncing/schema.go). */
    val TABLES: Map<String, List<String>> = linkedMapOf(
      "lists" to listOf("id", "name", "color", "position", "created_at", "updated_at", "deleted_at"),
      "tasks" to listOf("id", "title", "day", "important", "done_at", "time", "repeat", "created_at", "series_id", "wont_do", "reminders", "list_id", "icon", "updated_at", "deleted_at"),
      "habits" to listOf("id", "title", "icon", "mode", "goal", "unit", "step", "days", "position", "archived_at", "created_day", "created_at", "times_since", "updated_at", "deleted_at"),
      "habit_logs" to listOf("id", "habit_id", "day", "amount", "goal", "updated_at", "deleted_at"),
      "habit_times" to listOf("id", "habit_id", "time", "updated_at", "deleted_at"),
      "custom_holidays" to listOf("id", "day", "name", "yearly", "created_at", "updated_at", "deleted_at"),
      "bell_seen" to listOf("id", "at", "updated_at", "deleted_at"),
    )

    /** Rows per request: well under the server's 1000 and its 5 MB. */
    const val BATCH = 200

    /** At most this many requests per sync. */
    const val MAX_ROUNDS = 50

    private val URL = Regex("^https?://[^\\s/]+(/\\S*)?$")

    /** "https://suzu.example.com/" → "https://suzu.example.com"; "" when not an http(s) address. */
    fun cleanUrl(url: String?): String {
      val text = (url ?: "").trim().trimEnd('/')
      return if (URL.matches(text)) text else ""
    }

    /** A failed request in one word for the status line. 0 is no answer at all. */
    fun errorOf(status: Int): String = when (status) {
      401 -> "token"
      0 -> "offline"
      else -> "server"
    }

    // One sync at a time in the process: the worker and Connect share it.
    private val lock = Any()
  }

  private fun Tx.pref(key: String): JsonElement? = first("SELECT value FROM prefs WHERE key = ?", key)?.get("value")?.let { Json.parseToJsonElement(it as String) }

  private fun Tx.setPref(key: String, value: JsonElement) {
    exec("INSERT OR REPLACE INTO prefs (key, value) VALUES (?, ?)", key, value.toString())
  }

  private fun JsonElement?.text(): String = (this as? JsonPrimitive)?.contentOrNull ?: ""

  fun settings(): SyncSettings = db.read { tx ->
    val push = tx.pref("sync.push") as? JsonObject
    SyncSettings(
      on = (tx.pref("sync.on") as? JsonPrimitive)?.booleanOrNull == true,
      url = tx.pref("sync.url").text(),
      token = tx.pref("sync.token").text().let { if (it == "") "" else cipher.decrypt(it) },
      server = tx.pref("sync.server").text(),
      rev = (tx.pref("sync.rev") as? JsonPrimitive)?.longOrNull ?: 0,
      lastAt = tx.pref("sync.lastAt").text(),
      error = tx.pref("sync.error").text(),
      push = push?.let { PushConfig(it["projectId"].text(), it["appId"].text(), it["apiKey"].text(), it["senderId"].text()) },
    )
  }

  /**
   * Saves the server to sync with and turns syncing on. A different server
   * starts over: nothing here is known to be there yet.
   */
  fun connect(url: String, token: String) {
    val address = cleanUrl(url)
    if (address == "") throw IllegalArgumentException("sync server is \"$url\", expected an http(s) address")
    val secret = token.trim()
    if (secret == "") throw IllegalArgumentException("sync token is empty, expected the server's token")
    db.write { tx ->
      if (tx.pref("sync.server").text() != address) {
        tx.exec("DELETE FROM sync_state")
        tx.setPref("sync.rev", JsonPrimitive(0))
        tx.setPref("sync.server", JsonPrimitive(address))
        tx.setPref("sync.push", JsonNull)
      }
      tx.setPref("sync.url", JsonPrimitive(address))
      tx.setPref("sync.token", JsonPrimitive(cipher.encrypt(secret)))
      tx.setPref("sync.on", JsonPrimitive(true))
      tx.setPref("sync.error", JsonPrimitive(""))
    }
  }

  fun setOn(on: Boolean) {
    db.write { tx -> tx.setPref("sync.on", JsonPrimitive(on)) }
  }

  private fun dirtySql(table: String, what: String) =
    "SELECT $what FROM $table t LEFT JOIN sync_state s ON s.tbl = '$table' AND s.id = t.id WHERE s.updated_at IS NULL OR s.updated_at <> t.updated_at"

  /** How many rows are still to send. */
  fun dirtyCount(): Int = db.read { tx -> TABLES.keys.sumOf { (tx.first(dirtySql(it, "COUNT(*) AS n"))!!["n"] as Long).toInt() } }

  /** Up to `limit` rows still to send, in the order they were made. */
  fun pending(limit: Int = BATCH): List<Change> = db.read { tx ->
    val out = ArrayList<Change>()
    for ((table, columns) in TABLES) {
      if (out.size >= limit) break
      val rows = tx.rows(dirtySql(table, columns.joinToString(", ") { "t.$it" }) + " ORDER BY t.rowid LIMIT ?", limit - out.size)
      rows.mapTo(out) { row -> Change(table, JsonObject(columns.associateWith { jsonOf(row[it]) })) }
    }
    out
  }

  private fun jsonOf(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is Long -> JsonPrimitive(value)
    is Double -> JsonPrimitive(value)
    else -> JsonPrimitive(value as String)
  }

  /** A JSON value from the server as SQLite takes it; anything else is refused. */
  private fun sqlOf(value: JsonElement?): Any? {
    if (value == null || value is JsonNull) return null
    val p = value as? JsonPrimitive ?: throw IOException("sync row value is not a plain value")
    if (p.isString) return p.content
    return p.longOrNull ?: p.doubleOrNull ?: throw IOException("sync row value ${p.content} is not a number")
  }

  private fun remember(tx: Tx, table: String, id: String, updatedAt: String) {
    tx.exec("INSERT OR REPLACE INTO sync_state (tbl, id, updated_at) VALUES (?, ?, ?)", table, id, updatedAt)
  }

  /** The server took what was sent (or answers with what beat it, applied next). */
  fun markSent(changes: List<Change>) {
    db.write { tx -> for (c in changes) remember(tx, c.table, c.row["id"].text(), c.row["updated_at"].text()) }
  }

  /**
   * Applies the server's rows: each replaces the row here only when newer.
   * Only the synced columns are written, always as parameters. A task that
   * arrives new, or with another day, time or reminders, counts its reminders
   * from `now`. Returns how many rows changed.
   */
  fun apply(changes: List<Change>, now: String? = null): Int {
    val stamp = nowIso(now)
    var changed = 0
    db.write { tx ->
      for (change in changes) {
        val columns = TABLES[change.table] ?: continue
        val names = columns.toMutableList()
        val values = columns.map { sqlOf(change.row[it]) }.toMutableList()
        val updates = columns.filter { it != "id" }.map { "$it = excluded.$it" }.toMutableList()
        val id = values[0] as? String ?: continue
        val updatedAt = values[columns.indexOf("updated_at")] as? String ?: continue
        if (change.table == "tasks") {
          names.add("notified_at")
          values.add(stamp)
          updates.add(
            "notified_at = CASE WHEN tasks.day IS NOT excluded.day OR tasks.time IS NOT excluded.time OR tasks.reminders IS NOT excluded.reminders " +
              "THEN excluded.notified_at ELSE tasks.notified_at END",
          )
        }
        val marks = names.joinToString(", ") { "?" }
        val n = tx.exec(
          "INSERT INTO ${change.table} (${names.joinToString(", ")}) VALUES ($marks) " +
            "ON CONFLICT (id) DO UPDATE SET ${updates.joinToString(", ")} WHERE excluded.updated_at > ${change.table}.updated_at",
          *values.toTypedArray(),
        )
        if (n > 0) changed++
        remember(tx, change.table, id, updatedAt)
      }
    }
    return changed
  }

  /** The server no longer holds what sync_state says (its cursor went back): send everything again. */
  fun forgetSent() {
    db.write { tx -> tx.exec("DELETE FROM sync_state") }
  }

  fun setRev(rev: Long) {
    db.write { tx -> tx.setPref("sync.rev", JsonPrimitive(rev)) }
  }

  private fun finish(error: String, changed: Int, now: String?): SyncResult {
    db.write { tx ->
      tx.setPref("sync.error", JsonPrimitive(error))
      if (error == "") tx.setPref("sync.lastAt", JsonPrimitive(nowIso(now)))
    }
    return SyncResult(if (error == "") SyncResult.OK else error, changed)
  }

  /**
   * One full sync: requests while the server has more or rows are left, at
   * most [MAX_ROUNDS]. Blocks; run it off the main thread.
   */
  fun sync(now: String? = null): SyncResult = synchronized(lock) {
    val settings = settings()
    if (!settings.on || settings.url == "" || settings.token == "") return SyncResult(SyncResult.OFF)
    var rev = settings.rev
    var changed = 0
    var release: JsonObject? = null
    // In the address: a server from before releases ignores it.
    val address = settings.url + "/sync" + if (appVersion == "") "" else "?app=" + URLEncoder.encode(appVersion, "UTF-8")
    for (round in 0 until MAX_ROUNDS) {
      val changes = pending(BATCH)
      val body = buildJsonObject {
        put("since", rev)
        put("changes", buildJsonArray { changes.forEach { add(buildJsonObject { put("table", it.table); put("row", it.row) }) } })
      }
      val response = try {
        transport.request("POST", address, settings.token, body.toString())
      } catch (_: IOException) {
        return finish(errorOf(0), changed, now)
      }
      // A server from before bell_seen refuses the whole request over it, in these words.
      val refusesBell = response.status == 400 && """.table is \"bell_seen\"""" in response.body
      if (response.status != 200 && !refusesBell) return finish(errorOf(response.status), changed, now)
      // Connect pointed at another server meanwhile: this answer must not
      // mark anything as held by the new one.
      if (settings().server != settings.server) return SyncResult(SyncResult.OK, changed)
      // What the bell was told stays here, and the rest goes.
      if (refusesBell) {
        markSent(changes.filter { it.table == "bell_seen" })
        continue
      }
      val more: Boolean
      val rebuilt: Boolean
      try {
        val answer = Json.parseToJsonElement(response.body).jsonObject
        val newRev = answer["rev"]?.jsonPrimitive?.longOrNull ?: 0
        rebuilt = newRev < rev
        if (rebuilt) forgetSent()
        markSent(changes)
        val incoming = (answer["changes"] as? JsonArray ?: JsonArray(emptyList())).map {
          val o = it.jsonObject
          Change(o["table"].text(), o["row"] as? JsonObject ?: JsonObject(emptyMap()))
        }
        changed += apply(incoming, now)
        setRev(newRev)
        rev = newRev
        release = answer["release"] as? JsonObject
        more = answer["more"]?.jsonPrimitive?.booleanOrNull == true
      } catch (e: Exception) {
        android.util.Log.w("Suzu", "sync answer refused: ${e.message}")
        return finish(errorOf(500), changed, now)
      }
      if (!(more || rebuilt || changes.size == BATCH) || round == MAX_ROUNDS - 1) break
    }
    return finish("", changed, now).copy(release = release)
  }

  /**
   * Asks the server for its push setup and keeps it: null when the server has
   * none or predates /config (404). Throws IOException when unreachable.
   */
  fun fetchPushConfig(): PushConfig? {
    val settings = settings()
    if (settings.url == "" || settings.token == "") return null
    val response = transport.request("GET", settings.url + "/config", settings.token, null)
    val push = if (response.status == 200) Json.parseToJsonElement(response.body).jsonObject["push"] as? JsonObject else null
    db.write { tx -> tx.setPref("sync.push", push ?: JsonNull) }
    return push?.let { PushConfig(it["projectId"].text(), it["appId"].text(), it["apiKey"].text(), it["senderId"].text()) }
  }

  /** Tells the server this phone's FCM token (POST /devices); true when it took it or has no /devices. */
  fun registerDevice(fcmToken: String): Boolean {
    val settings = settings()
    if (settings.url == "" || settings.token == "") return false
    val body = buildJsonObject { put("token", fcmToken) }.toString()
    val status = transport.request("POST", settings.url + "/devices", settings.token, body).status
    return status == 204 || status == 404
  }
}
