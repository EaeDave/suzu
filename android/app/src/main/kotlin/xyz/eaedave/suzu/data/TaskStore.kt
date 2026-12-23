package xyz.eaedave.suzu.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A task as the widget shows it. Empty strings mean none (time, repeat, icon, doneOn). */
data class Task(
  val id: String,
  val title: String,
  val day: String,
  val important: Boolean,
  val repeat: String,
  val time: String,
  val reminders: List<Int>,
  val listId: String?,
  val icon: String,
  val done: Boolean,
  val wontDo: Boolean,
  /** The local day it was closed, "" while open. */
  val doneOn: String,
  /** Done on the listed day but due on another: shown there only for reference. */
  val doneHere: Boolean = false,
)

data class DayTasks(val overdue: List<Task>, val open: List<Task>, val done: List<Task>, val doneHere: List<Task>)

data class Pending(val count: Int, val late: Boolean)

/** The dots under a calendar day: open tasks, late or not, and each one's list (null for none). */
data class DayMark(val count: Int, val overdue: Boolean, val lists: List<String?>, val doneLists: List<String?>)

data class TaskReminder(
  val id: String,
  val title: String,
  val day: String,
  val time: String,
  val reminders: List<Int>,
  val icon: String,
  val since: String,
  val important: Boolean = false,
)

/**
 * Tasks, ported from tasks/TaskStore.js with the same rules and errors. Store
 * writes never touch syncing: sync_state tells the sync what is left to send.
 */
class TaskStore internal constructor(private val db: Db) {
  companion object {
    const val MAX_TITLE = 500
    /** Minutes before the task's time a reminder can fire. */
    val REMIND_OFFSETS = listOf(0, 5, 10, 30, 60, 1440)
    const val MAX_REMINDERS = 3
    /** The list filter for tasks in no list; null shows every task, an id that list's. */
    const val NO_LIST = "none"
    /** How long a task waits to be seen; past it, being late says enough. */
    private const val WAIT_MS = 24 * 60 * 60_000L

    private val SPACES = Regex("[\\s\\p{Zs}\\u2028\\u2029\\uFEFF]+") // JS \s; Android ICU rejects (?U)
    private val DAY_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val TIME_PATTERN = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

    fun cleanTitle(title: String?): String {
      val text = (title ?: "").replace(SPACES, " ").trim()
      if (text == "") throw StoreError("task title is empty, expected some text")
      if (text.length > MAX_TITLE) throw StoreError("task title has ${text.length} characters, expected at most $MAX_TITLE")
      return text
    }

    fun checkDay(day: String?): String {
      if (day == null || !DAY_PATTERN.matches(day)) throw StoreError("task day is ${json(day)}, expected YYYY-MM-DD")
      return day
    }

    /** "" or null is no time; otherwise a 24-hour HH:MM. */
    fun checkTime(time: String?): String? {
      if (time.isNullOrEmpty()) return null
      if (!TIME_PATTERN.matches(time)) throw StoreError("task time is ${json(time)}, expected HH:MM in 24 hours")
      return time
    }

    /** Minutes before the time, stored ascending as "0,5,10"; empty is none. They need a time. */
    fun checkReminders(reminders: List<Int>?, time: String?): String? {
      if (reminders.isNullOrEmpty()) return null
      if (reminders.size > MAX_REMINDERS) throw StoreError("task has ${reminders.size} reminders, expected at most $MAX_REMINDERS")
      val values = reminders.sorted()
      values.forEachIndexed { i, v ->
        if (v !in REMIND_OFFSETS) throw StoreError("task reminder is $v, expected one of ${REMIND_OFFSETS.joinToString(", ")} minutes")
        if (i > 0 && v == values[i - 1]) throw StoreError("task reminder $v is repeated, expected each at most once")
      }
      if (time == null) throw StoreError("task reminder has no time, expected a time to count from")
      return values.joinToString(",")
    }

    /** "" or null is no icon; otherwise a key from Icons. */
    fun checkIcon(icon: String?): String? {
      if (icon.isNullOrEmpty()) return null
      if (!Icons.has(icon)) throw StoreError("task icon is ${json(icon)}, expected a key from Icons.js")
      return icon
    }

    fun checkRepeat(repeat: String?): String? {
      if (repeat.isNullOrEmpty()) return null
      Repeat.parse(repeat)
      return repeat
    }

    fun remindersOf(text: String?): List<Int> = if (text.isNullOrEmpty()) emptyList() else text.split(",").mapNotNull { it.trim().toIntOrNull() }

    /** The local day (YYYY-MM-DD) of a UTC stamp, "" for none. */
    fun doneOnOf(doneAt: String?): String =
      runCatching { Instant.parse(doneAt).atZone(ZoneId.systemDefault()).toLocalDate().toString() }.getOrDefault("")

    /**
     * The task's due moment: its day at its time, or noon local without one.
     * Synced rows are outside input: a bad time counts as none, a bad day gives null (done now).
     */
    private fun dueStamp(row: Row): String? {
      val time = row["time"].str()?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: LocalTime.NOON
      val day = runCatching { LocalDate.parse(row["day"].str()) }.getOrNull() ?: return null
      return isoOf(day.atTime(time).atZone(ZoneId.systemDefault()).toInstant())
    }

    internal fun taskOf(row: Row) = Task(
      id = row["id"].str()!!,
      title = row["title"].str()!!,
      day = row["day"].str()!!,
      important = row["important"].long() == 1L,
      repeat = row["repeat"].str() ?: "",
      time = row["time"].str() ?: "",
      reminders = remindersOf(row["reminders"].str()),
      listId = row["list_id"].str(),
      icon = row["icon"].str().takeIf { Icons.has(it) } ?: "",
      done = row["done_at"] != null,
      wontDo = row["wont_do"].long() != 0L,
      doneOn = doneOnOf(row["done_at"].str()),
    )
  }

  private class Filter(val sql: String, val args: List<Any?>)

  private fun filterSql(filter: String?): Filter = when (filter) {
    null -> Filter("deleted_at IS NULL", emptyList())
    NO_LIST -> Filter("deleted_at IS NULL AND list_id IS NULL", emptyList())
    else -> Filter("deleted_at IS NULL AND list_id = ?", listOf(filter))
  }

  /** null (or "") is no list; otherwise the id of a list in use. */
  private fun checkListId(tx: Tx, listId: String?): String? {
    if (listId.isNullOrEmpty()) return null
    if (!Ids.PATTERN.matches(listId)) throw StoreError("task list is ${json(listId)}, expected a list id")
    if (!tx.exists("SELECT 1 FROM lists WHERE id = ? AND deleted_at IS NULL", listId)) throw StoreError("task list $listId does not exist")
    return listId
  }

  private fun Tx.tasks(sql: String, args: List<Any?>) = rows(sql, *args.toTypedArray()).map(::taskOf)

  /** Returns the new task's id. A repeating task starts on the first day its rule falls on. */
  fun create(
    title: String,
    day: String,
    important: Boolean = false,
    repeat: String? = null,
    time: String? = null,
    reminders: List<Int>? = null,
    listId: String? = null,
    icon: String? = null,
    now: String? = null,
  ): String {
    val text = cleanTitle(title)
    val mark = checkIcon(icon)
    var key = checkDay(day)
    val rule = checkRepeat(repeat)
    val at = checkTime(time)
    val remind = checkReminders(reminders, at)
    if (rule != null && !Repeat.occursOn(key, rule)) key = Repeat.nextDate(key, rule)
    val id = Ids.newId()
    val stamp = nowIso(now)
    db.write { tx ->
      val list = checkListId(tx, listId)
      tx.exec(
        "INSERT INTO tasks (id, title, day, important, repeat, time, reminders, list_id, icon, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        id, text, key, if (important) 1 else 0, rule, at, remind, list, mark, stamp, stamp,
      )
    }
    return id
  }

  /**
   * The day's own tasks, open important ones first; on today also the open
   * tasks left behind on earlier days. A repeating task is one row on its next
   * date. `filter` narrows to a list (see NO_LIST); `keepId` shows that task
   * even outside it (the one being edited, moved to another list).
   */
  fun listDay(day: String, todayKey: String, filter: String? = null, keepId: String? = null): DayTasks {
    val key = checkDay(day)
    var where = filterSql(filter)
    if (keepId != null && filter != null) where = Filter("(${where.sql} OR (id = ? AND deleted_at IS NULL))", where.args + keepId)
    return db.read { tx ->
      // A day reads as a timeline: starred first, then by time, the ones without one last.
      val own = tx.tasks("SELECT * FROM tasks WHERE day = ? AND ${where.sql} ORDER BY important DESC, COALESCE(time, '') = '', time, rowid", listOf(key) + where.args)
      // done_at is a UTC stamp: the window takes the day either side, then the local day decides.
      val near = tx.tasks(
        "SELECT * FROM tasks WHERE done_at >= ? AND done_at < ? AND day <> ? AND wont_do = 0 AND ${where.sql} ORDER BY done_at, rowid",
        listOf(Repeat.addDays(key, -1), Repeat.addDays(key, 2), key) + where.args,
      )
      val overdue = if (key == todayKey) {
        tx.tasks("SELECT * FROM tasks WHERE day < ? AND done_at IS NULL AND ${where.sql} ORDER BY day, important DESC, COALESCE(time, '') = '', time, rowid", listOf(key) + where.args)
      } else emptyList()
      DayTasks(
        overdue = overdue,
        open = own.filter { !it.done },
        done = own.filter { it.done },
        doneHere = near.filter { it.doneOn == key }.map { it.copy(doneHere = true) },
      )
    }
  }

  /** What is left for today across every list: open tasks of today plus the late ones. */
  fun pendingCount(todayKey: String): Pending {
    val key = checkDay(todayKey)
    return db.read { tx ->
      val row = tx.first("SELECT COUNT(*) AS n, COALESCE(SUM(day < ?), 0) AS late FROM tasks WHERE day <= ? AND done_at IS NULL AND deleted_at IS NULL", key, key)!!
      Pending(row["n"].long().toInt(), row["late"].long() > 0)
    }
  }

  /**
   * Open tasks per day between two keys, for the calendar dots. A list filter
   * also brings that list's done tasks (not Won't Do) in doneLists.
   */
  fun monthMarks(fromKey: String, toKey: String, todayKey: String, filter: String? = null): Map<String, DayMark> {
    val from = checkDay(fromKey)
    val to = checkDay(toKey)
    val where = filterSql(filter)
    val state = if (filter != null) "(done_at IS NULL OR wont_do = 0)" else "done_at IS NULL"
    val rows = db.read { tx ->
      tx.rows("SELECT day, list_id, done_at FROM tasks WHERE $state AND day BETWEEN ? AND ? AND ${where.sql} ORDER BY day, important DESC, rowid", from, to, *where.args.toTypedArray())
    }
    val out = LinkedHashMap<String, DayMark>()
    for (row in rows) {
      val day = row["day"].str()!!
      val mark = out[day] ?: DayMark(0, false, emptyList(), emptyList())
      out[day] = if (row["done_at"] != null) mark.copy(doneLists = mark.doneLists + row["list_id"].str())
      else mark.copy(count = mark.count + 1, overdue = day < todayKey, lists = mark.lists + row["list_id"].str())
    }
    return out
  }

  private fun nextOpenDate(tx: Tx, seriesId: String, day: String, rule: String): String {
    var next = Repeat.nextDate(day, rule)
    while (tx.exists("SELECT 1 FROM tasks WHERE series_id = ? AND day = ? AND done_at IS NOT NULL AND deleted_at IS NULL", seriesId, next)) next = Repeat.nextDate(next, rule)
    return next
  }

  private fun rowById(tx: Tx, key: String): Row =
    tx.first("SELECT * FROM tasks WHERE id = ? AND deleted_at IS NULL", key) ?: throw StoreError("task id $key does not exist")

  private fun isClosed(row: Row) = row["done_at"] != null

  // A repeating task keeps a closed copy on its day and moves to its next date
  // counted from that day, so an overdue one shows once instead of piling up.
  private fun closeRow(tx: Tx, row: Row, stamp: String, wontDo: Boolean, doneAt: String?) {
    val closed = doneAt ?: stamp
    val id = row["id"].str()!!
    val repeat = row["repeat"].str()
    if (repeat == null) {
      tx.exec("UPDATE tasks SET done_at = ?, wont_do = ?, updated_at = ? WHERE id = ?", closed, if (wontDo) 1 else 0, stamp, id)
      return
    }
    tx.exec(
      "INSERT INTO tasks (id, title, day, important, done_at, wont_do, repeat, time, reminders, list_id, icon, series_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
      Ids.newId(), row["title"], row["day"], row["important"], closed, if (wontDo) 1 else 0, repeat, row["time"], row["reminders"], row["list_id"], row["icon"], id, stamp, stamp,
    )
    tx.exec("UPDATE tasks SET day = ?, notified_at = ?, updated_at = ? WHERE id = ?", nextOpenDate(tx, id, row["day"].str()!!, repeat), stamp, stamp, id)
  }

  // Reopening a closed copy of a repeating task undoes it: the copy goes and
  // the task moves back to that day if it was later. A copy whose task was
  // deleted becomes a one-off.
  private fun reopenRow(tx: Tx, row: Row, stamp: String) {
    val series = row["series_id"].str()
    val id = row["id"].str()!!
    if (series != null && tx.exists("SELECT 1 FROM tasks WHERE id = ? AND deleted_at IS NULL", series)) {
      tx.exec("UPDATE tasks SET deleted_at = ?, updated_at = ? WHERE id = ?", stamp, stamp, id)
      tx.exec("UPDATE tasks SET day = ?, notified_at = ?, updated_at = ? WHERE id = ? AND day > ?", row["day"], stamp, stamp, series, row["day"])
      return
    }
    tx.exec("UPDATE tasks SET done_at = NULL, wont_do = 0, repeat = NULL, series_id = NULL, notified_at = ?, updated_at = ? WHERE id = ?", stamp, stamp, id)
  }

  /**
   * Checks or unchecks a task; unchecking also reopens a Won't Do one. `onDue`
   * marks a late task done on its due day (at its time, or noon) instead of now.
   */
  fun setDone(id: String, done: Boolean, now: String? = null, onDue: Boolean = false) {
    val key = Ids.check(id, "task")
    val stamp = nowIso(now)
    db.write { tx ->
      val row = rowById(tx, key)
      if (done && !isClosed(row)) closeRow(tx, row, stamp, false, if (onDue) dueStamp(row) else null)
      else if (!done && isClosed(row)) reopenRow(tx, row, stamp)
    }
  }

  /** Closes an open task without counting it as done (TickTick's Won't Do). */
  fun setWontDo(id: String, now: String? = null) {
    val key = Ids.check(id, "task")
    val stamp = nowIso(now)
    db.write { tx ->
      val row = rowById(tx, key)
      if (!isClosed(row)) closeRow(tx, row, stamp, true, null)
    }
  }

  fun find(id: String): Task {
    val key = Ids.check(id, "task")
    return db.read { tx -> taskOf(rowById(tx, key)) }
  }

  /**
   * Changes an open task; null keeps a field, "" (or an empty list) clears it,
   * validated as in create. A closed task refuses. A new time, reminders or day
   * count from now; gaining a repeat moves to the rule's first day.
   */
  fun update(
    id: String,
    title: String? = null,
    time: String? = null,
    reminders: List<Int>? = null,
    repeat: String? = null,
    important: Boolean? = null,
    listId: String? = null,
    icon: String? = null,
    now: String? = null,
  ) {
    val key = Ids.check(id, "task")
    val stamp = nowIso(now)
    db.write { tx ->
      val row = rowById(tx, key)
      if (isClosed(row)) throw StoreError("task id $key is closed, expected an open task to edit")
      val newTitle = if (title != null) cleanTitle(title) else row["title"].str()
      val newTime = if (time != null) checkTime(time) else row["time"].str()
      // Reminders count from the time, so clearing it drops them.
      val newReminders = if (reminders != null) checkReminders(reminders, newTime) else if (newTime == null) null else row["reminders"].str()
      val rule = if (repeat != null) checkRepeat(repeat) else row["repeat"].str()
      val star = if (important != null) (if (important) 1L else 0L) else row["important"].long()
      val list = if (listId != null) checkListId(tx, listId) else row["list_id"].str()
      val mark = if (icon != null) checkIcon(icon) else row["icon"].str()
      val oldDay = row["day"].str()!!
      val day = if (rule != null && rule != row["repeat"] && !Repeat.occursOn(oldDay, rule)) Repeat.nextDate(oldDay, rule) else oldDay
      val notified = if (day != oldDay || newTime != row["time"] || newReminders != row["reminders"]) stamp else row["notified_at"].str()
      tx.exec(
        "UPDATE tasks SET title = ?, time = ?, reminders = ?, repeat = ?, important = ?, list_id = ?, icon = ?, day = ?, notified_at = ?, updated_at = ? WHERE id = ?",
        newTitle, newTime, newReminders, rule, star, list, mark, day, notified, stamp, key,
      )
    }
  }

  /** Open tasks with a time and reminders; `since` is the moment up to which they are handled. */
  fun pendingReminders(): List<TaskReminder> = db.read { tx ->
    tx.rows("SELECT id, title, day, time, important, reminders, icon, notified_at, created_at FROM tasks WHERE done_at IS NULL AND deleted_at IS NULL AND time IS NOT NULL AND reminders IS NOT NULL")
      .map {
        TaskReminder(
          it["id"].str()!!, it["title"].str()!!, it["day"].str()!!, it["time"].str()!!, remindersOf(it["reminders"].str()),
          it["icon"].str().takeIf { k -> Icons.has(k) } ?: "", it["notified_at"].str() ?: it["created_at"].str()!!, it["important"].long() == 1L,
        )
      }
  }

  /** Marks the task's reminders up to `firedAt` handled; local bookkeeping, not a change to sync. */
  fun markNotified(id: String, firedAt: String) {
    val key = Ids.check(id, "task")
    db.write { tx -> tx.exec("UPDATE tasks SET notified_at = ? WHERE id = ?", firedAt, key) }
  }

  /** The moment what rang until then is seen or too old to wait. */
  fun waitsSince(now: Long): Long {
    val seen = db.read { it.first("SELECT at FROM bell_seen WHERE id = 'bell' AND deleted_at IS NULL") }?.get("at").str()
    return maxOf(now - WAIT_MS, millisOf(seen) ?: 0)
  }

  /**
   * The open tasks whose own time came and was warned here, and that were not
   * seen yet: what the bell waits with, oldest first. That warning leaves the
   * very time in notified_at ([markNotified]). An edit, a sync or a repeat leaves
   * when it came: a task that got a time already gone never rang here.
   */
  fun waiting(now: Long): List<Task> {
    val since = waitsSince(now)
    val today = doneOnOf(isoOf(Instant.ofEpochMilli(now)))
    return db.read { tx ->
      tx.rows(
        "SELECT * FROM tasks WHERE done_at IS NULL AND deleted_at IS NULL AND time IS NOT NULL AND notified_at IS NOT NULL AND day BETWEEN ? AND ? ORDER BY day, time, rowid",
        Repeat.addDays(today, -1), today,
      )
    }.filter { row ->
      val at = millisOf(row["day"].str(), row["time"].str())
      at != null && at in since + 1..now && millisOf(row["notified_at"].str()) == at
    }.map(::taskOf)
  }

  /** Everything that rang until now is seen. */
  fun see(now: String? = null) {
    val stamp = nowIso(now)
    db.write {
      it.exec(
        "INSERT INTO bell_seen (id, at, updated_at) VALUES ('bell', ?, ?) ON CONFLICT (id) DO UPDATE SET at = excluded.at, updated_at = excluded.updated_at, deleted_at = NULL",
        stamp, stamp,
      )
    }
  }

  /** Deleting marks the task, so the deletion can sync. */
  fun remove(id: String, now: String? = null) {
    val key = Ids.check(id, "task")
    val stamp = nowIso(now)
    db.write { tx -> tx.exec("UPDATE tasks SET deleted_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", stamp, stamp, key) }
  }
}
