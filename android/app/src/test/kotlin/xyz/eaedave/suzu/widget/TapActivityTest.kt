package xyz.eaedave.suzu.widget

import android.content.Context
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.Task

// A task's box flips on the launcher first; the tap then lands here with the
// new checked state, and the task follows it: checked is done, unchecked is
// open again. A tap whose task changed meanwhile writes nothing.
@RunWith(RobolectricTestRunner::class)
class TapActivityTest {
  private val app = ApplicationProvider.getApplicationContext<Context>()
  private val io = Executors.newSingleThreadExecutor()

  /** Room refuses the main thread outside tests' in-memory databases. */
  private fun <T> onIo(block: () -> T): T = io.submit(Callable(block)).get()

  /** The box's fill-in for the task as drawn, sent with the state the launcher flipped it to. */
  private fun tap(task: Task, checked: Boolean) {
    val intent = TapActivity.check(app, task).putExtra(RemoteViews.EXTRA_CHECKED, checked)
    Robolectric.buildActivity(TapActivity::class.java, intent).create()
  }

  private fun waitFor(what: String, done: () -> Boolean) {
    val until = System.currentTimeMillis() + 5000
    while (!onIo(done)) {
      check(System.currentTimeMillis() < until) { "timed out waiting for $what" }
      Thread.sleep(20)
    }
  }

  @Test
  fun theFlippedStateIsWhatGetsWritten() {
    val db = Db.get(app)
    val day = LocalDate.now().toString()
    val id = onIo { db.tasks.create("Jantar", day) }
    val drawn = onIo { db.tasks.find(id) }

    tap(drawn, checked = true)
    waitFor("Jantar done") { db.tasks.find(id).done }

    tap(onIo { db.tasks.find(id) }, checked = false)
    waitFor("Jantar open again") { !db.tasks.find(id).done }

    // Drawn on another day than the task's: stale, so it writes nothing. Taps
    // land in order, so once the valid tap after it lands, the stale one is done too.
    tap(drawn.copy(day = LocalDate.now().plusDays(1).toString()), checked = true)
    val other = onIo { db.tasks.create("Café", day) }
    tap(onIo { db.tasks.find(other) }, checked = true)
    waitFor("Café done") { db.tasks.find(other).done }
    assertEquals(false, onIo { db.tasks.find(id).done })
  }
}
