package xyz.eaedave.suzu.update

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.data.Db

// The APK reaches Android whole: a download goes on from where it stopped and
// starts over when it cannot. Whatever goes wrong ends in a message or back in
// the offer, never in a sheet that waits forever.
@RunWith(RobolectricTestRunner::class)
class InstallerTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val apk = ByteArray(300_000) { (it * 31).toByte() }
  private val file = context.cacheDir.resolve("update/99.0.0.apk")
  private val part = context.cacheDir.resolve("update/99.0.0.apk.part")

  private lateinit var server: HttpServer
  /** The Range of each request. */
  private val asked = Collections.synchronizedList(mutableListOf<String?>())
  /** Bytes sent before the connection drops, one per request; whole once they are over. */
  private val cuts = ArrayDeque<Int>()
  private var knowsRanges = true
  /** Once set and the cuts are over, calls are taken and get no answer until it is released, then drop. */
  private var silence: CountDownLatch? = null
  private var whenAsked = {}

  @Before
  fun serve() {
    Installer.fail(0)
    Installer.forgetFailure()
    server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.executor = Executors.newCachedThreadPool()
    server.createContext("/suzu.apk") { exchange ->
      val range = exchange.requestHeaders.getFirst("Range")
      asked += range
      whenAsked()
      val from = if (knowsRanges && range != null) range.removePrefix("bytes=").removeSuffix("-").toInt() else 0
      val cut = cuts.removeFirstOrNull()
      if (cut == null && silence != null) {
        silence?.await()
      } else if (from >= apk.size) {
        exchange.sendResponseHeaders(416, -1)
      } else {
        exchange.sendResponseHeaders(if (from > 0) 206 else 200, (apk.size - from).toLong())
        exchange.responseBody.write(apk, from, cut ?: (apk.size - from))
        exchange.responseBody.flush()
      }
      exchange.close()
    }
    server.start()
    known("99.0.0")
  }

  @After
  fun stop() {
    silence?.countDown()
    server.stop(0)
  }

  // As Updates keeps the release it heard of; parse() would refuse this address, which is not GitHub's.
  private fun known(version: String) = io {
    val url = "http://127.0.0.1:${server.address.port}/suzu.apk"
    Db.get(context).lists.setPref(
      "update.checked",
      JsonObject(mapOf("version" to JsonPrimitive(version), "url" to JsonPrimitive(url), "notes" to JsonArray(emptyList()))),
    )
  }

  private fun <T> io(block: suspend () -> T): T = runBlocking(Dispatchers.IO) { block() }

  private fun run() = io { Installer.run(context, 1) }

  private fun half(bytes: ByteArray) {
    part.parentFile!!.mkdirs()
    part.writeBytes(bytes)
  }

  @Test
  fun aDownloadThatDropsGoesOnFromWhereItStopped() {
    cuts += listOf(1000, 50_000)
    run()
    assertEquals(listOf(null, "bytes=1000-", "bytes=51000-"), asked)
    assertArrayEquals(apk, file.readBytes())
    // Handed to Android as an update of this app and of no other.
    assertEquals(Step.Installing, Installer.step.value)
    assertEquals(listOf(context.packageName), context.packageManager.packageInstaller.allSessions.map { it.appPackageName })
  }

  @Test
  fun whatAnEarlierTryLeftIsNotAskedAgain() {
    half(apk.copyOf(200_000))
    run()
    assertEquals(listOf<String?>("bytes=200000-"), asked)
    assertArrayEquals(apk, file.readBytes())
    // Whole and waiting (the person said no to Android): no request at all.
    run()
    assertEquals(1, asked.size)
  }

  @Test
  fun aHalfThatDoesNotFitStartsOver() {
    // The server sends it whole all the same.
    knowsRanges = false
    half(ByteArray(1000))
    run()
    assertArrayEquals(apk, file.readBytes())
    // Longer than the file: it is another one's.
    file.delete()
    knowsRanges = true
    half(ByteArray(apk.size + 1))
    run()
    assertArrayEquals(apk, file.readBytes())
    assertEquals(null, asked.last())
  }

  @Test
  fun withNoConnectionItSaysSoAndKeepsWhatCame() {
    cuts += listOf(1000, 0, 0)
    run()
    assertEquals(Step.Failed(R.string.update_offline), Installer.step.value)
    assertEquals(1000, part.length())
    assertFalse(file.exists())
    // Closing the sheet over the error leaves the release on offer.
    Installer.forgetFailure()
    assertEquals(Step.Offered, Installer.step.value)
  }

  // On the last try, with the network gone: giving up is no failure to show.
  @Test
  fun canceledItIsOfferedAgainWithNoError() = runBlocking {
    val answer = CountDownLatch(1)
    silence = answer
    cuts += listOf(1000, 0)
    val job = launch(Dispatchers.IO) { Installer.run(context, 1) }
    withTimeout(5000) { while (asked.size < 3) delay(5) }
    job.cancel()
    answer.countDown()
    withTimeout(5000) { job.join() }
    assertEquals(Step.Offered, Installer.step.value)
    assertEquals(1000, part.length())
  }

  // The sheet is back in the offer before the job hears of it, with the last bytes on their way.
  @Test
  fun canceledWithTheLastBytesNothingIsInstalled() {
    whenAsked = {
      Installer.fail(0)
      Installer.forgetFailure()
    }
    run()
    assertEquals(Step.Offered, Installer.step.value)
    assertEquals(0, context.packageManager.packageInstaller.allSessions.size)
  }

  @Test
  fun anotherVersionsLeftoversMakeRoom() {
    half(ByteArray(10))
    val old = listOf("98.0.0.apk", "98.0.0.apk.part").map { part.resolveSibling(it).apply { writeBytes(ByteArray(10)) } }
    whenAsked = { assertEquals(listOf(part.name), part.parentFile!!.list()!!.toList()) }
    run()
    assertTrue(old.none { it.exists() })
    assertEquals(listOf<String?>("bytes=10-"), asked)
  }

  // Android ends the app to replace it, so the job comes back in the new version;
  // or GitHub took the release back after the tap, with the sheet already waiting.
  @Test
  fun withNothingNewerThereIsNothingToDo() {
    known(io { Updates.installed(context)!! })
    Installer.fail(R.string.update_offline)
    run()
    assertEquals(emptyList<String?>(), asked)
    assertEquals(Step.Offered, Installer.step.value)
  }

  @Test
  fun androidsAnswerDecidesWhatTheSheetShows() {
    fun answer(status: Int, message: String = "", question: Intent? = null): Step {
      half(ByteArray(10))
      Installer.answered(
        context,
        Intent().putExtra(PackageInstaller.EXTRA_STATUS, status).putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, message).putExtra(Intent.EXTRA_INTENT, question),
      )
      return Installer.step.value
    }

    val question = Intent("confirm")
    assertEquals(Step.Confirming(question), answer(PackageInstaller.STATUS_PENDING_USER_ACTION, question = question))
    // The person said no; Play Protect did: Android answers both as aborted.
    assertEquals(Step.Offered, answer(PackageInstaller.STATUS_FAILURE_ABORTED, "INSTALL_FAILED_ABORTED: User rejected permissions"))
    assertEquals(Step.Failed(R.string.update_blocked), answer(PackageInstaller.STATUS_FAILURE_ABORTED, "INSTALL_FAILED_VERIFICATION_FAILURE: Install not allowed"))
    assertEquals(Step.Failed(R.string.update_blocked), answer(PackageInstaller.STATUS_FAILURE_BLOCKED))
    assertEquals(Step.Failed(R.string.update_no_space), answer(PackageInstaller.STATUS_FAILURE_STORAGE))
    assertTrue("what came is still good", part.exists())
    // Broken, or signed by somebody else: the next try must not go on from it.
    for (status in listOf(PackageInstaller.STATUS_FAILURE_INVALID, PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE)) {
      assertEquals(Step.Failed(R.string.update_failed), answer(status))
      assertFalse(part.exists())
    }
  }

  @Test
  fun theNewVersionSaysItIsThereOnce() {
    val notices = context.getSystemService(NotificationManager::class.java)
    fun titles() = notices.activeNotifications.map { it.notification.extras.getString("android.title") }
    val version = Updates.installed(context)!!

    // Installed by hand: Android's installer already said so.
    Installer.replaced(context)
    assertEquals(emptyList<String>(), titles())

    half(ByteArray(10))
    val mine = context.cacheDir.resolve("update/$version.apk").apply { writeBytes(apk) }
    Installer.replaced(context)
    assertEquals(listOf("Suzu $version installed"), titles())
    assertFalse("28 MB left behind", mine.exists() || part.exists())
    notices.cancelAll()
    Installer.replaced(context)
    assertEquals(emptyList<String>(), titles())
  }

  @Test
  fun aVersionCannotNameAFileOutsideTheFolder() {
    known("99.0.0-/../../../databases/suzu")
    run()
    assertArrayEquals(apk, file.readBytes())
  }
}
