package xyz.eaedave.suzu.data

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before

/** A fresh in-memory database per test, and the desktop tests' expect helpers. */
abstract class StoreTest {
  lateinit var db: Db

  @Before
  fun openDb() {
    db = Db.inMemory(ApplicationProvider.getApplicationContext())
  }

  @After
  fun closeDb() {
    db.room.close()
  }

  fun expect(condition: Boolean, message: String) = assertTrue(message, condition)

  fun expectThrows(fragment: String, message: String, block: () -> Unit) {
    try {
      block()
    } catch (e: StoreError) {
      assertTrue("$message: wrong error ${e.message}", e.message!!.contains(fragment))
      return
    }
    fail("$message: did not throw")
  }

  fun titles(rows: List<Task>) = rows.joinToString("|") { it.title }

  fun count(sql: String, vararg args: Any?): Long = db.read { it.first(sql, *args)!!.values.first() as Long }
}

/** The app's own database (Db.get) is one for the whole test process: a test that writes to it leaves it empty. */
fun Db.wipe() = write { tx ->
  listOf("tasks", "lists", "habits", "habit_times", "habit_logs", "habit_notified", "custom_holidays", "bell_seen", "prefs", "sync_state").forEach { tx.exec("DELETE FROM $it") }
}
