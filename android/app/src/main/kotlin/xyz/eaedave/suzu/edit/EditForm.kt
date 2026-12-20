package xyz.eaedave.suzu.edit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import xyz.eaedave.suzu.data.Repeat
import xyz.eaedave.suzu.data.StoreError
import xyz.eaedave.suzu.data.Task
import xyz.eaedave.suzu.data.TaskStore

/**
 * The sheet's fields for a new task on `day` (in `listId`) or an existing
 * `task`, with tasks/TaskColumn.qml's rules; the store validates on save.
 */
class EditForm(val task: Task?, val day: String, listId: String? = null) {
  private val rule = task?.repeat?.takeIf { it != "" }?.let { Repeat.parse(it) }

  var title by mutableStateOf(task?.title ?: "")
  /** "" for none; HH:MM once typed in full. */
  var time by mutableStateOf(task?.time ?: "")
    private set
  /** Minutes before the time, ascending. */
  var reminders by mutableStateOf(task?.reminders ?: emptyList())
    private set
  /** "" or a Repeat.KINDS entry, with the weekly days (0 = Sunday). */
  var repeat by mutableStateOf(rule?.kind ?: "")
    private set
  var weekdays by mutableStateOf(rule?.weekdays ?: emptyList())
    private set
  var listId by mutableStateOf(task?.listId ?: listId)
  var important by mutableStateOf(task?.important ?: false)
  var icon by mutableStateOf(task?.icon ?: "")
  /** The store's refusal of the last save, shown under the title. */
  var error by mutableStateOf<String?>(null)

  /** A closed task is history: it only reopens or goes. */
  val closed get() = task?.done == true

  /** The day a repeat is anchored on: the task's next date, or the new task's day. */
  private val anchor get() = task?.day ?: day

  // Picking a time warns at that time unless reminders were already chosen (an
  // edited task that had a time keeps its choice, "no reminder" included);
  // clearing it drops them, as they have nothing to count from.
  fun pickTime(value: String) {
    time = value
    if (value == "") reminders = emptyList()
    else if (reminders.isEmpty() && task?.time.isNullOrEmpty() && runCatching { TaskStore.checkTime(value) }.isSuccess) reminders = listOf(0)
  }

  /** Past the limit a new one is refused. */
  fun toggleReminder(offset: Int) {
    reminders = if (offset in reminders) reminders - offset
    else if (reminders.size < TaskStore.MAX_REMINDERS) (reminders + offset).sorted()
    else reminders
  }

  fun clearReminders() {
    reminders = emptyList()
  }

  /** Weekly always starts on the task's weekday, never on a stale pick. */
  fun pickRepeat(kind: String) {
    if (kind == "weekly" && repeat != "weekly") weekdays = listOf(Repeat.weekdayOf(anchor))
    repeat = kind
  }

  /** The last weekday stays on: a weekly repeat needs at least one. */
  fun toggleWeekday(weekday: Int) {
    weekdays = if (weekday !in weekdays) (weekdays + weekday).sorted()
    else if (weekdays.size > 1) weekdays - weekday
    else weekdays
  }

  /** The stored rule; an unchanged one stays as it was (a monthly on the 31st keeps it). */
  fun rule(): String = when {
    repeat == "" -> ""
    rule != null && rule.kind == repeat && rule.weekdays == weekdays -> task!!.repeat
    else -> Repeat.ruleFor(repeat, anchor, weekdays)
  }

  /** Creates or updates the task; false with `error` set when the store refuses. */
  fun save(store: TaskStore): Boolean {
    try {
      if (task == null) store.create(title, day, important, rule(), time, reminders, listId, icon)
      else store.update(task.id, title, time, reminders, rule(), important, listId ?: "", icon)
      error = null
      return true
    } catch (e: StoreError) {
      error = e.message
      return false
    }
  }
}
