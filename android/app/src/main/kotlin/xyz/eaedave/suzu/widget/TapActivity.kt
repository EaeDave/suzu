package xyz.eaedave.suzu.widget

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import xyz.eaedave.suzu.data.Task

/**
 * Where a task's box in the widget's list lands. Glance's list opens only
 * activities, so this one closes at once, without a window, and writes in the
 * background: the box already flipped on the launcher when it was tapped.
 */
class TapActivity : Activity() {
  companion object {
    /** The task as the widget drew it, "id day" (see [WriteAction.write]). */
    private const val EXTRA_TASK = "xyz.eaedave.suzu.widget.TASK"

    /** The fill-in for a task's box, the task as drawn; the launcher adds the new checked state. */
    fun check(context: Context, task: Task): Intent =
      Intent().setComponent(ComponentName(context, TapActivity::class.java)).putExtra(EXTRA_TASK, "${task.id} ${task.day}")
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val task = intent.getStringExtra(EXTRA_TASK)
    val done = intent.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false)
    finish()
    if (task != null) WriteAction.launch(applicationContext, if (done) WriteAction.DONE else WriteAction.UNDONE, task)
  }
}
