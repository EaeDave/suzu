package xyz.eaedave.suzu.edit

import android.content.Context
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.widget.EditContract

/**
 * The sheet as the widget opens it, on the app's own database: one test, as
 * Db.get keeps a single database for the process.
 */
@RunWith(RobolectricTestRunner::class)
class EditActivityTest {
  @get:Rule val compose = createEmptyComposeRule()

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val today = LocalDate.now()

  // Room refuses the main thread, which is the test's.
  private fun <T> io(block: (Db) -> T): T = runBlocking(Dispatchers.IO) { block(Db.get(context)) }

  private fun waitFor(text: String, substring: Boolean = false) =
    compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

  // Robolectric leaves a finished activity RESUMED in the scenario: ask it.
  private fun finishing(scenario: ActivityScenario<*>): Boolean {
    var finishing = true
    scenario.onActivity { finishing = it.isFinishing }
    return finishing
  }

  private fun waitClosed(scenario: ActivityScenario<*>) = compose.waitUntil(5_000) { finishing(scenario) }

  @Test
  fun sheetPaths() {
    // Save refuses a blank title inline and writes nothing.
    ActivityScenario.launch<EditActivity>(EditContract.newTask(context, today, null)).use { s ->
      waitFor("Save")
      compose.onNodeWithText("Save").performClick()
      waitFor("task title is empty", substring = true)
      assertTrue("still open", !finishing(s))
      assertTrue("nothing written", io { it.tasks.listDay(today.toString(), today.toString()).open.isEmpty() })
    }

    // The overdue checkbox asks only "due date or today"; the due day is the first answer.
    val dueDay = today.minusDays(2)
    val late = io { it.tasks.create("Pagar <b>luz</b>", dueDay.toString()) }
    ActivityScenario.launch<EditActivity>(EditContract.editTask(context, late, completeOverdue = true)).use { s ->
      waitFor("When did you do \"Pagar <b>luz</b>\"?")
      assertTrue("no editor", compose.onAllNodesWithText("Save").fetchSemanticsNodes().isEmpty())
      compose.onNodeWithText("On " + dueDay.format(DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH))).performClick()
      waitClosed(s)
    }
    val done = io { it.tasks.find(late) }
    assertTrue("done on its due day: $done", done.done && done.doneOn == dueDay.toString())

    // Deleting a repeating task warns that every date goes, then removes the series.
    val daily = io { it.tasks.create("Escovar os dentes", today.toString(), repeat = "daily") }
    ActivityScenario.launch<EditActivity>(EditContract.editTask(context, daily)).use { s ->
      waitFor("Delete", substring = true)
      compose.onNodeWithText("Delete", substring = true).performClick()
      waitFor("It repeats. Every date goes.")
      compose.onNodeWithText("Delete").performClick()
      waitClosed(s)
    }
    assertTrue("series gone", io { db -> runCatching { db.tasks.find(daily) }.isFailure })

    // A one-off task's confirmation says nothing about dates; Cancel keeps it.
    val once = io { it.tasks.create("Ligar", today.toString()) }
    ActivityScenario.launch<EditActivity>(EditContract.editTask(context, once)).use { s ->
      waitFor("Delete", substring = true)
      compose.onNodeWithText("Delete", substring = true).performClick()
      waitFor("Delete \"Ligar\"?")
      assertTrue("no repeat line", compose.onAllNodesWithText("It repeats. Every date goes.").fetchSemanticsNodes().isEmpty())
      compose.onNodeWithText("Cancel").performClick()
      waitFor("Save")
      assertTrue("still open", !finishing(s))
    }
    assertEquals("Ligar", io { it.tasks.find(once).title })

    // Save tapped twice before the first write lands creates one task.
    ActivityScenario.launch<EditActivity>(EditContract.newTask(context, today, null)).use { s ->
      waitFor("Save")
      compose.onAllNodes(hasSetTextAction())[0].performTextInput("Duas vezes")
      compose.onNodeWithText("Save").performClick()
      compose.onNodeWithText("Save").performClick()
      waitClosed(s)
    }
    assertEquals(1, io { db -> db.tasks.listDay(today.toString(), today.toString()).open.count { it.title == "Duas vezes" } })
  }
}
