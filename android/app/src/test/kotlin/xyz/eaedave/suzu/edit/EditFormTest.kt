package xyz.eaedave.suzu.edit

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.eaedave.suzu.data.StoreTest

/** The sheet's fields against a real store: tasks/TaskColumn.qml's rules, the store's errors. */
@RunWith(RobolectricTestRunner::class)
class EditFormTest : StoreTest() {
  private val day = "2026-12-19" // a Saturday

  @Test
  fun newTaskRefusalsStayInlineAndWriteNothing() {
    val form = EditForm(null, day)
    form.title = "   "
    expect(!form.save(db.tasks) && form.error!!.contains("title is empty"), "blank title refused: ${form.error}")
    form.title = "Jantar"
    form.pickTime("21:0")
    expect(!form.save(db.tasks) && form.error!!.contains("HH:MM"), "half-typed time refused: ${form.error}")
    expect(count("SELECT COUNT(*) FROM tasks") == 0L, "a refusal writes nothing")
    form.pickTime("21:00")
    expect(form.save(db.tasks) && form.error == null, "a whole time saves and clears the error")
  }

  @Test
  fun timeBringsAReminderAndClearingDropsThem() {
    val form = EditForm(null, day)
    form.pickTime("2")
    expect(form.reminders.isEmpty(), "a partial time picks no reminder")
    form.pickTime("21:00")
    expect(form.reminders == listOf(0), "a new time warns at that time")
    form.toggleReminder(30)
    form.toggleReminder(5)
    form.toggleReminder(60)
    expect(form.reminders == listOf(0, 5, 30), "at most 3, ascending: ${form.reminders}")
    form.pickTime("")
    expect(form.reminders.isEmpty(), "no time, no reminders")

    // An edited task that had a time keeps its "no reminder".
    val id = db.tasks.create("Café", day, time = "17:00")
    val edit = EditForm(db.tasks.find(id), day)
    edit.pickTime("18:00")
    expect(edit.reminders.isEmpty(), "edited task's choice kept")
  }

  @Test
  fun createsEveryFieldAndEditsKeepUntouchedRules() {
    val list = db.lists.create("Rotina")
    val form = EditForm(null, day, list)
    form.title = "Jantar"
    form.pickTime("21:00")
    form.toggleReminder(30)
    form.pickRepeat("weekly")
    expect(form.weekdays == listOf(6), "weekly starts on the day's weekday")
    form.toggleWeekday(1)
    form.toggleWeekday(6)
    form.toggleWeekday(1)
    expect(form.weekdays == listOf(1), "the last weekday stays on: ${form.weekdays}")
    form.important = true
    form.icon = "meal"
    expect(form.save(db.tasks), "saved: ${form.error}")
    val task = db.tasks.listDay("2026-12-21", day).open.single()
    expect(
      task.title == "Jantar" && task.time == "21:00" && task.reminders == listOf(0, 30) && task.repeat == "weekly:1" &&
        task.listId == list && task.important && task.icon == "meal",
      "every field stored, moved to the first Monday: $task",
    )

    val monthly = db.tasks.create("Aluguel", "2026-12-31", repeat = "monthly:31")
    db.tasks.setDone(monthly, true)
    val edit = EditForm(db.tasks.find(monthly), day)
    expect(edit.repeat == "monthly", "kind read back")
    edit.listId = null
    edit.title = "Aluguel do mês"
    expect(edit.save(db.tasks), "edit saved: ${edit.error}")
    val after = db.tasks.find(monthly)
    expect(after.repeat == "monthly:31" && after.day == "2027-01-31" && after.title == "Aluguel do mês", "unchanged rule kept on the 31st: $after")

    val moved = EditForm(db.tasks.find(task.id), day)
    moved.listId = null
    moved.pickRepeat("")
    moved.icon = ""
    expect(moved.save(db.tasks), "cleared: ${moved.error}")
    val cleared = db.tasks.find(task.id)
    expect(cleared.listId == null && cleared.repeat == "" && cleared.icon == "", "no list, no repeat, no icon: $cleared")
  }

  @Test
  fun closedTaskRefusesEdits() {
    val id = db.tasks.create("Feita", day)
    db.tasks.setDone(id, true)
    val form = EditForm(db.tasks.find(id), day)
    expect(form.closed, "a done task opens closed")
    form.title = "Outra"
    expect(!form.save(db.tasks) && form.error!!.contains("closed"), "the store refuses: ${form.error}")
  }
}
