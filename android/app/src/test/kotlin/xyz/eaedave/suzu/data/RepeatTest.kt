package xyz.eaedave.suzu.data

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** tests/RepeatTest.qml.in, ported (the desktop's schema migrations have no phone counterpart). */
@RunWith(RobolectricTestRunner::class)
class RepeatTest : StoreTest() {
  private fun expectNext(from: String, rule: String, want: String) {
    val got = Repeat.nextDate(from, rule)
    expect(got == want, "$rule after $from: want $want, got $got")
  }

  @Test
  fun rules() {
    expectNext("2026-12-15", "daily", "2026-12-16")
    expectNext("2026-12-18", "weekdays", "2026-12-21")
    expectNext("2026-12-17", "weekly:2,4", "2026-12-22")
    expectNext("2026-12-15", "weekly:2,4", "2026-12-17")
    expectNext("2027-01-31", "monthly:31", "2027-02-28")
    expectNext("2027-02-28", "monthly:31", "2027-03-31")
    expectNext("2028-01-31", "monthly:31", "2028-02-29")
    expectNext("2028-02-29", "yearly:02-29", "2029-02-28")
    expectNext("2031-02-28", "yearly:02-29", "2032-02-29")
    expectNext("2026-12-31", "yearly:12-31", "2027-12-31")

    expect(Repeat.ruleFor("monthly", "2026-12-15") == "monthly:15", "monthly anchors on the task's day")
    expect(Repeat.ruleFor("yearly", "2028-02-29") == "yearly:02-29", "yearly anchors on the task's date")
    expect(Repeat.ruleFor("weekly", "2026-12-15", listOf(4, 2)) == "weekly:2,4", "weekly sorts its days")

    for ((rule, why) in listOf(
      "weekly:" to "weekly without days", "weekly:7" to "weekday out of range", "weekly:2,2" to "repeated weekday",
      "weekly:1," to "trailing comma does not become Sunday", "weekly: " to "blank weekday does not become Sunday",
      "monthly:0" to "month day out of range", "yearly:02-30" to "impossible date", "hourly" to "unknown kind", "daily:1" to "daily with an argument",
    )) expectThrows("repeat rule is", why) { Repeat.parse(rule) }
  }

  @Test
  fun store() {
    val t = db.tasks
    val today = "2026-12-15" // a Tuesday
    expectThrows("repeat rule is", "store rejects a bad rule") { t.create("x", today, repeat = "weekly:9") }

    val gym = t.create("Academia", today, repeat = "weekly:2,4")
    var dayList = t.listDay(today, today)
    expect(dayList.open.size == 1 && dayList.open[0].id == gym, "today shows the task")
    expect(t.listDay("2026-12-17", today).open.isEmpty(), "Thursday shows nothing while today's is open")

    var marks = t.monthMarks("2026-11-29", "2027-01-09", today)
    expect(marks[today]!!.count == 1, "today's dot counts the task once")
    expect(marks.size == 1, "later repeats get no dots: " + marks.keys)

    // Checking it moves the series to Thursday and keeps a done copy today.
    t.setDone(gym, true)
    dayList = t.listDay(today, today)
    expect(dayList.open.isEmpty() && dayList.done.size == 1 && dayList.done[0].repeat == "weekly:2,4", "a done copy stays today")
    val thursday = t.listDay("2026-12-17", today)
    expect(thursday.open.size == 1 && thursday.open[0].id == gym, "the task itself moved to Thursday")
    marks = t.monthMarks("2026-11-29", "2027-01-09", today)
    expect(marks["2026-12-17"] != null && marks["2026-12-22"] == null, "only the next date gets a dot")
    expect(t.listDay("2026-12-22", today).open.isEmpty(), "the date after next shows nothing")

    // Unchecking the copy undoes it.
    t.setDone(dayList.done[0].id, false)
    dayList = t.listDay(today, today)
    expect(dayList.open.size == 1 && dayList.open[0].id == gym && dayList.done.isEmpty(), "unchecking brings the task back to today")
    expect(t.listDay("2026-12-17", today).open.isEmpty(), "and Thursday no longer has it")

    // Done today and tomorrow, then tomorrow unchecked: the day after empties.
    val water = t.create("Beber água", today, repeat = "daily")
    t.setDone(water, true)
    t.setDone(water, true)
    val tomorrowCopy = t.listDay("2026-12-16", today).done[0]
    fun openOn(day: String, id: String) = t.listDay(day, today).open.count { it.id == id }
    expect(openOn("2026-12-17", water) == 1, "two checks move it to the 17th")
    t.setDone(tomorrowCopy.id, false)
    expect(openOn("2026-12-16", water) == 1, "unchecking the 16th brings it back there")
    expect(openOn("2026-12-17", water) == 0, "and the 17th empties")

    // Unchecking an older copy leaves a later done day alone, and checking again skips it.
    t.setDone(water, true)
    t.setDone(t.listDay(today, today).done.first { it.title == "Beber água" }.id, false)
    expect(openOn(today, water) == 1, "unchecking the 15th brings it back to the 15th")
    t.setDone(water, true)
    expect(openOn("2026-12-17", water) == 1, "checking again skips the 16th, already done")
    expect(t.listDay("2026-12-16", today).done.count { it.title == "Beber água" } == 1, "the 16th stays done once")

    // Won't Do on a repeat closes the day and moves on; reopening undoes it.
    val read = t.create("Ler", "2026-12-20", repeat = "daily")
    t.setWontDo(read)
    val skipped = t.listDay("2026-12-20", today).done.first { it.title == "Ler" }
    expect(skipped.wontDo && skipped.done, "a Won't Do copy stays on its day, closed")
    expect(openOn("2026-12-21", read) == 1, "and the task moves to the next day")
    t.setDone(skipped.id, false)
    expect(openOn("2026-12-20", read) == 1, "reopening brings it back")
    expect(t.listDay("2026-12-20", today).done.isEmpty(), "and the copy is gone")

    // A repeat starts on the first day its rule falls on.
    val weekdayTask = t.create("Relatório", "2026-12-19", repeat = "weekdays")
    expect(openOn("2026-12-19", weekdayTask) == 0, "Weekdays picked on a Saturday is not on Saturday")
    expect(openOn("2026-12-21", weekdayTask) == 1, "it starts on Monday")

    // A copy whose task was deleted becomes a one-off.
    val orphan = t.listDay(today, today).done.first { it.title == "Beber água" }
    t.remove(water)
    t.setDone(orphan.id, false)
    val loose = t.listDay(today, today).open.first { it.id == orphan.id }
    expect(loose.repeat == "", "an orphan copy unchecks into a one-off")

    // An overdue repeat shows once and moves from its due date.
    val bill = t.create("Pagar", "2026-12-13", true, repeat = "daily")
    expect(t.listDay(today, today).overdue.count { it.title == "Pagar" } == 1, "an overdue repeat shows once")
    t.setDone(bill, true)
    expect(t.listDay(today, today).overdue.count { it.title == "Pagar" && it.day == "2026-12-14" } == 1, "it moves to the day after its due date")

    // Editing the repeat: gaining one moves to the rule's first day, losing it
    // leaves a one-off where it is and keeps the done copies.
    val plainTask = t.create("Relatório avulso", "2026-12-19")
    t.update(plainTask, repeat = "weekdays")
    val gained = t.find(plainTask)
    expect(gained.repeat == "weekdays" && gained.day == "2026-12-21", "gaining Weekdays on a Saturday moves to Monday: " + gained.day)
    t.setDone(plainTask, true)
    t.update(plainTask, repeat = "")
    val lost = t.find(plainTask)
    expect(lost.repeat == "" && lost.day == "2026-12-22" && !lost.done, "losing the repeat stays a one-off on its day: $lost")
    expect(t.listDay("2026-12-21", today).done.count { it.title == "Relatório avulso" } == 1, "and the done copy stays")
    val monthlyTask = t.create("Aluguel", "2026-12-31", repeat = "monthly:31")
    t.update(monthlyTask, title = "Aluguel do mês")
    expect(t.find(monthlyTask).day == "2026-12-31", "an edit that keeps the rule does not move the task")
  }
}
