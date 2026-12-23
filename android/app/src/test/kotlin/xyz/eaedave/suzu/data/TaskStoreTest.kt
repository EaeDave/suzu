package xyz.eaedave.suzu.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** tests/TasksTest.qml.in, ported: the same cases against the phone's store. */
@RunWith(RobolectricTestRunner::class)
class TaskStoreTest : StoreTest() {
  private val today = "2026-12-15"

  private fun localDay(iso: String) = Instant.parse(iso).atZone(ZoneId.systemDefault()).toLocalDate().toString()

  private fun localIso(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0) =
    isoOf(LocalDateTime.of(year, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant())

  @Test
  fun tasks() {
    val t = db.tasks

    // Input at the boundary.
    expectThrows("empty", "blank title") { t.create("   ", today) }
    expectThrows("YYYY-MM-DD", "bad day") { t.create("x", "15/12/2026") }
    expectThrows("at most 500", "long title") { t.create("a".repeat(501), today) }

    val low = t.create("  Academia\n ", today)
    val high = t.create("Revisar PR", today, true)
    val plain = t.create("<img src=x>", today)
    t.create("Pagar fatura", "2026-12-14", true)
    val oldDone = t.create("Antiga feita", "2026-12-10")
    t.setDone(oldDone, true)
    t.create("Amanhã", "2026-12-16")

    var day = t.listDay(today, today)
    expect(titles(day.open) == "Revisar PR|Academia|<img src=x>", "open starred first, title trimmed, markup kept literal: " + titles(day.open))
    expect(day.open[0].important && !day.open[1].important, "a task says whether it is starred")
    expect(titles(day.overdue) == "Pagar fatura", "overdue holds only open earlier tasks: " + titles(day.overdue))

    val tomorrow = t.listDay("2026-12-16", today)
    expect(tomorrow.overdue.isEmpty() && titles(tomorrow.open) == "Amanhã", "other days show only their own tasks")

    t.setDone(high, true)
    day = t.listDay(today, today)
    expect(titles(day.done) == "Revisar PR" && day.open.size == 2, "done moves to completed")
    t.setDone(high, false)
    expect(t.listDay(today, today).open.size == 3, "undo brings it back")

    t.update(plain, important = true)
    expect(titles(t.listDay(today, today).open) == "Revisar PR|<img src=x>|Academia", "starring reorders")

    // A day reads as a timeline: by time, the ones without one last; starred still first.
    t.create("Jantar", "2026-12-27", time = "21:00")
    t.create("Sem hora", "2026-12-27")
    t.create("Café da tarde", "2026-12-27", time = "17:00")
    t.create("Remédio", "2026-12-27", true, time = "21:30")
    t.create("Almoçar", "2026-12-27", time = "12:00")
    val timeline = titles(t.listDay("2026-12-27", today).open)
    expect(timeline == "Remédio|Almoçar|Café da tarde|Jantar|Sem hora", "a day goes by time: $timeline")

    var marks = t.monthMarks("2026-11-29", "2027-01-09", today)
    expect(marks[today]!!.count == 3 && !marks[today]!!.overdue, "today has 3 dots")
    expect(marks["2026-12-14"]!!.count == 1 && marks["2026-12-14"]!!.overdue, "past open day is marked overdue")
    expect(marks["2026-12-10"] == null, "done tasks leave no dot")
    t.create("Primeira célula", "2026-11-29")
    t.create("Última célula", "2027-01-09")
    marks = t.monthMarks("2026-11-29", "2027-01-09", today)
    expect(marks["2026-11-29"] != null && marks["2027-01-09"] != null, "both ends of the grid range get dots")
    expect(t.listDay("2026-12-14", today).overdue.isEmpty(), "a past day shows no overdue section")

    // Time and reminder: stored with the task, validated at the boundary.
    expectThrows("HH:MM", "hour out of range") { t.create("x", "2026-12-18", time = "24:00") }
    expectThrows("HH:MM", "time needs two digits") { t.create("x", "2026-12-18", time = "9:30") }
    expectThrows("expected one of", "unknown reminder offset") { t.create("x", "2026-12-18", time = "18:00", reminders = listOf(7)) }
    expectThrows("no time", "reminder without a time") { t.create("x", "2026-12-18", time = "", reminders = listOf(10)) }
    expectThrows("at most 3", "a fourth reminder") { t.create("x", "2026-12-18", time = "18:00", reminders = listOf(0, 5, 10, 30)) }
    expectThrows("repeated", "the same reminder twice") { t.create("x", "2026-12-18", time = "18:00", reminders = listOf(5, 5)) }
    t.create("Academia às 18", "2026-12-18", time = "18:00", reminders = listOf(10, 0, 5))
    t.create("Reunião", "2026-12-18", time = "09:30", reminders = listOf(0))
    t.create("Sem aviso", "2026-12-18", time = "07:00", reminders = emptyList())
    t.create("Sem hora", "2026-12-18")
    val byTitle = t.listDay("2026-12-18", today).open.associateBy { it.title }
    expect(byTitle["Academia às 18"]!!.time == "18:00" && byTitle["Academia às 18"]!!.reminders == listOf(0, 5, 10), "three reminders are stored, ascending")
    expect(byTitle["Reunião"]!!.reminders == listOf(0), "At time is offset 0, not no reminder")
    expect(byTitle["Sem aviso"]!!.time == "07:00" && byTitle["Sem aviso"]!!.reminders.isEmpty(), "a time can have no reminder")
    expect(byTitle["Sem hora"]!!.time == "" && byTitle["Sem hora"]!!.reminders.isEmpty(), "no time reads back empty")

    // A repeating task keeps its time and reminders on the done copy and on the next date.
    val daily = t.create("Remédio", "2026-12-18", repeat = "daily", time = "08:00", reminders = listOf(5, 30))
    t.setDone(daily, true)
    val copy = t.listDay("2026-12-18", today).done.first { it.title == "Remédio" }
    val next = t.listDay("2026-12-19", today).open.first { it.title == "Remédio" }
    expect(copy.time == "08:00" && copy.reminders == listOf(5, 30), "the done copy keeps time and reminders")
    expect(next.time == "08:00" && next.reminders == listOf(5, 30), "the next date keeps time and reminders")

    // Editing: only the fields given change, validated as in create.
    val edit = t.create("Editar", "2026-12-20", time = "08:00", reminders = listOf(0, 10))
    t.update(edit, title = "  Editada \n")
    var edited = t.find(edit)
    expect(edited.title == "Editada" && edited.time == "08:00" && edited.reminders == listOf(0, 10) && !edited.important, "a title edit keeps the rest: $edited")
    t.update(edit, time = "09:15", reminders = listOf(30))
    edited = t.find(edit)
    expect(edited.time == "09:15" && edited.reminders == listOf(30), "time and reminders change")
    t.update(edit, time = "")
    edited = t.find(edit)
    expect(edited.time == "" && edited.reminders.isEmpty(), "clearing the time drops the reminders")
    expectThrows("no time", "a reminder edit without a time") { t.update(edit, reminders = listOf(5)) }
    expectThrows("empty", "a blank title edit") { t.update(edit, title = "  ") }
    expectThrows("HH:MM", "a bad time edit") { t.update(edit, time = "7:00") }
    expect(t.find(edit).title == "Editada", "a refused edit changes nothing")
    t.setDone(edit, true)
    expectThrows("closed", "a done task refuses edits") { t.update(edit, title = "x") }

    // Icon: one key from Icons or none, kept by a repeating task.
    val brush = t.create("Escovar", "2026-12-21", repeat = "daily", icon = "tooth")
    expect(t.find(brush).icon == "tooth", "the icon is stored with the task")
    expect(t.find(t.create("Sem ícone", "2026-12-21")).icon == "", "no icon reads back empty")
    expectThrows("Icons.js", "an unknown icon") { t.create("x", "2026-12-21", icon = "unicorn") }
    t.setDone(brush, true)
    val brushCopy = t.listDay("2026-12-21", today).done.first { it.title == "Escovar" }
    expect(brushCopy.icon == "tooth" && t.find(brush).icon == "tooth", "the done copy and the next date keep the icon")
    t.update(brush, icon = "coffee")
    expect(t.find(brush).icon == "coffee", "an edit changes the icon")
    t.update(brush, title = "Escovar os dentes")
    expect(t.find(brush).icon == "coffee", "an edit without it keeps the icon")
    t.update(brush, icon = "")
    expect(t.find(brush).icon == "", "an edit clears the icon")
    expectThrows("Icons.js", "an unknown icon on update") { t.update(brush, icon = "unicorn") }
    db.write { it.exec("UPDATE tasks SET icon = 'retired' WHERE id = ?", brush) }
    expect(t.find(brush).icon == "", "an unknown stored key reads as no icon")

    // Deleting marks the task, so the deletion can sync; it leaves every read.
    t.remove(low, "2026-12-15T09:00:00.000Z")
    val mark = db.read { it.first("SELECT deleted_at, updated_at FROM tasks WHERE id = ?", low)!! }
    expect(mark["deleted_at"] == "2026-12-15T09:00:00.000Z" && mark["updated_at"] == mark["deleted_at"], "a deleted task stays as a stamped mark")
    expectThrows("does not exist", "a deleted task is not found") { t.find(low) }
    val todayList = t.listDay(today, today)
    expect((todayList.open + todayList.done).none { it.id == low }, "a deleted task leaves the day")
    expectThrows("expected a UUID", "bad id") { t.remove("abc") }
    // Every write stamps the task; the reminder bookkeeping does not.
    val stamped = t.create("Carimbo", today, time = "09:00", reminders = listOf(0), now = "2026-12-15T08:00:00.000Z")
    fun stampOf(id: String) = db.read { it.first("SELECT updated_at FROM tasks WHERE id = ?", id)!!["updated_at"] }
    expect(stampOf(stamped) == "2026-12-15T08:00:00.000Z", "a new task is stamped when made")
    t.markNotified(stamped, "2026-12-15T09:00:00.000Z")
    expect(stampOf(stamped) == "2026-12-15T08:00:00.000Z", "a sent reminder is not a change")
    t.update(stamped, title = "Carimbo 2", now = "2026-12-15T10:00:00.000Z")
    expect(stampOf(stamped) == "2026-12-15T10:00:00.000Z", "an edit stamps it")
    t.setDone(stamped, true, "2026-12-15T11:00:00.000Z")
    expect(stampOf(stamped) == "2026-12-15T11:00:00.000Z", "checking stamps it")
    t.remove(stamped)

    // A late task checked late: on its due day, or now (the default).
    val checkedAt = "2026-12-15T15:00:00.000Z"
    val onTime = t.create("Paga no dia", "2026-12-03")
    t.setDone(onTime, true, checkedAt, onDue = true)
    expect(t.find(onTime).doneOn == "2026-12-03", "done on its due day: " + t.find(onTime).doneOn)
    val late = t.create("Paga atrasada", "2026-12-03")
    t.setDone(late, true, checkedAt)
    expect(t.find(late).doneOn == localDay(checkedAt), "done now by default: " + t.find(late).doneOn)
    expect(t.listDay("2026-12-03", today).done.size == 2, "both stay on the day they were due")
    val rentDue = t.create("Luz", "2026-12-05", repeat = "monthly:5", time = "23:30")
    t.setDone(rentDue, true, checkedAt, onDue = true)
    val rentNow = t.create("Água", "2026-12-05", repeat = "monthly:5")
    t.setDone(rentNow, true, checkedAt)
    val fifth = t.listDay("2026-12-05", today).done
    expect(fifth.first { it.title == "Luz" }.doneOn == "2026-12-05", "a late 23:30 task done on time stays on its day")
    expect(fifth.first { it.title == "Água" }.doneOn == localDay(checkedAt), "the copy done now says today")
    expect(t.find(rentDue).day == "2027-01-05" && t.find(rentNow).day == "2027-01-05", "both move to the same next date")
    expect(t.find(rentDue).doneOn == "", "an open task has no done day")
    fun titlesHere(d: String) = t.listDay(d, today).doneHere.map { it.title }
    val hereNow = titlesHere(localDay(checkedAt))
    expect("Paga atrasada" in hereNow && "Água" in hereNow, "done today, due before: listed on today: $hereNow")
    expect("Paga no dia" !in hereNow && "Luz" !in hereNow, "done on their due day: not listed again")
    expect(t.listDay(localDay(checkedAt), today).doneHere.all { it.doneHere }, "marked as shown for reference")
    val lateNight = t.create("Tarde da noite", "2026-12-01")
    t.setDone(lateNight, true, localIso(2026, 12, 10, 23, 30))
    expect("Tarde da noite" in titlesHere("2026-12-10") && "Tarde da noite" !in titlesHere("2026-12-11"), "done at 23:30 stays on that local day")
    val skipped = t.create("Pulada", "2026-12-02")
    t.setWontDo(skipped, localIso(2026, 12, 10, 12))
    expect("Pulada" !in titlesHere("2026-12-10"), "won't do is not listed on the day it was closed")
    t.remove(lateNight)
    t.remove(skipped)

    // The count on the bar, on days no other check uses.
    fun left(d: String) = t.pendingCount(d).let { p -> p.count.toString() + if (p.late) " late" else "" }
    expect(left("2020-01-10") == "0", "nothing left is zero and not late")
    val due = t.create("Hoje", "2020-01-10")
    t.create("Amanhã também", "2020-01-11")
    expect(left("2020-01-10") == "1", "today's open task counts, tomorrow's does not")
    t.setDone(due, true)
    t.setWontDo(t.create("Pulada também", "2020-01-10"))
    t.remove(t.create("Apagada", "2020-01-10"))
    expect(left("2020-01-10") == "0", "done, won't do and deleted do not count: " + left("2020-01-10"))
    t.create("Atrasada", "2020-01-09")
    expect(left("2020-01-10") == "1 late", "a late task counts and makes it late")
    expect(left("2020-01-11") == "2 late", "on the next day today's task and the late one count")
  }

  /** tests/TasksTest.qml.in's bell, ported. */
  @Test
  fun whatTheBellWaitsWith() {
    val t = db.tasks
    val day = "2020-03-10"
    fun at(d: String, time: String) = LocalDate.parse(d).atTime(LocalTime.parse(time)).atZone(ZoneId.systemDefault()).toInstant()
    fun iso(time: String, d: String = day) = isoOf(at(d, time))
    fun rang(title: String, time: String, reminders: List<Int>, warned: String?, star: Boolean = false, made: String? = null): String {
      val id = t.create(title, day, star, time = time, reminders = reminders, now = if (made == null) iso("08:00", "2020-03-09") else iso(made))
      if (warned != null) t.markNotified(id, iso(warned))
      return id
    }
    fun waits(time: String, d: String = day) = titles(t.waiting(at(d, time).toEpochMilli()))
    rang("Três da tarde", "15:00", listOf(0, 10), "15:00")
    val four = rang("Quatro", "16:00", listOf(0), "16:00", star = true)
    rang("Só avisa antes", "15:30", listOf(30), "15:00")
    rang("Só avisa antes e avisou tarde", "15:35", listOf(30), "15:36")
    rang("Dormia na hora", "15:45", listOf(0, 10), "15:35")
    rang("Ainda não avisou", "15:40", listOf(0), null)
    rang("Criada depois da hora", "15:20", listOf(0), "15:45", made = "15:45")
    expect(waits("14:59") == "", "nothing waits before its time: " + waits("14:59"))
    expect(waits("15:00") == "Três da tarde", "it waits from its time on: " + waits("15:00"))
    expect(waits("16:05") == "Três da tarde|Quatro", "oldest first; one that only warns ahead, did not ring at its time yet or was made after it does not wait: " + waits("16:05"))
    expect(t.waiting(at(day, "16:05").toEpochMilli())[1].important, "and says which is starred")
    t.update(rang("Mudou para uma hora que passou", "18:00", listOf(0), null, star = true), time = "15:50", now = iso("16:02"))
    val late = t.create("Todo dia, feita tarde", "2020-03-09", true, "daily", "10:00", listOf(0), now = iso("08:00", "2020-03-08"))
    t.markNotified(late, iso("10:00", "2020-03-09"))
    t.setDone(late, true, iso("16:03"))
    expect(t.find(late).day == day && waits("16:05") == "Três da tarde|Quatro", "nor one that got a time already gone, by an edit or a repeat done late: " + waits("16:05"))
    t.see(iso("15:30"))
    expect(waits("16:05") == "Quatro", "what rang until it was seen is seen, what rings later is not: " + waits("16:05"))
    expect(waits("15:59", "2020-03-11") == "Quatro" && waits("16:00", "2020-03-11") == "", "it waits overnight, a day at most")
    db.write { it.exec("UPDATE bell_seen SET at = 'ontem'") }
    expect(waits("16:05") == "Três da tarde|Quatro", "a malformed synced stamp counts as never seen")
    t.setDone(four, true, iso("16:10"))
    expect(waits("16:15") == "Três da tarde", "a done one waits no more")
    db.write { it.exec("UPDATE tasks SET time = '15h' WHERE title = 'Três da tarde'") }
    expect(waits("16:15") == "", "nor does one with a malformed synced time")
  }

  @Test
  fun doneOnDueDayWithAMalformedSyncedTime() {
    val stamp = "2020-01-01T00:00:00.000Z"
    db.write { it.exec("INSERT INTO tasks (id, title, day, time, created_at, updated_at) VALUES ('6f1c2a3b-0000-4000-8000-000000000001', 'x', '2020-01-09', '9:00', ?, ?)", stamp, stamp) }
    db.tasks.setDone("6f1c2a3b-0000-4000-8000-000000000001", true, onDue = true)
    val task = db.tasks.find("6f1c2a3b-0000-4000-8000-000000000001")
    expect(task.done && task.doneOn == "2020-01-09", "a bad time counts as none: done on its day, ${task.doneOn}")
  }
}
