package xyz.eaedave.suzu.reminders

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.Habit
import xyz.eaedave.suzu.data.HabitReminders
import xyz.eaedave.suzu.data.TaskReminder
import xyz.eaedave.suzu.data.isoOf

data class DueTask(val task: TaskReminder, val at: Long, val fireAt: Long)

data class DueHabit(val habit: Habit, val times: List<String>, val latest: String)

/** What one check sends: each task apart, or one summary when `missed`; habits not met yet, of `day`. */
data class Check(val tasks: List<DueTask>, val missed: Boolean, val habits: List<DueHabit>, val day: String)

/** The soonest reminder still to send; `taskId` is null for a habit's. */
data class Next(val at: Long, val taskId: String?)

/** How far a task's time is from now, for the notice (Reminders.relative). */
sealed interface Relative {
  data object Now : Relative
  data class In(val minutes: Int) : Relative
  data object InHour : Relative
  data object Tomorrow : Relative
}

/**
 * When reminders fall due, ported from reminders/Reminders.js. A task's
 * reminders are minutes before its HH:MM on its day, in local time. `since` is
 * the moment up to which its reminders are handled (the last one sent, or when
 * the task was made, moved or arrived), so a reminder fires once and never for
 * a time before the task existed here.
 */
object Reminders {
  const val MINUTE = 60_000L
  /** The alarm comes on the minute: a reminder older than this when sent fell due while the phone was off. */
  const val LATE = MINUTE
  /** How far ahead a habit's next time is looked for: a week holds every weekday. */
  private const val HABIT_DAYS = 7L

  /** `daysBefore` moves by calendar days, keeping the clock time across a daylight saving change. */
  fun taskAt(day: String, time: String, daysBefore: Long = 0, zone: ZoneId = ZoneId.systemDefault()): Long =
    LocalDate.parse(day).minusDays(daysBefore).atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()

  /** When a reminder `offset` minutes before fires: whole days as calendar days. */
  fun fireTime(task: TaskReminder, at: Long, offset: Int, zone: ZoneId = ZoneId.systemDefault()): Long =
    if (offset % 1440 == 0) taskAt(task.day, task.time, offset / 1440L, zone) else at - offset * MINUTE

  fun dayOf(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()

  // Synced rows are outside input: a stamp that does not parse never fires, as Date.parse's NaN on the desktop.
  private fun millisOf(stamp: String): Long? = runCatching { Instant.parse(stamp).toEpochMilli() }.getOrNull()

  /** One entry per task with a reminder due by `now`: the latest, so several passed meanwhile warn once. */
  fun due(tasks: List<TaskReminder>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<DueTask> = tasks.mapNotNull { task ->
    val since = millisOf(task.since) ?: return@mapNotNull null
    val at = atOf(task, zone) ?: return@mapNotNull null
    task.reminders.map { fireTime(task, at, it, zone) }.filter { it > since && it <= now }.maxOrNull()?.let { DueTask(task, at, it) }
  }

  // A synced day or time that does not parse (say "9:00") never fires, as on the desktop.
  private fun atOf(task: TaskReminder, zone: ZoneId): Long? = runCatching { taskAt(task.day, task.time, 0, zone) }.getOrNull()

  /**
   * Habit reminders due on `day` by `now`: per habit, every time come due that
   * was not sent yet and came after its times were set, and the latest of
   * them, the only one to warn.
   */
  fun habitsDue(entries: List<HabitReminders>, day: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<DueHabit> = entries.mapNotNull { entry ->
    val since = if (entry.since == "") 0L else millisOf(entry.since) ?: return@mapNotNull null
    val due = entry.times.filter { time -> taskAt(day, time, 0, zone).let { it > since && it <= now } && time !in entry.notified }
    if (due.isEmpty()) null else DueHabit(entry.habit, due, due.max())
  }

  /** "now", "in 10 min", "in 1 hour", "tomorrow"; null once it passed or further off (the time alone says it). */
  fun relative(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): Relative? {
    val minutes = Math.round((at - now) / MINUTE.toDouble())
    return when {
      minutes < 0 -> null
      minutes == 0L -> Relative.Now
      minutes < 60 -> Relative.In(minutes.toInt())
      minutes == 60L -> Relative.InHour
      LocalDate.parse(dayOf(at, zone)) == LocalDate.parse(dayOf(now, zone)).plusDays(1) -> Relative.Tomorrow
      else -> null
    }
  }

  /**
   * What falls due by `now`, marked handled so no later check sends it again.
   * Several tasks at once warn apart when on time, and as one summary when
   * some came due while the phone was off (ReminderClock's missed notice). A
   * habit whose goal is met stays quiet; its times are handled all the same.
   */
  fun check(db: Db, now: Long, zone: ZoneId = ZoneId.systemDefault()): Check {
    val tasks = due(db.tasks.pendingReminders(), now, zone).sortedBy { it.at }
    tasks.forEach { db.tasks.markNotified(it.task.id, isoOf(Instant.ofEpochMilli(it.fireAt))) }
    val today = dayOf(now, zone)
    val habits = habitsDue(db.habits.remindersForDay(today), today, now, zone)
    habits.forEach { db.habits.markNotified(it.habit.id, today, it.times) }
    return Check(tasks, tasks.size > 1 && tasks.any { now - it.fireAt >= LATE }, habits.filter { !it.habit.done }, today)
  }

  /** The soonest reminder not sent yet across tasks and habit times; one already due is at or before `now`. */
  fun next(db: Db, now: Long, zone: ZoneId = ZoneId.systemDefault()): Next? {
    var best: Next? = null
    for (task in db.tasks.pendingReminders()) {
      val since = millisOf(task.since) ?: continue
      val at = atOf(task, zone) ?: continue
      val fire = task.reminders.map { fireTime(task, at, it, zone) }.filter { it > since }.minOrNull() ?: continue
      if (best == null || fire < best.at) best = Next(fire, task.id)
    }
    val today = LocalDate.parse(dayOf(now, zone))
    for (offset in 0..HABIT_DAYS) {
      val day = today.plusDays(offset).toString()
      val fire = db.habits.remindersForDay(day).flatMap { entry ->
        val since = if (entry.since == "") 0L else millisOf(entry.since) ?: return@flatMap emptyList()
        entry.times.filter { it !in entry.notified }.map { taskAt(day, it, 0, zone) }.filter { it > since }
      }.minOrNull() ?: continue
      if (best == null || fire < best.at) best = Next(fire, null)
      break
    }
    return best
  }
}
