package xyz.eaedave.suzu.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.updateAppWidgetState
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.StoreError
import xyz.eaedave.suzu.reminders.Bell
import xyz.eaedave.suzu.ui.Sounds
import xyz.eaedave.suzu.sync.SyncWork

/** How the widget opens the edit sheet (edit/EditActivity.kt). */
object EditContract {
  const val ACTIVITY = "xyz.eaedave.suzu.edit.EditActivity"
  /** Edit this task. */
  const val EXTRA_TASK_ID = "xyz.eaedave.suzu.edit.TASK_ID"
  /** New task on this day, "yyyy-MM-dd". */
  const val EXTRA_DAY = "xyz.eaedave.suzu.edit.DAY"
  /** New task in this list (the widget's filter); absent is no list. */
  const val EXTRA_LIST_ID = "xyz.eaedave.suzu.edit.LIST_ID"
  /** With EXTRA_TASK_ID: an overdue task was checked; ask "due date or today", then setDone. */
  const val EXTRA_COMPLETE_OVERDUE = "xyz.eaedave.suzu.edit.COMPLETE_OVERDUE"
  /** A habit's sheet on EXTRA_DAY: a step back or an amount typed (the panel's habit menu). */
  const val EXTRA_HABIT_ID = "xyz.eaedave.suzu.edit.HABIT_ID"

  fun editHabit(context: Context, habitId: String, day: LocalDate): Intent =
    Intent().setComponent(ComponentName(context, ACTIVITY))
      .putExtra(EXTRA_HABIT_ID, habitId)
      .putExtra(EXTRA_DAY, day.toString())

  fun editTask(context: Context, taskId: String, completeOverdue: Boolean = false): Intent =
    Intent().setComponent(ComponentName(context, ACTIVITY))
      .putExtra(EXTRA_TASK_ID, taskId)
      .apply { if (completeOverdue) putExtra(EXTRA_COMPLETE_OVERDUE, true) }

  fun newTask(context: Context, day: LocalDate, listId: String?): Intent =
    Intent().setComponent(ComponentName(context, ACTIVITY))
      .putExtra(EXTRA_DAY, day.toString())
      .apply { if (listId != null) putExtra(EXTRA_LIST_ID, listId) }
}

/** Action parameters: what a tap does and on what. */
object Params {
  val OP = ActionParameters.Key<String>("op")
  val ARG = ActionParameters.Key<String>("arg")
}

/** Taps that change only this widget's state: day, month, list filter, picker, folds. */
class StateAction : ActionCallback {
  companion object {
    /** Arg is the day: sent by [DayReceiver] for a newly picked day, by the selected day's own cell otherwise. */
    const val DAY = "day"
    const val TODAY = "today"
    const val MONTH = "month"
    const val PICKER = "picker"
    const val LIST = "list"
    const val COMPLETED = "completed"
    const val HABITS = "habits"

    /** Changes the widget's state, redraws it, then pulls (at most every 10 s). */
    suspend fun run(context: Context, glanceId: GlanceId, op: String?, arg: String?) {
      val today = LocalDate.now()
      updateAppWidgetState(context, glanceId) { p ->
        when (op) {
          DAY -> WidgetState.selectDay(p, LocalDate.parse(arg), today)
          TODAY -> WidgetState.goToToday(p)
          MONTH -> WidgetState.moveMonth(p, arg!!.toLong(), today)
          PICKER -> WidgetState.togglePicker(p)
          LIST -> WidgetState.chooseList(p, arg)
          COMPLETED -> WidgetState.toggle(p, WidgetKeys.COMPLETED_OPEN)
          HABITS -> WidgetState.toggle(p, WidgetKeys.HABITS_CLOSED)
        }
      }
      // Whoever uses the widget saw what rang.
      if (withContext(Dispatchers.IO) { Bell.see(Db.get(context)) }) SuzuWidget.refresh(context) else SuzuWidget.redraw(context, glanceId)
      withContext(Dispatchers.IO) { SyncWork.pull(context) }
    }
  }

  override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
    run(context, glanceId, parameters[Params.OP], parameters[Params.ARG])
}

/** Taps that write: a task checked or unchecked, a habit's step. The store starts the sync. */
class WriteAction : ActionCallback {
  companion object {
    const val DONE = "done"
    const val UNDONE = "undone"
    /** A habit's + or ✓; ARG is "id day". */
    const val HABIT = "habit"

    /**
     * Writes that outlive what started them (the box's [TapActivity] closes at
     * once), one at a time in tap order: a quick check then uncheck lands as
     * the user left it.
     */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** [write], its sound, then redraw, in the background. */
    fun launch(context: Context, op: String, arg: String) {
      background.launch {
        write(Db.get(context), op, arg)?.let { Sounds.play(context, it) }
        SuzuWidget.refresh(context)
      }
    }

    /**
     * ARG for DONE/UNDONE is "id day", HABIT "id day done", as the widget drew
     * them: a second tap before the redraw, or a sync meanwhile, finds another
     * state and does nothing, so it never skips a repeat or hits a gone row.
     * Returns the sound the panel plays for what was written (a task checked,
     * a habit step or one taken back), null when it plays none or nothing changed.
     */
    fun write(db: Db, op: String?, arg: String): Int? {
      val parts = arg.split(" ")
      try {
        when (op) {
          DONE, UNDONE -> {
            val done = op == DONE
            val task = runCatching { db.tasks.find(parts[0]) }.getOrNull() ?: return null
            if (task.day != parts.getOrNull(1) || task.done == done) return null
            db.tasks.setDone(task.id, done)
            return if (done) Sounds.COMPLETE else null
          }
          HABIT -> {
            val (id, day) = parts
            val habit = db.habits.forDay(day).firstOrNull { it.id == id } ?: return null
            if (habit.done.toString() != parts.getOrNull(2)) return null
            // + adds a step; a done "once" habit's ✓ takes it back (HabitSection.qml press).
            if (habit.mode == "once") {
              db.habits.setAmount(id, day, if (habit.done) 0.0 else 1.0)
              return if (habit.done) Sounds.WONT_DO else Sounds.COMPLETE
            }
            if (habit.done) return null
            db.habits.add(id, day, habit.step)
            return Sounds.COMPLETE
          }
        }
      } catch (e: StoreError) {
        // Changed elsewhere between the check and the write: the redraw shows what is there.
      }
      return null
    }
  }

  override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
    val arg = parameters[Params.ARG]!!
    withContext(Dispatchers.IO) { write(Db.get(context), parameters[Params.OP], arg)?.let { Sounds.play(context, it) } }
    SuzuWidget.refresh(context)
  }
}
