package xyz.eaedave.suzu.reminders

import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.isoOf
import xyz.eaedave.suzu.data.nowIso
import xyz.eaedave.suzu.data.wipe
import xyz.eaedave.suzu.sync.Change
import xyz.eaedave.suzu.sync.SyncClient

/** The bell's two windows, on the app's own database: a locked phone's screen, and over the open app. */
@RunWith(RobolectricTestRunner::class)
class BellTest {
  @get:Rule val compose = createEmptyComposeRule()

  private val context = ApplicationProvider.getApplicationContext<Application>()

  // Room refuses the main thread, which is the test's.
  private fun <T> io(block: (Db) -> T): T = runBlocking(Dispatchers.IO) { block(Db.get(context)) }

  @Before
  @After
  fun clean() = io { it.wipe() }

  /** A starred task whose time just rang. */
  private fun rang(title: String): String = io { db ->
    val at = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
    val instant = at.atZone(ZoneId.systemDefault()).toInstant()
    db.tasks.create(
      title, at.toLocalDate().toString(), true, time = "%02d:%02d".format(at.hour, at.minute), reminders = listOf(0), now = isoOf(instant.minusSeconds(3600)),
    ).also { db.tasks.markNotified(it, isoOf(instant)) }
  }

  /** What a sync brings when it was seen on the computer. */
  private fun seenElsewhere() = io { db ->
    val stamp = JsonPrimitive(nowIso())
    SyncClient(db).apply(listOf(Change("bell_seen", JsonObject(mapOf("id" to JsonPrimitive("bell"), "at" to stamp, "updated_at" to stamp, "deleted_at" to JsonNull)))))
  }

  private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

  private fun closed(scenario: ActivityScenario<*>): Boolean {
    var closed = true
    scenario.onActivity { closed = it.isFinishing }
    return closed
  }

  private fun screen(block: (ActivityScenario<BellActivity>) -> Unit) =
    ActivityScenario.launch<BellActivity>(Intent(context, BellActivity::class.java)).use(block)

  @Test
  fun theLockedPhonesScreen() {
    val first = rang("Entregar o contrato")
    val second = rang("Ligar para o banco")
    screen { s ->
      waitFor("Ligar para o banco")
      compose.onNodeWithText("1 more").assertExists()
      compose.onNodeWithText("Done").performClick()
      waitFor("Entregar o contrato")
      assertTrue("the one shown is done, the other goes on", io { it.tasks.find(second).done && !it.tasks.find(first).done } && !closed(s))
      seenElsewhere()
      compose.waitUntil(5_000) { closed(s) }
      assertTrue("seen on the computer it leaves, the task still open", io { !it.tasks.find(first).done })
    }
  }

  @Test
  fun closingItIsSeeing() {
    val id = rang("Entregar o contrato")
    screen { s ->
      waitFor("Close")
      compose.onNodeWithText("Close").performClick()
      compose.waitUntil(5_000) { closed(s) }
    }
    compose.waitUntil(5_000) { io { Bell.waiting(it).ids.isEmpty() } }
    assertTrue("closed is seen, not done", io { !it.tasks.find(id).done })
  }

  /** A phone that hides what its notices say while locked shows the bell, not the task, and has nothing to complete. */
  @Test
  fun whatALockedPhoneKeeps() {
    rang("Entregar o contrato")
    shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
    Settings.Secure.putInt(context.contentResolver, "lock_screen_allow_private_notifications", 0)
    screen { s ->
      waitFor("Starred task")
      compose.onNodeWithText("Entregar o contrato").assertDoesNotExist()
      compose.onNodeWithText("Done").assertDoesNotExist()
      compose.onNodeWithText("Close").performClick()
      compose.waitUntil(5_000) { closed(s) }
    }
  }

  /** The minute is each task's own: one answered late gives the next its whole minute. */
  @Test
  fun aMinuteForEachTask() {
    val first = rang("Entregar o contrato")
    rang("Ligar para o banco")
    screen { s ->
      waitFor("Ligar para o banco")
      compose.mainClock.advanceTimeBy(45_000)
      compose.onNodeWithText("Done").performClick()
      waitFor("Entregar o contrato")
      compose.mainClock.advanceTimeBy(45_000)
      assertTrue("the next one is still there", !closed(s))
      compose.mainClock.advanceTimeBy(20_000)
      compose.waitUntil(5_000) { closed(s) }
    }
    assertEquals("with no answer it goes unseen", setOf(first), io { Bell.waiting(it).ids })
  }

  private val windows get() = Shadow.extract<ShadowWindowManagerImpl>(context.getSystemService(WindowManager::class.java)).views

  /** Frames pass with the time, as on a phone, instead of a whole move at once: one frame per step. */
  private fun after(ms: Int) {
    ShadowChoreographer.setPaused(true)
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    repeat(ms / 50) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)) }
  }

  @Test
  fun overTheOpenApp() {
    rang("Revisar o contrato")
    io { BellOverlay.show(context, false) }
    after(1_000)
    assertEquals("it comes down: the bell, and what takes the touch over it", 2, windows.size)
    val (drawn, hand) = windows.map { it.layoutParams as WindowManager.LayoutParams }
    assertTrue("a touch beside the bell is the app's", drawn.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0 && drawn.alpha <= 0.8f)
    assertTrue("only the bell takes one: ${hand.width}x${hand.height} at ${hand.y}", hand.width < drawn.width && hand.y > drawn.height / 2 - hand.height && hand.y + hand.height <= drawn.height)
    seenElsewhere()
    io { Bell.settle(it) }
    after(1_000)
    assertEquals("seen on the computer, it goes back up", 0, windows.size)

    // With nothing that waits (a warning ahead) what is seen elsewhere does not take it away.
    io { BellOverlay.show(context, false) }
    after(1_000)
    io { Bell.settle(it) }
    after(1_000)
    assertEquals("a warning ahead stays its 10 s", 2, windows.size)
    // The next notice comes just as this one leaves.
    var waited = 0
    while (BellOverlay.out && waited++ < 200) after(50)
    assertEquals("on its way up, still drawn but not in the way", 1, windows.size)
    io { BellOverlay.show(context, false) }
    after(2_000)
    assertEquals("one bell, whatever comes as it leaves", 2, windows.size)
    after(10_000)
    assertEquals("and none is left behind", 0, windows.size)
  }

  @Test
  fun aTapOnItIsSeeing() {
    val id = rang("Revisar o contrato")
    io { BellOverlay.show(context, false) }
    after(1_000)
    windows[1].performClick()
    after(1_000)
    assertEquals("it leaves at once", 0, windows.size)
    compose.waitUntil(5_000) { io { Bell.waiting(it).ids.isEmpty() } }
    assertTrue("seen, not done", io { !it.tasks.find(id).done })
  }

  @Test
  fun whenItStaysAway() {
    val notices = context.getSystemService(NotificationManager::class.java)
    val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
    fun comes(importance: Int = NotificationManager.IMPORTANCE_HIGH): Boolean {
      notices.createNotificationChannel(NotificationChannel("test$importance", "test", importance))
      io { Bell.ring(context, "test$importance", false) }
      after(1_000)
      return windows.isNotEmpty().also { after(12_000) }
    }
    assertTrue("not without the permission", !comes())
    ShadowSettings.setCanDrawOverlays(true)
    assertTrue("with it, it comes", comes())
    assertTrue("not when the user made these notices silent", !comes(NotificationManager.IMPORTANCE_LOW))
    keyguard.setKeyguardLocked(true)
    assertTrue("not over a locked phone", !comes())
    keyguard.setKeyguardLocked(false)
    notices.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
    assertTrue("not with Do Not Disturb", !comes())
    notices.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
    assertTrue("and it comes again after", comes())
  }
}
