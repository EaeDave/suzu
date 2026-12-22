package xyz.eaedave.suzu.update

import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.eaedave.suzu.data.Db

// The app offers the newest GitHub release once it is newer than the installed
// version and not skipped; whatever comes back from the network that is not a
// release (offline, not JSON, a link outside GitHub) is no offer, never a crash.
@RunWith(RobolectricTestRunner::class)
class UpdatesTest {
  private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
  private lateinit var server: HttpServer
  private var answer = ""

  // GitHub's answer for v0.1.2, trimmed to the fields the app reads.
  private fun github(tag: String, apk: Boolean = true) = """
    {"tag_name":"$tag","html_url":"https://github.com/EaeDave/suzu/releases/tag/$tag",
     "body":"Widget Android opcional do Suzu.\r\n\r\nNovidades:\r\n- Toques mais rápidos\r\n- Calendário igual ao do desktop\r\n",
     "assets":[${if (apk) """{"name":"suzu.apk","browser_download_url":"https://github.com/EaeDave/suzu/releases/download/$tag/suzu.apk"}""" else ""}]}
  """

  // The app's database outlives a test: each starts with no release known, skipped or told.
  @Before
  fun forget() {
    io { Db.get(context).write { it.exec("DELETE FROM prefs WHERE key LIKE 'update.%'") } }
  }

  @Before
  fun serve() {
    server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/latest") { exchange ->
      val bytes = answer.toByteArray()
      exchange.sendResponseHeaders(200, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
  }

  @After
  fun stop() = server.stop(0)

  private val url get() = "http://127.0.0.1:${server.address.port}/latest"

  // The database refuses the main thread, as the app runs it.
  private fun <T> io(block: () -> T): T = runBlocking(Dispatchers.IO) { block() }

  private fun pending() = io { Updates.pending(context, url) }

  @Test
  fun readsTheVersionNotesAndApkOfARelease() {
    val release = Updates.parse(github("v0.1.4"))!!
    assertEquals("0.1.4", release.version)
    assertEquals(listOf("Toques mais rápidos", "Calendário igual ao do desktop"), release.notes)
    assertEquals("https://github.com/EaeDave/suzu/releases/download/v0.1.4/suzu.apk", release.url)
    // No APK attached: the release page.
    assertEquals("https://github.com/EaeDave/suzu/releases/tag/v0.1.4", Updates.parse(github("v0.1.4", apk = false))!!.url)
  }

  @Test
  fun anAnswerThatIsNotAReleaseIsNoRelease() {
    assertNull(Updates.parse("<html>rate limited</html>"))
    assertNull(Updates.parse("""{"message":"Not Found"}"""))
    assertNull(Updates.parse(github("nightly")))
    assertNull(Updates.parse("""{"tag_name":"v0.1.4","assets":[1],"html_url":"https://github.com/EaeDave/suzu"}"""))
    assertNull(Updates.parse(github("v0.1.4").replace("https://github.com/", "https://evil.example/")))
    // Out of Suzu's own releases, by the way back: the browser would follow it.
    assertNull(Updates.parse(github("v0.1.4").replace("/suzu/releases/", "/suzu/../../evil/app/releases/")))
    assertNull(Updates.parse(github("v0.1.4").replace("/suzu/releases/", "/suzu/%2e%2E/%2e%2e/evil/app/releases/")))
  }

  @Test
  fun comparesVersionsByTheirNumbers() {
    assertTrue(Updates.isNewer("0.1.9", "0.1.10"))
    assertTrue(Updates.isNewer("0.1.2", "0.2"))
    assertFalse(Updates.isNewer("0.1.3", "0.1.3"))
    assertFalse(Updates.isNewer("0.1.3", "0.1.2"))
    assertFalse(Updates.isNewer("0.1.3", "0.1.3-rc"))
    assertFalse(Updates.isNewer("dev", "0.1.4"))
  }

  @Test
  fun offersANewerReleaseUntilItIsSkipped() {
    answer = github("v99.0.0")
    assertEquals("99.0.0", pending()?.version)
    io { Updates.skip(context, "99.0.0") }
    assertNull(pending())
    // A newer one than the skipped is offered again.
    answer = github("v99.0.1")
    assertEquals("99.0.1", pending()?.version)
  }

  // Opening the app says what it found, not only when there is an update.
  @Test
  fun aCheckSaysWhetherGitHubAnswered() {
    server.stop(0)
    io { Updates.check(context, url) }.let {
      assertFalse(it.answered)
      assertNull(it.newer)
    }
    serve()
    answer = github("v0.0.1")
    io { Updates.check(context, url) }.let {
      assertTrue(it.answered)
      assertNull(it.newer)
    }
    answer = github("v99.0.0")
    assertEquals("99.0.0", io { Updates.check(context, url) }.newer?.version)
    // A skipped one is still there for the button; offline, the last one known counts.
    io { Updates.skip(context, "99.0.0") }
    server.stop(0)
    io { Updates.check(context, url) }.let {
      assertFalse(it.answered)
      assertEquals("99.0.0", it.newer?.version)
      assertNull(io { Updates.offer(context, it) })
    }
  }

  @Test
  fun theServersReleaseNotifiesOncePerVersion() {
    val notices = context.getSystemService(android.app.NotificationManager::class.java)
    fun titles() = notices.activeNotifications.map { it.notification.extras.getString("android.title") }
    fun announce(json: String) = io { Updates.announce(context, json) }

    announce("not json")
    announce(github("v0.0.1"))
    announce(github("v99.0.0").replace("https://github.com/EaeDave/suzu/", "https://github.com/someone/else/"))
    assertEquals(emptyList<String>(), titles())

    // Notifications off: nothing shown, and told once they are on.
    org.robolectric.Shadows.shadowOf(notices).setNotificationsEnabled(false)
    announce(github("v99.0.0"))
    org.robolectric.Shadows.shadowOf(notices).setNotificationsEnabled(true)
    assertEquals(emptyList<String>(), titles())
    announce(github("v99.0.0"))
    assertEquals(listOf("Suzu 99.0.0 is out"), titles())

    // Seen in the open app: its notice goes and does not come back.
    io { Updates.shownInApp(context, Updates.parse(github("v99.0.0"))) }
    announce(github("v99.0.0"))
    assertEquals("the same version is told once", emptyList<String>(), titles())
    io { Updates.skip(context, "99.0.1") }
    announce(github("v99.0.1"))
    assertEquals("a skipped version stays quiet", emptyList<String>(), titles())
    announce(github("v99.0.2"))
    assertEquals(listOf("Suzu 99.0.2 is out"), titles())
  }

  // Opening the app asks GitHub and syncs at once; the server looks at GitHub only every 10 minutes.
  @Test
  fun aServerThatIsBehindDoesNotReplaceTheNewestRelease() {
    answer = github("v99.0.1")
    assertEquals("99.0.1", io { Updates.check(context, url) }.newer?.version)
    io { Updates.announce(context, github("v99.0.0")) }
    assertEquals("99.0.1", io { Updates.known(context) }?.version)
    assertEquals(0, context.getSystemService(android.app.NotificationManager::class.java).activeNotifications.size)
    // Once it catches up it counts again.
    io { Updates.announce(context, github("v99.0.2")) }
    assertEquals("99.0.2", io { Updates.known(context) }?.version)
  }

  @Test
  fun aBlockedChannelLeavesTheVersionToBeTold() {
    val notices = context.getSystemService(android.app.NotificationManager::class.java)
    notices.createNotificationChannel(android.app.NotificationChannel("updates", "x", android.app.NotificationManager.IMPORTANCE_NONE))
    io { Updates.announce(context, github("v99.0.0")) }
    assertEquals(0, notices.activeNotifications.size)
    // The user unblocks it in Android's settings.
    notices.getNotificationChannel("updates").importance = android.app.NotificationManager.IMPORTANCE_DEFAULT
    io { Updates.announce(context, github("v99.0.0")) }
    assertEquals(1, notices.activeNotifications.size)
  }

  @Test
  fun noReleaseNewerThanTheInstalledIsNoOffer() {
    answer = github("v0.0.1")
    assertNull(pending())
  }

  @Test
  fun offlineOrABrokenAnswerIsNoOffer() {
    answer = "not json"
    assertNull(pending())
    server.stop(0)
    assertNull(pending())
  }
}
