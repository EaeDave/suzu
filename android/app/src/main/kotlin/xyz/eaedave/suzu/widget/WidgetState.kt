package xyz.eaedave.suzu.widget

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.IsoFields
import java.time.temporal.WeekFields
import java.util.Locale
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.DayMark
import xyz.eaedave.suzu.data.DayTasks
import xyz.eaedave.suzu.data.Habit
import xyz.eaedave.suzu.data.HolidayData
import xyz.eaedave.suzu.data.HolidayEntry
import xyz.eaedave.suzu.data.Holidays
import xyz.eaedave.suzu.data.TaskList
import xyz.eaedave.suzu.reminders.Bell

/**
 * Each widget's own state (Glance state). An absent day or month follows
 * today, so a selected today moves on at midnight while another selected day
 * stays (Panel.qml's WallClock.onDateChanged).
 */
object WidgetKeys {
  val DAY = stringPreferencesKey("day")
  /** The viewed month, "yyyy-MM". */
  val MONTH = stringPreferencesKey("month")
  /** The list the calendar and tasks show; absent is every list. */
  val FILTER = stringPreferencesKey("filter")
  /** The list picker is open in place of the day. */
  val PICKER = booleanPreferencesKey("picker")
  val COMPLETED_OPEN = booleanPreferencesKey("completedOpen")
  val HABITS_CLOSED = booleanPreferencesKey("habitsClosed")
  /** Bumped after a write or a sync, so the widget reads the database again. */
  val REV = longPreferencesKey("rev")
}

/** The taps that only change what the widget shows. */
object WidgetState {
  fun selectDay(p: MutablePreferences, day: LocalDate, today: LocalDate) {
    if (day == today) p.remove(WidgetKeys.DAY) else p[WidgetKeys.DAY] = day.toString()
    setMonth(p, YearMonth.from(day), today)
  }

  fun goToToday(p: MutablePreferences) {
    p.remove(WidgetKeys.DAY)
    p.remove(WidgetKeys.MONTH)
  }

  fun moveMonth(p: MutablePreferences, delta: Long, today: LocalDate) =
    setMonth(p, monthOf(p, today).plusMonths(delta), today)

  fun togglePicker(p: MutablePreferences) {
    p[WidgetKeys.PICKER] = p[WidgetKeys.PICKER] != true
  }

  /** null is every list; choosing closes the picker. */
  fun chooseList(p: MutablePreferences, listId: String?) {
    if (listId == null) p.remove(WidgetKeys.FILTER) else p[WidgetKeys.FILTER] = listId
    p[WidgetKeys.PICKER] = false
  }

  fun toggle(p: MutablePreferences, key: Preferences.Key<Boolean>) {
    p[key] = p[key] != true
  }

  fun dayOf(p: Preferences, today: LocalDate): LocalDate = p[WidgetKeys.DAY]?.let(LocalDate::parse) ?: today

  fun monthOf(p: Preferences, today: LocalDate): YearMonth = p[WidgetKeys.MONTH]?.let(YearMonth::parse) ?: YearMonth.from(today)

  private fun setMonth(p: MutablePreferences, month: YearMonth, today: LocalDate) {
    if (month == YearMonth.from(today)) p.remove(WidgetKeys.MONTH) else p[WidgetKeys.MONTH] = month.toString()
  }
}

/** A calendar row: its ISO week (the one owning its Thursday, Model.js monthGrid) and 7 days. */
data class Week(val number: Int, val days: List<LocalDate>)

/** Everything the widget draws, read from the database for one state. */
data class WidgetData(
  val today: LocalDate,
  val day: LocalDate,
  val month: YearMonth,
  val weeks: List<Week>,
  val lists: List<TaskList>,
  /** The filtered list, null for every list. */
  val filter: TaskList?,
  val marks: Map<String, DayMark>,
  val tasks: DayTasks,
  /** Empty while a list is filtered: habits belong to no list. */
  val habits: List<Habit>,
  val picker: Boolean,
  val completedOpen: Boolean,
  val habitsOpen: Boolean,
  /** The calendar's holiday marks by day: "holiday" or "ring" (Holidays.markOf); unmarked days are absent. */
  val holidayMarks: Map<String, String> = emptyMap(),
  /** The selected day's holidays and dates, strongest first. */
  val holidays: List<HolidayEntry> = emptyList(),
  /** The tasks and habits that rang and nobody saw: the bell rings and their rows light up. */
  val waiting: Set<String> = emptySet(),
) {
  val isToday get() = day == today
  /** Won't Do tasks count on neither side (TaskColumn.qml). */
  val dayDone get() = tasks.done.count { !it.wontDo }
  val dayTotal get() = tasks.open.size + dayDone
  val completed get() = tasks.done + tasks.doneHere

  companion object {
    /** 6 rows from the week holding the 1st, starting on the locale's first weekday. */
    fun weeksOf(month: YearMonth, firstDay: DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek): List<Week> {
      val first = month.atDay(1)
      val start = first.minusDays(((first.dayOfWeek.value - firstDay.value + 7) % 7).toLong())
      return (0 until 6).map { w ->
        val days = (0 until 7).map { start.plusDays(w * 7L + it) }
        Week(days.first { it.dayOfWeek == DayOfWeek.THURSDAY }.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR), days)
      }
    }

    /** Blocking: never on the main thread. */
    fun load(db: Db, p: Preferences, today: LocalDate, rules: HolidayData? = null): WidgetData {
      val day = WidgetState.dayOf(p, today)
      val month = WidgetState.monthOf(p, today)
      val weeks = weeksOf(month)
      val lists = db.lists.lists()
      // A filtered list deleted elsewhere reads as every list.
      val filter = lists.firstOrNull { it.id == p[WidgetKeys.FILTER] }
      val todayKey = today.toString()
      val options = db.holidays.options()
      val holidayMarks = weeks.flatMap { it.days }.mapNotNull { d ->
        Holidays.markOf(Holidays.entriesOn(rules, d.toString(), options)).takeIf { it != "" }?.let { d.toString() to it }
      }.toMap()
      return WidgetData(
        today = today,
        day = day,
        month = month,
        weeks = weeks,
        lists = lists,
        filter = filter,
        marks = db.tasks.monthMarks(weeks.first().days.first().toString(), weeks.last().days.last().toString(), todayKey, filter?.id),
        tasks = db.tasks.listDay(day.toString(), todayKey, filter?.id),
        habits = if (filter == null) db.habits.forDay(day.toString()) else emptyList(),
        picker = p[WidgetKeys.PICKER] == true,
        completedOpen = p[WidgetKeys.COMPLETED_OPEN] == true,
        habitsOpen = p[WidgetKeys.HABITS_CLOSED] != true,
        holidayMarks = holidayMarks,
        holidays = Holidays.entriesOn(rules, day.toString(), options),
        waiting = Bell.waiting(db).ids,
      )
    }
  }
}
