package xyz.eaedave.suzu.data

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** What the habit form sends. A "once" habit ignores goal, unit and step (goal and step 1). */
data class HabitFields(
  val title: String,
  val mode: String,
  val days: List<Int>,
  val icon: String? = null,
  val goal: Double? = null,
  val unit: String? = null,
  val step: Double? = null,
  /** Reminder times, HH:MM. */
  val times: List<String> = emptyList(),
)

/** A habit; amount and done are filled for a day (forDay, step). */
data class Habit(
  val id: String,
  val title: String,
  val icon: String,
  val mode: String,
  val goal: Double,
  val unit: String,
  val step: Double,
  val days: List<Int>,
  val archived: Boolean,
  val createdDay: String,
  val timesSince: String,
  val times: List<String> = emptyList(),
  val amount: Double = 0.0,
  val done: Boolean = false,
)

data class HabitDay(val day: String, val weekday: Int, val off: Boolean, val fraction: Double, val done: Boolean)

data class HabitStats(val week: List<HabitDay>, val streak: Int)

data class HabitReminders(val habit: Habit, val times: List<String>, val notified: List<String>, val since: String)

/** Habits and their daily logs, ported from habits/HabitStore.js with the same rules and errors. */
class HabitStore internal constructor(private val db: Db) {
  companion object {
    const val MAX_TITLE = 60
    const val MAX_UNIT = 16
    const val MAX_GOAL = 100000.0
    const val MAX_TIMES = 24
    val MODES = listOf("once", "goal")
    val ALL_DAYS = listOf(0, 1, 2, 3, 4, 5, 6)
    private val SPACES = Regex("[\\s\\p{Zs}\\u2028\\u2029\\uFEFF]+") // JS \s; Android ICU rejects (?U)
    private val DAY_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val TIME_PATTERN = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

    fun checkDay(day: String?): String {
      if (day == null || !DAY_PATTERN.matches(day)) throw StoreError("habit day is ${json(day)}, expected YYYY-MM-DD")
      return day
    }

    /** Three decimals is plenty, and keeps 0.1 + 0.2 from showing as 0.30000000000000004. */
    fun round(value: Double): Double = (value * 1000).roundToLong() / 1000.0

    private fun checkAmount(value: Double?, name: String, max: Double): Double {
      if (value == null || value.isNaN() || value <= 0 || value > max) throw StoreError("habit $name is ${fmt(value)}, expected a number above 0 and at most ${fmt(max)}")
      return round(value)
    }

    private fun fmt(value: Double?): String = when {
      value == null -> "null"
      value == floor(value) && !value.isInfinite() -> value.toLong().toString()
      else -> value.toString()
    }

    private fun minutesOf(time: String) = time.substring(0, 2).toInt() * 60 + time.substring(3).toInt()

    private fun timeOf(minutes: Int) = "%02d:%02d".format(java.util.Locale.ROOT, minutes / 60, minutes % 60)

    fun checkTime(time: String?, name: String): String {
      if (time == null || !TIME_PATTERN.matches(time)) throw StoreError("habit $name is ${json(time)}, expected HH:MM in 24 hours")
      return time
    }

    /**
     * `count` times spread evenly from `from` to `to`, both included, the ones
     * between on 5-minute marks, without repeats. One time is `from` alone.
     */
    fun spreadTimes(from: String, to: String, count: Double): List<String> {
      val start = minutesOf(checkTime(from, "first time"))
      val end = minutesOf(checkTime(to, "last time"))
      if (!(count >= 1 && count <= MAX_TIMES) || floor(count) != count) throw StoreError("habit reminder count is ${fmt(count)}, expected a whole number from 1 to $MAX_TIMES")
      val n = count.toInt()
      if (n == 1) return listOf(timeOf(start))
      if (end <= start) throw StoreError("habit last time $to is not after the first $from, expected a later time")
      val out = ArrayList<String>()
      for (i in 0 until n) {
        val minutes = when (i) {
          0 -> start
          n - 1 -> end
          // JavaScript's Math.round: halves go up.
          else -> min(end, max(start, floor((start + (end - start) * i.toDouble() / (n - 1)) / 5 + 0.5).toInt() * 5))
        }
        val time = timeOf(minutes)
        if (time !in out) out.add(time)
      }
      return out.sorted()
    }

    fun cleanTimes(times: List<String>): List<String> {
      val unique = times.map { checkTime(it, "reminder time") }.distinct().sorted()
      if (unique.size > MAX_TIMES) throw StoreError("habit has ${unique.size} reminder times, expected at most $MAX_TIMES")
      return unique
    }

    private data class Clean(val title: String, val icon: String, val mode: String, val goal: Double, val unit: String, val step: Double, val days: String, val times: List<String>)

    private fun clean(fields: HabitFields): Clean {
      val title = fields.title.replace(SPACES, " ").trim()
      if (title == "") throw StoreError("habit title is empty, expected some text")
      if (title.length > MAX_TITLE) throw StoreError("habit title has ${title.length} characters, expected at most $MAX_TITLE")
      val icon = fields.icon ?: ""
      if (icon != "" && !Icons.has(icon)) throw StoreError("habit icon is ${json(icon)}, expected a key from Icons.js")
      if (fields.mode !in MODES) throw StoreError("habit mode is ${json(fields.mode)}, expected one of ${MODES.joinToString(", ")}")
      val days = fields.days
      if (days.isEmpty() || days.any { it !in ALL_DAYS } || days.toSet().size != days.size) {
        throw StoreError("habit days are [${days.joinToString(",")}], expected distinct weekdays 0-6, at least one")
      }
      val times = cleanTimes(fields.times)
      val dayText = days.sorted().joinToString(",")
      if (fields.mode != "goal") return Clean(title, icon, fields.mode, 1.0, "", 1.0, dayText, times)
      val goal = checkAmount(fields.goal, "goal", MAX_GOAL)
      val step = checkAmount(fields.step, "step", goal)
      val unit = (fields.unit ?: "").replace(SPACES, " ").trim()
      if (unit.length > MAX_UNIT) throw StoreError("habit unit has ${unit.length} characters, expected at most $MAX_UNIT")
      return Clean(title, icon, fields.mode, goal, unit, step, dayText, times)
    }

    private fun habitOf(row: Row) = Habit(
      id = row["id"].str()!!,
      title = row["title"].str()!!,
      icon = row["icon"].str() ?: "",
      mode = row["mode"].str()!!,
      goal = row["goal"].double(),
      unit = row["unit"].str()!!,
      step = row["step"].double(),
      days = row["days"].str()!!.split(",").map { it.toInt() },
      archived = row["archived_at"] != null,
      createdDay = row["created_day"].str()!!,
      timesSince = row["times_since"].str() ?: "",
    )
  }

  private fun timesIn(tx: Tx, id: String): List<String> =
    tx.rows("SELECT time FROM habit_times WHERE habit_id = ? AND deleted_at IS NULL ORDER BY time", id).map { it["time"].str()!! }

  // A time keeps the id "<habit id>:<time>", so dropping it marks the row and
  // adding it back brings the same row back.
  private fun writeTimes(tx: Tx, id: String, times: List<String>, stamp: String) {
    val marks = times.joinToString(", ") { "?" }
    tx.exec(
      "UPDATE habit_times SET deleted_at = ?, updated_at = ? WHERE habit_id = ? AND deleted_at IS NULL" + (if (times.isNotEmpty()) " AND time NOT IN ($marks)" else ""),
      stamp, stamp, id, *times.toTypedArray(),
    )
    for (time in times) {
      tx.exec(
        "INSERT INTO habit_times (id, habit_id, time, updated_at) VALUES (?, ?, ?, ?) " +
          "ON CONFLICT (id) DO UPDATE SET deleted_at = NULL, updated_at = excluded.updated_at WHERE habit_times.deleted_at IS NOT NULL",
        "$id:$time", id, time, stamp,
      )
    }
  }

  /** `today` is the day it starts counting from; its reminders count from `now`. Returns the id. */
  fun create(fields: HabitFields, today: String, now: String? = null): String {
    val row = clean(fields)
    val start = checkDay(today)
    val moment = nowIso(now)
    val id = Ids.newId()
    db.write { tx ->
      val position = tx.first("SELECT COALESCE(MAX(position), 0) + 1 AS p FROM habits")!!["p"].long()
      tx.exec(
        "INSERT INTO habits (id, title, icon, mode, goal, unit, step, days, position, created_day, created_at, times_since, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        id, row.title, row.icon.ifEmpty { null }, row.mode, row.goal, row.unit, row.step, row.days, position, start, moment, moment, moment,
      )
      writeTimes(tx, id, row.times, moment)
    }
    return id
  }

  /**
   * A new goal applies from `today` on; older days keep theirs. Changed times
   * or days count from `now`. A habit deleted meanwhile is left alone.
   */
  fun update(id: String, fields: HabitFields, today: String, now: String? = null) {
    val key = Ids.check(id, "habit")
    val row = clean(fields)
    val from = checkDay(today)
    val stamp = nowIso(now)
    db.write { tx ->
      val before = tx.first("SELECT days FROM habits WHERE id = ? AND deleted_at IS NULL", key) ?: return@write
      val daysChanged = before["days"] != row.days
      tx.exec(
        "UPDATE habits SET title = ?, icon = ?, mode = ?, goal = ?, unit = ?, step = ?, days = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL",
        row.title, row.icon.ifEmpty { null }, row.mode, row.goal, row.unit, row.step, row.days, stamp, key,
      )
      tx.exec("UPDATE habit_logs SET goal = ?, updated_at = ? WHERE habit_id = ? AND day >= ? AND deleted_at IS NULL", row.goal, stamp, key, from)
      val timesChanged = timesIn(tx, key) != row.times
      if (timesChanged) writeTimes(tx, key, row.times, stamp)
      if (timesChanged || daysChanged) tx.exec("UPDATE habits SET times_since = ? WHERE id = ?", stamp, key)
    }
  }

  /** Every habit in order: the active ones, or the archived. */
  fun habits(archived: Boolean = false): List<Habit> = db.read { tx ->
    tx.rows("SELECT * FROM habits WHERE deleted_at IS NULL AND archived_at IS ${if (archived) "NOT NULL" else "NULL"} ORDER BY position, rowid")
      .map { habitOf(it).let { h -> h.copy(times = timesIn(tx, h.id)) } }
  }

  fun habit(id: String): Habit? {
    val key = Ids.check(id, "habit")
    return db.read { tx -> tx.first("SELECT * FROM habits WHERE id = ? AND deleted_at IS NULL", key)?.let { habitOf(it).copy(times = timesIn(tx, key)) } }
  }

  /**
   * The habits that fall on `day` (active, made on or before it, on its
   * weekday), with that day's amount and goal; the done ones go last.
   */
  fun forDay(day: String): List<Habit> {
    val key = checkDay(day)
    val weekday = Repeat.weekdayOf(key)
    val out = db.read { tx ->
      tx.rows(
        "SELECT h.*, l.amount AS log_amount, l.goal AS log_goal FROM habits h " +
          "LEFT JOIN habit_logs l ON l.habit_id = h.id AND l.day = ? AND l.deleted_at IS NULL " +
          "WHERE h.deleted_at IS NULL AND h.archived_at IS NULL AND h.created_day <= ? ORDER BY h.position, h.rowid",
        key, key,
      ).mapNotNull { item ->
        val h = habitOf(item)
        if (weekday !in h.days) return@mapNotNull null
        val amount = item["log_amount"]?.double() ?: 0.0
        // A once habit is done with 1, even on a day logged while it was a goal.
        val goal = if (h.mode == "goal" && item["log_goal"] != null) item["log_goal"].double() else h.goal
        h.copy(amount = amount, goal = goal, done = amount >= goal)
      }
    }
    return out.filter { !it.done } + out.filter { it.done }
  }

  /**
   * Sets the amount done on `day`, never below 0; the first log of a day takes
   * the habit's goal as that day's. Returns the amount stored.
   */
  fun setAmount(id: String, day: String, amount: Double, now: String? = null): Double {
    val key = Ids.check(id, "habit")
    val dayKey = checkDay(day)
    if (!amount.isFinite()) throw StoreError("habit amount is $amount, expected a number")
    val value = round(max(0.0, amount))
    val stamp = nowIso(now)
    db.write { tx ->
      val goal = tx.first("SELECT goal FROM habits WHERE id = ? AND deleted_at IS NULL", key)?.get("goal") ?: throw StoreError("habit $key does not exist")
      tx.exec(
        "INSERT INTO habit_logs (id, habit_id, day, amount, goal, updated_at) VALUES (?, ?, ?, ?, ?, ?) " +
          "ON CONFLICT (id) DO UPDATE SET amount = excluded.amount, updated_at = excluded.updated_at",
        "$key:$dayKey", key, dayKey, value, goal.double(), stamp,
      )
    }
    return value
  }

  /** Adds `delta` (the step, or minus it) to `day`'s amount. */
  fun add(id: String, day: String, delta: Double, now: String? = null): Double {
    val key = Ids.check(id, "habit")
    val dayKey = checkDay(day)
    val amount = db.read { tx -> tx.first("SELECT amount FROM habit_logs WHERE id = ? AND deleted_at IS NULL", "$key:$dayKey")?.get("amount")?.double() ?: 0.0 }
    return setAmount(key, dayKey, amount + delta, now)
  }

  /** Archived habits leave the days and reminders but keep their history; restored, reminders count from `now`. */
  fun setArchived(id: String, archived: Boolean, now: String? = null) {
    val key = Ids.check(id, "habit")
    val moment = nowIso(now)
    db.write { tx ->
      if (archived) tx.exec("UPDATE habits SET archived_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", moment, moment, key)
      else tx.exec("UPDATE habits SET archived_at = NULL, times_since = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", moment, moment, key)
    }
  }

  /** Deleting marks the habit, its logs and its times, so the deletion can sync; sent marks go for good. */
  fun remove(id: String, now: String? = null) {
    val key = Ids.check(id, "habit")
    val stamp = nowIso(now)
    db.write { tx ->
      tx.exec("UPDATE habit_logs SET deleted_at = ?, updated_at = ? WHERE habit_id = ? AND deleted_at IS NULL", stamp, stamp, key)
      tx.exec("UPDATE habit_times SET deleted_at = ?, updated_at = ? WHERE habit_id = ? AND deleted_at IS NULL", stamp, stamp, key)
      tx.exec("DELETE FROM habit_notified WHERE habit_id = ?", key)
      tx.exec("UPDATE habits SET deleted_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL", stamp, stamp, key)
    }
  }

  /** The habits of `day` that have reminder times, with the times already sent that day. */
  fun remindersForDay(day: String): List<HabitReminders> {
    val key = checkDay(day)
    val ofDay = forDay(key)
    return db.read { tx ->
      ofDay.mapNotNull { h ->
        val times = timesIn(tx, h.id)
        if (times.isEmpty()) return@mapNotNull null
        val sent = tx.rows("SELECT time FROM habit_notified WHERE habit_id = ? AND day = ?", h.id, key).map { it["time"].str()!! }
        HabitReminders(h.copy(times = times), times, sent, h.timesSince)
      }
    }
  }

  /** Marks `times` of `day` as handled, so no check sends them again. Local only. */
  fun markNotified(id: String, day: String, times: List<String>) {
    val key = Ids.check(id, "habit")
    val dayKey = checkDay(day)
    db.write { tx ->
      for (t in times) tx.exec("INSERT OR IGNORE INTO habit_notified (habit_id, day, time) VALUES (?, ?, ?)", key, dayKey, checkTime(t, "reminder time"))
    }
  }

  /**
   * The habits that warned on `day` after `since` and got no step, nor other
   * times, from then on: what the bell waits with, besides the tasks
   * (TaskStore.waiting).
   */
  fun waiting(day: String, since: Long, now: Long): List<Habit> {
    val open = forDay(day).filter { !it.done }
    return db.read { tx ->
      open.filter { habit ->
        val time = tx.first("SELECT MAX(time) AS time FROM habit_notified WHERE habit_id = ? AND day = ? AND time <> ''", habit.id, day)!!["time"].str() ?: return@filter false
        val at = millisOf(day, time) ?: return@filter false
        val stepped = millisOf(tx.first("SELECT updated_at FROM habit_logs WHERE id = ?", "${habit.id}:$day")?.get("updated_at").str())
        at in since + 1..now && (stepped == null || stepped < at) && (millisOf(habit.timesSince) ?: 0) < at
      }
    }
  }

  /**
   * The last 7 days up to `today` and the streak of every active habit, by id.
   * The streak counts days in a row with the goal met, back from yesterday,
   * skipping off days; today adds one once met and, still open, takes none away.
   */
  fun weekAndStreak(today: String): Map<String, HabitStats> {
    val end = checkDay(today)
    return db.read { tx ->
      val habitRows = tx.rows("SELECT * FROM habits WHERE archived_at IS NULL AND deleted_at IS NULL")
      val logs = tx.rows(
        "SELECT l.habit_id, l.day, l.amount, l.goal FROM habit_logs l JOIN habits h ON h.id = l.habit_id " +
          "WHERE h.archived_at IS NULL AND h.deleted_at IS NULL AND l.deleted_at IS NULL AND l.day <= ?",
        end,
      )
      val byHabit = logs.groupBy { it["habit_id"].str()!! }.mapValues { (_, l) -> l.associateBy { it["day"].str()!! } }
      habitRows.map(::habitOf).associate { habit ->
        val days = byHabit[habit.id] ?: emptyMap()
        fun stateOf(day: String): HabitDay {
          val weekday = Repeat.weekdayOf(day)
          val off = day < habit.createdDay || weekday !in habit.days
          val log = days[day]
          val goal = if (habit.mode == "once") 1.0 else log?.get("goal")?.double() ?: habit.goal
          val amount = log?.get("amount")?.double() ?: 0.0
          return HabitDay(day, weekday, off, if (off) 0.0 else min(1.0, amount / goal), !off && amount >= goal)
        }
        val week = (6 downTo 0).map { stateOf(Repeat.addDays(end, -it.toLong())) }
        var streak = if (stateOf(end).done) 1 else 0
        var cursor = Repeat.addDays(end, -1)
        while (cursor >= habit.createdDay) {
          val state = stateOf(cursor)
          if (!state.off) {
            if (!state.done) break
            streak++
          }
          cursor = Repeat.addDays(cursor, -1)
        }
        habit.id to HabitStats(week, streak)
      }
    }
  }

  /** One step on `day` (a "once" habit: done). The habit afterwards, or null when it is not on that day. */
  fun step(id: String, day: String): Habit? {
    val h = forDay(day).firstOrNull { it.id == id } ?: return null
    if (h.mode == "once") setAmount(h.id, day, 1.0) else add(h.id, day, h.step)
    return forDay(day).firstOrNull { it.id == id }
  }
}
