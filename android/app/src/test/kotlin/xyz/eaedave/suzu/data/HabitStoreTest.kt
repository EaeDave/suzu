package xyz.eaedave.suzu.data

import java.time.Instant
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** tests/HabitsTest.qml.in, ported (the desktop's v9 to v10 migration has no phone counterpart). */
@RunWith(RobolectricTestRunner::class)
class HabitStoreTest : StoreTest() {
  private val everyDay = HabitStore.ALL_DAYS

  private fun water(
    title: String = "Beber água",
    icon: String? = "water",
    mode: String = "goal",
    goal: Double? = 12.0,
    unit: String? = "copos",
    step: Double? = 1.0,
    days: List<Int> = everyDay,
    times: List<String> = emptyList(),
  ) = HabitFields(title = title, mode = mode, days = days, icon = icon, goal = goal, unit = unit, step = step, times = times)

  private fun titlesOf(rows: List<Habit>) = rows.joinToString("|") { it.title }

  @Test
  fun habits() {
    val h = db.habits
    val made = "2026-12-10"
    val today = "2026-12-15" // a Tuesday

    // Input at the boundary.
    expectThrows("title is empty", "blank title") { h.create(water(title = "  "), made) }
    expectThrows("mode", "unknown mode") { h.create(water(mode = "twice"), made) }
    expectThrows("days", "no day") { h.create(water(days = emptyList()), made) }
    expectThrows("days", "a day twice") { h.create(water(days = listOf(1, 1)), made) }
    expectThrows("days", "no weekday 7") { h.create(water(days = listOf(7)), made) }
    expectThrows("goal", "goal must be above 0") { h.create(water(goal = 0.0), made) }
    expectThrows("goal", "goal must be a number") { h.create(water(goal = null), made) }
    expectThrows("step", "step up to the goal") { h.create(water(step = 13.0), made) }
    expectThrows("unit", "long unit") { h.create(water(unit = "x".repeat(17)), made) }
    expectThrows("icon", "unknown icon") { h.create(water(icon = "rocket"), made) }
    expectThrows("YYYY-MM-DD", "bad start day") { h.create(water(), "15/12/2026") }

    val waterId = h.create(water(title = "  Beber   água "), made)
    val vitaminId = h.create(HabitFields("Vitamina D", "once", everyDay, icon = "pill", goal = 99.0, unit = "x", step = 5.0), made)
    val gymId = h.create(HabitFields("<b>Academia</b>", "once", listOf(5, 1, 3), icon = ""), made)

    val vitamin = h.habit(vitaminId)!!
    expect(vitamin.goal == 1.0 && vitamin.step == 1.0 && vitamin.unit == "", "a once habit has goal and step 1 and no unit")
    expect(h.habit(gymId)!!.days == listOf(1, 3, 5), "days are stored in order")
    expect(h.habit(waterId)!!.title == "Beber água", "the title is trimmed and its spaces squeezed")

    // Which days a habit falls on.
    expect(titlesOf(h.forDay(today)) == "Beber água|Vitamina D", "Tuesday leaves out the Mon/Wed/Fri habit")
    expect(titlesOf(h.forDay("2026-12-16")) == "Beber água|Vitamina D|<b>Academia</b>", "Wednesday has it, markup kept literal")
    expect(h.forDay("2026-12-09").isEmpty(), "a habit does not count before the day it was made")

    // Logging a day.
    repeat(5) { h.add(waterId, today, 1.0) }
    var day = h.forDay(today)
    expect(day[0].id == waterId && day[0].amount == 5.0 && !day[0].done, "five steps make 5 of 12: " + day[0])
    expect(h.add(waterId, today, -10.0) == 0.0, "a step back never goes below 0")
    expect(h.setAmount(waterId, today, 12.0) == 12.0, "set amount stores the number")
    day = h.forDay(today)
    expect(titlesOf(day) == "Vitamina D|Beber água" && day[1].done, "a done habit goes last")
    expect(h.forDay("2026-12-14")[0].amount == 0.0, "another day starts from 0")
    expectThrows("number", "amount must be a number") { h.setAmount(waterId, today, Double.NaN) }
    expectThrows("does not exist", "no log for a missing habit") { h.setAmount("00000000-0000-4000-8000-000000000000", today, 1.0) }

    // Each day keeps the goal it had: a new goal applies from today on.
    h.setAmount(waterId, "2026-12-12", 10.0)
    h.setAmount(waterId, today, 10.0)
    h.update(waterId, water(goal = 10.0), today)
    val past = h.forDay("2026-12-12").first { it.id == waterId }
    val now = h.forDay(today).first { it.id == waterId }
    expect(past.goal == 12.0 && !past.done, "a past day keeps its goal of 12: $past")
    expect(now.goal == 10.0 && now.done, "today follows the new goal of 10: $now")
    expect(h.forDay("2026-12-20").first { it.id == waterId }.goal == 10.0, "a day not logged yet shows the current goal")

    // A goal habit made "once" can be done on a day logged while it was a goal.
    val switchId = h.create(water(title = "Troca"), made)
    h.setAmount(switchId, "2026-12-11", 5.0)
    h.update(switchId, HabitFields("Troca", "once", everyDay), today)
    h.setAmount(switchId, "2026-12-11", 1.0)
    val switched = h.forDay("2026-12-11").first { it.id == switchId }
    expect(switched.goal == 1.0 && switched.done, "a once habit is done with 1 on an old goal day: $switched")
    h.remove(switchId)

    // Decimal steps add up cleanly.
    val juiceId = h.create(HabitFields("Suco", "goal", listOf(2), icon = "fruit", goal = 1.0, unit = "l", step = 0.1), made)
    repeat(3) { h.add(juiceId, today, 0.1) }
    expect(h.forDay(today).first { it.id == juiceId }.amount == 0.3, "three steps of 0.1 make 0.3")
    val thirdId = h.create(HabitFields("Terço", "goal", listOf(2), goal = 1.0, unit = "l", step = 0.33333), made)
    expect(h.habit(thirdId)!!.step == 0.333, "a goal or step keeps three decimals")
    h.remove(thirdId)

    // A once habit is done with 1.
    h.setAmount(vitaminId, today, 1.0)
    expect(h.forDay(today).first { it.id == vitaminId }.done, "a once habit is done with 1")

    // Archived habits leave the days but keep their history.
    h.setArchived(vitaminId, true)
    expect(h.forDay(today).none { it.id == vitaminId }, "an archived habit leaves the day")
    expect(titlesOf(h.habits(true)) == "Vitamina D" && h.habit(vitaminId)!!.archived, "it is listed as archived")
    h.setArchived(vitaminId, false)
    expect(h.forDay(today).first { it.id == vitaminId }.done, "restoring brings back its history")
    expect(titlesOf(h.habits(false)) == "Beber água|Vitamina D|<b>Academia</b>|Suco", "active habits in the order they were made")

    // Deleting takes the history with it, marking the rows so the deletion can sync.
    h.remove(waterId)
    val liveLogs = count("SELECT COUNT(*) AS n FROM habit_logs WHERE habit_id = ? AND deleted_at IS NULL", waterId)
    val markedLogs = count("SELECT COUNT(*) AS n FROM habit_logs WHERE habit_id = ? AND deleted_at IS NOT NULL", waterId)
    expect(h.habit(waterId) == null && liveLogs == 0L && markedLogs > 0, "deleting takes the habit and its logs, marked")
    expect(count("SELECT COUNT(*) AS n FROM habits WHERE id = ? AND deleted_at IS NOT NULL", waterId) == 1L, "the deleted habit stays as a mark")

    // Reminder times: spread evenly on 5-minute marks, both ends included.
    val spread = HabitStore.spreadTimes("08:00", "22:00", 12.0)
    expect(spread.size == 12 && spread[0] == "08:00" && spread[11] == "22:00", "twelve from 08:00 to 22:00, both ends: $spread")
    expect(spread.withIndex().all { (i, s) -> s.substring(3).toInt() % 5 == 0 && (i == 0 || s > spread[i - 1]) }, "on 5-minute marks, in order")
    expect(spread[1] == "09:15" && spread[6] == "15:40", "about every 76 minutes: $spread")
    expect(HabitStore.spreadTimes("09:00", "08:00", 1.0) == listOf("09:00"), "one time is the first alone")
    val odd = HabitStore.spreadTimes("08:03", "22:00", 12.0)
    expect(odd[0] == "08:03" && odd[11] == "22:00" && odd[1] == "09:20", "the ends stay as typed, the rest on 5-minute marks: $odd")
    expect(HabitStore.spreadTimes("08:00", "08:10", 5.0) == listOf("08:00", "08:05", "08:10"), "times that round together are kept once")
    expectThrows("not after", "the last time must come after the first") { HabitStore.spreadTimes("22:00", "08:00", 3.0) }
    expectThrows("count", "at most 24") { HabitStore.spreadTimes("08:00", "22:00", 25.0) }
    expectThrows("count", "a whole count") { HabitStore.spreadTimes("08:00", "22:00", 1.5) }
    expectThrows("HH:MM", "a time is HH:MM") { HabitStore.spreadTimes("8h", "22:00", 2.0) }

    // A habit keeps its times, sorted and once each; they count from when set.
    val timed = h.create(water(title = "Com hora", times = listOf("12:00", "09:00", "12:00")), made, "2026-12-10T10:00:00.000Z")
    expect(h.habit(timed)!!.times == listOf("09:00", "12:00"), "times are sorted and kept once")
    expect(h.habit(timed)!!.timesSince == "2026-12-10T10:00:00.000Z", "times count from when the habit was made")
    expectThrows("HH:MM", "a bad reminder time") { h.create(water(times = listOf("25:00")), made) }
    expectThrows("at most 24", "more than 24 times") { h.create(water(times = HabitStore.spreadTimes("00:00", "23:00", 24.0) + "23:55"), made) }
    h.update(timed, water(title = "Com hora 2", times = listOf("09:00", "12:00")), today, "2026-12-15T10:00:00.000Z")
    expect(h.habit(timed)!!.timesSince == "2026-12-10T10:00:00.000Z", "editing without touching the times keeps when they began")
    h.update(timed, water(title = "Com hora 2", times = listOf("09:00")), today, "2026-12-15T11:00:00.000Z")
    expect(h.habit(timed)!!.timesSince == "2026-12-15T11:00:00.000Z" && h.habit(timed)!!.times == listOf("09:00"), "changing the times restarts them")
    h.update(timed, water(title = "Com hora 2", times = listOf("09:00"), days = listOf(1, 2)), today, "2026-12-15T11:30:00.000Z")
    expect(h.habit(timed)!!.timesSince == "2026-12-15T11:30:00.000Z", "changing the days restarts them too")
    h.update(timed, water(title = "Com hora 2", times = listOf("09:00")), today, "2026-12-15T11:40:00.000Z")
    h.setArchived(timed, true, "2026-12-15T11:50:00.000Z")
    h.setArchived(timed, false, "2026-12-15T12:00:00.000Z")
    expect(h.habit(timed)!!.timesSince == "2026-12-15T12:00:00.000Z" && !h.habit(timed)!!.archived, "restoring restarts the reminders")

    // What reminders a day has and which were sent.
    val rem = h.remindersForDay(today).first { it.habit.id == timed }
    expect(rem.times == listOf("09:00") && rem.notified.isEmpty(), "a day lists the habit's times, none sent yet")
    expect(h.remindersForDay(today).all { it.times.isNotEmpty() }, "habits without times have no reminders")
    h.markNotified(timed, today, listOf("09:00"))
    h.markNotified(timed, today, listOf("09:00"))
    expect(h.remindersForDay(today).first { it.habit.id == timed }.notified == listOf("09:00"), "a sent time is marked once")

    // A step from the notice: once habits done.
    expect(h.step(timed, today)!!.amount == 1.0, "a step adds one")
    expect(h.step(gymId, today) == null, "a habit not on the day takes no step")
    expect(h.step(gymId, "2026-12-16")!!.done, "a once habit is done in one step")
    h.remove(timed)
    val leftovers = count("SELECT (SELECT COUNT(*) FROM habit_times WHERE habit_id = ? AND deleted_at IS NULL) + (SELECT COUNT(*) FROM habit_notified WHERE habit_id = ?) AS n", timed, timed)
    expect(leftovers == 0L && count("SELECT COUNT(*) AS n FROM habit_times WHERE habit_id = ? AND deleted_at IS NOT NULL", timed) > 0, "deleting takes its times (marked) and its sent marks")

    // Times keep one row each: dropping one marks it, adding it back revives the same row.
    val cycled = h.create(water(title = "Ciclo", times = listOf("09:00", "12:00")), made, "2026-12-10T10:00:00.000Z")
    h.update(cycled, water(title = "Ciclo", times = listOf("09:00")), today, "2026-12-15T10:00:00.000Z")
    expect(count("SELECT COUNT(*) AS n FROM habit_times WHERE id = ? AND deleted_at = '2026-12-15T10:00:00.000Z'", "$cycled:12:00") == 1L, "a dropped time is marked")
    h.update(cycled, water(title = "Ciclo", times = listOf("09:00", "12:00")), today, "2026-12-15T11:00:00.000Z")
    expect(h.habit(cycled)!!.times == listOf("09:00", "12:00") && count("SELECT COUNT(*) AS n FROM habit_times WHERE habit_id = ?", cycled) == 2L, "adding it back revives its row, no copy")
    expect(count("SELECT COUNT(*) AS n FROM habit_times WHERE id = ? AND updated_at = '2026-12-15T11:00:00.000Z'", "$cycled:12:00") == 1L, "the revived time is stamped")
    expect(count("SELECT COUNT(*) AS n FROM habit_times WHERE id = ? AND updated_at = '2026-12-10T10:00:00.000Z'", "$cycled:09:00") == 1L, "a time kept as it was is not stamped again")
    h.setAmount(cycled, today, 3.0, "2026-12-15T12:00:00.000Z")
    expect(count("SELECT COUNT(*) AS n FROM habit_logs WHERE id = ? AND amount = 3 AND updated_at = '2026-12-15T12:00:00.000Z'", "$cycled:$today") == 1L, "a day's log is one row, stamped")
    h.remove(cycled)
    h.update(cycled, water(title = "Ciclo", times = listOf("07:00")), today, "2026-12-15T13:00:00.000Z")
    expect(count("SELECT COUNT(*) AS n FROM habit_times WHERE habit_id = ? AND deleted_at IS NULL", cycled) == 0L, "editing a deleted habit brings back no reminder time")

    // What the bell waits with: a habit that warned and got no step since.
    val bellDay = "2026-12-22"
    fun bellAt(time: String) = Instant.ofEpochMilli(millisOf(bellDay, time)!!)
    var thirst = h.create(water(title = "Sede", times = listOf("09:00", "12:00", "15:00")), bellDay, isoOf(bellAt("08:00")))
    fun waits(time: String, seen: String? = null) =
      h.waiting(bellDay, seen?.let { bellAt(it).toEpochMilli() } ?: 0, bellAt(time).toEpochMilli()).any { it.id == thirst }
    expect(!waits("09:30"), "one that did not warn does not wait")
    h.markNotified(thirst, bellDay, listOf("09:00", "12:00"))
    expect(waits("12:30") && waits("12:30", "11:00") && !waits("12:30", "12:10"), "it waits until seen after its latest reminder")
    h.setAmount(thirst, bellDay, 1.0, isoOf(bellAt("12:20")))
    expect(!waits("12:30"), "or gets a step")
    h.markNotified(thirst, bellDay, listOf("15:00"))
    expect(waits("15:05"), "the next reminder waits again")
    h.setAmount(thirst, bellDay, 999.0, isoOf(bellAt("14:00")))
    expect(!waits("15:05"), "with the goal met nothing waits")
    h.remove(thirst)
    thirst = h.create(water(title = "Outra", times = listOf("09:00")), bellDay, isoOf(bellAt("08:00")))
    h.markNotified(thirst, bellDay, listOf("09:00"))
    expect(waits("09:30"), "one with no step yet waits")
    h.update(thirst, water(title = "Outra", times = listOf("12:00")), bellDay, isoOf(bellAt("09:20")))
    expect(!waits("09:30"), "until its times change")
    h.markNotified(thirst, bellDay, listOf("12:00"))
    expect(waits("12:30"), "and at the new one it waits again")
    h.remove(thirst)

    // The last 7 days and the streak.
    val streakId = h.create(HabitFields("Sequência", "goal", listOf(1, 2, 3, 4, 5, 6), goal = 2.0, unit = "", step = 1.0), "2026-12-08")
    h.setAmount(streakId, "2026-12-09", 2.0)
    h.setAmount(streakId, "2026-12-10", 1.0)
    h.setAmount(streakId, "2026-12-11", 2.0)
    h.setAmount(streakId, "2026-12-12", 3.0)
    h.setAmount(streakId, "2026-12-14", 2.0)
    h.setAmount(streakId, today, 1.0)
    val stat = h.weekAndStreak(today)[streakId]!!
    val states = stat.week.joinToString(",") { if (it.off) "off" else if (it.done) "full" else if (it.fraction > 0) "half" else "empty" }
    expect(stat.week.size == 7 && stat.week[0].day == "2026-12-09" && stat.week[6].day == today, "the week is the 7 days up to today")
    expect(states == "full,half,full,full,off,full,half", "full, partial, a Sunday off: $states")
    expect(stat.week[1].fraction == 0.5 && stat.week[4].weekday == 0, "a partial day says how much, and each day its weekday")
    expect(stat.streak == 3, "the streak skips the day off and today still open, and stops at a partial day: " + stat.streak)
    h.setAmount(streakId, today, 2.0)
    expect(h.weekAndStreak(today)[streakId]!!.streak == 4, "meeting today's goal adds today")
    h.update(streakId, HabitFields("Sequência", "goal", listOf(1, 2, 3, 4, 5, 6), goal = 1.0, unit = "", step = 1.0), today)
    expect(h.weekAndStreak(today)[streakId]!!.week[1].fraction == 0.5, "a new goal does not rewrite an old day")
    val fresh = h.create(HabitFields("Novo", "once", everyDay), "2026-12-14")
    h.setAmount(fresh, "2026-12-14", 1.0)
    val freshStat = h.weekAndStreak(today)[fresh]!!
    expect(freshStat.week.take(5).all { it.off } && freshStat.week[5].done && freshStat.streak == 1, "days before the habit was made are off and the streak stops there")
    h.setArchived(fresh, true)
    expect(h.weekAndStreak(today)[fresh] == null, "archived habits have no week")

    // Tasks live on beside the habits.
    val taskId = db.tasks.create("Pagar luz", today)
    expect(db.tasks.listDay(today, today).open.any { it.id == taskId }, "tasks still work in the same database")
  }
}
