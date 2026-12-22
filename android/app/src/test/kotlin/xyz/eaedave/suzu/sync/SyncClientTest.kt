package xyz.eaedave.suzu.sync

import java.io.IOException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.HabitFields
import xyz.eaedave.suzu.data.HabitStore
import xyz.eaedave.suzu.data.StoreTest
import xyz.eaedave.suzu.data.Task

/** The sync rules that need no server: off, addresses, an unreachable server, another server. */
@RunWith(RobolectricTestRunner::class)
class SyncClientTest : StoreTest() {
  @Test
  fun withoutServer() {
    var requests = 0
    val client = SyncClient(db, { _, _, _, _ -> requests++; throw IOException("no network") })
    db.tasks.create("Pagar luz", "2026-12-20", now = "2026-12-17T10:00:00.000Z")
    expect(client.sync().status == SyncResult.OFF && requests == 0, "sync is off by default and sends nothing")
    expect(client.dirtyCount() == 1, "a new row is a change to send")

    expect(SyncClient.cleanUrl(" https://suzu.example.com/ ") == "https://suzu.example.com", "the address loses spaces and the trailing slash")
    expect(SyncClient.cleanUrl("suzu.example.com") == "", "an address without http(s) is refused")
    var refused = false
    try {
      client.connect("suzu.example.com", "x")
    } catch (_: IllegalArgumentException) {
      refused = true
    }
    expect(refused, "connect refuses an address without http(s)")

    client.connect("http://127.0.0.1:1/", "secret")
    expect(client.settings().url == "http://127.0.0.1:1" && client.settings().on, "connected, the address is kept clean")
    val result = client.sync()
    expect(result.status == "offline" && client.settings().error == "offline", "a server out of reach shows as offline: $result")
    expect(client.dirtyCount() == 1, "and the change is still to send")

    // Another server starts over: nothing here is known to be there yet.
    db.write { it.exec("INSERT INTO sync_state (tbl, id, updated_at) VALUES ('tasks', 'x', 'y')") }
    client.setRev(42)
    client.connect("http://127.0.0.1:2", "secret")
    expect(client.settings().rev == 0L && count("SELECT COUNT(*) FROM sync_state") == 0L, "another server starts from the beginning")
    client.connect("http://127.0.0.1:2", "other")
    expect(client.settings().token == "other", "the same server keeps its place and takes the new token")
  }

  @Test
  fun theAnswerBringsANewerRelease() {
    val asked = mutableListOf<String>()
    var release = ""","release":{"tag_name":"v9.9.9"}"""
    val client = SyncClient(db, { _, url, _, _ -> asked += url; Response(200, """{"rev":1,"more":false,"changes":[]$release}""") }, appVersion = "0.1.5")
    client.connect("http://127.0.0.1:1", "secret")
    val result = client.sync()
    expect(asked == listOf("http://127.0.0.1:1/sync?app=0.1.5"), "the app says its version: $asked")
    expect(result.ok && result.release?.get("tag_name") == JsonPrimitive("v9.9.9"), "the release comes with the sync: $result")
    for (other in listOf("", ""","release":7""")) {
      release = other
      expect(client.sync().let { it.ok && it.release == null }, "no release, or an odd one, is a normal sync")
    }
  }

  @Test
  fun aServerFromBeforeTheBell() {
    val bodies = mutableListOf<String>()
    // What v0.1.10 answers.
    var refusal = """{"error":"changes[1].table is \"bell_seen\", expected one of tasks, lists, habits, habit_logs, habit_times, custom_holidays"}"""
    val client = SyncClient(db, { _, _, _, body ->
      bodies += body!!
      if ("bell_seen" in body) Response(400, refusal) else Response(200, """{"rev":1,"more":false,"changes":[]}""")
    })
    client.connect("http://127.0.0.1:1", "secret")
    db.tasks.create("Pagar luz", "2026-12-20", now = "2026-12-18T10:00:00.000Z")
    db.write { it.exec("INSERT INTO bell_seen (id, at, updated_at) VALUES ('bell', '2026-12-18T15:00:00.000Z', '2026-12-18T15:00:00.000Z')") }
    expect(client.sync().ok && client.dirtyCount() == 0, "a refused bell does not stop the sync")
    expect(bodies.size == 2 && "Pagar luz" in bodies[1], "and what was sent with it goes: $bodies")
    // Refused over another row, the bell is still to be told.
    refusal = """{"error":"changes[0].tasks.title is missing, expected text"}"""
    db.write { it.exec("UPDATE bell_seen SET at = '2026-12-18T16:00:00.000Z', updated_at = '2026-12-18T16:00:00.000Z'") }
    expect(!client.sync().ok && client.dirtyCount() == 1, "any other refusal is an error, and marks nothing")
  }
}

/**
 * Two phones syncing through the real server, ported from tests/SyncTest.qml.in:
 * what one makes the other gets, edits and deletions travel, the most recent
 * change wins, an offline change goes up when the network is back.
 * android/test/run.sh starts the server and passes SUZU_TEST_URL/SUZU_TEST_TOKEN.
 */
@RunWith(RobolectricTestRunner::class)
class SyncServerTest : StoreTest() {
  private val url = System.getenv("SUZU_TEST_URL")
  private val token = System.getenv("SUZU_TEST_TOKEN") ?: ""

  private fun phone(): Pair<Db, SyncClient> {
    assumeTrue("needs the sync server: run android/test/run.sh", url != null)
    val other = Db.inMemory(androidx.test.core.app.ApplicationProvider.getApplicationContext())
    return other to SyncClient(other).also { it.connect(url!!, token) }
  }

  private fun Db.taskOrNull(id: String): Task? = try {
    tasks.find(id)
  } catch (_: IllegalArgumentException) {
    null
  }

  @Test
  fun twoPhones() {
    assumeTrue("needs the sync server: run android/test/run.sh", url != null)
    val a = SyncClient(db).also { it.connect(url!!, token) }
    val (dbB, b) = phone()

    val list = db.lists.create("Contas", null, "2026-12-17T10:00:00.000Z")
    val task = db.tasks.create("Pagar luz", "2026-12-20", true, null, "09:00", listOf(0), list, "home", "2026-12-17T10:00:00.000Z")
    val habit = db.habits.create(
      HabitFields("Água", "goal", HabitStore.ALL_DAYS, icon = "water", goal = 8.0, unit = "copos", step = 1.0, times = listOf("09:00", "15:00")),
      "2026-12-17", "2026-12-17T10:00:00.000Z",
    )
    db.habits.setAmount(habit, "2026-12-17", 3.0, "2026-12-17T11:00:00.000Z")
    expect(a.dirtyCount() == 6, "every new row is a change to send: " + a.dirtyCount())
    val sent = a.pending()
    expect(sent.size == 6 && sent.none { "notified_at" in it.row }, "it sends the six rows, without the reminder bookkeeping")
    expect(a.sync().ok, "the sync worked")
    expect(a.dirtyCount() == 0 && a.settings().lastAt != "", "nothing is left to send")

    expect(b.sync("2026-12-17T20:00:00.000Z").ok, "the other phone syncs")
    val got = dbB.tasks.find(task)
    expect(got.title == "Pagar luz" && got.important && got.listId == list && got.icon == "home" && got.reminders == listOf(0), "the other phone gets the task with its list: $got")
    expect(dbB.lists.lists().joinToString { it.name } == "Contas", "and the list")
    expect(dbB.habits.habit(habit)!!.times == listOf("09:00", "15:00") && dbB.habits.forDay("2026-12-17")[0].amount == 3.0, "and the habit with its times and log")
    expect(dbB.tasks.pendingReminders().first { it.id == task }.since == "2026-12-17T20:00:00.000Z", "a task from elsewhere counts its reminders from when it arrived")
    expect(b.dirtyCount() == 0, "what arrived is not sent back")

    // B edits and deletes; A gets both.
    dbB.tasks.update(task, title = "Pagar luz (dez)", now = "2026-12-17T12:00:00.000Z")
    dbB.lists.remove(list, "2026-12-17T12:00:00.000Z")
    b.sync()
    a.sync()
    expect(db.tasks.find(task).title == "Pagar luz (dez)" && db.tasks.find(task).listId == null, "an edit and a deleted list reach the first phone")
    expect(db.lists.lists().isEmpty(), "the deleted list is gone there too")

    // Both edit offline; the later edit wins, whoever syncs first.
    db.tasks.update(task, title = "Versão A", now = "2026-12-17T13:00:00.000Z")
    dbB.tasks.update(task, title = "Versão B", now = "2026-12-17T13:05:00.000Z")
    b.sync()
    a.sync()
    expect(db.tasks.find(task).title == "Versão B", "the older edit loses and takes the winner")
    expect(a.dirtyCount() == 0, "the loser has nothing left to send")
    db.tasks.update(task, title = "Versão A2", now = "2026-12-17T14:05:00.000Z")
    dbB.tasks.update(task, title = "Versão B2", now = "2026-12-17T14:00:00.000Z")
    a.sync()
    b.sync()
    expect(dbB.tasks.find(task).title == "Versão A2" && db.tasks.find(task).title == "Versão A2", "the later edit wins the other way round too")

    // A row from the server older than an edit made here meanwhile leaves the edit alone.
    dbB.tasks.update(task, title = "Editada agora", now = "2026-12-17T14:30:00.000Z")
    val stale = Change(
      "tasks",
      JsonObject(
        mapOf(
          "id" to JsonPrimitive(task), "title" to JsonPrimitive("Velha"), "day" to JsonPrimitive("2026-12-20"), "important" to JsonPrimitive(1),
          "done_at" to JsonNull, "time" to JsonPrimitive("09:00"), "repeat" to JsonNull, "created_at" to JsonPrimitive("2026-12-17T10:00:00.000Z"),
          "series_id" to JsonNull, "wont_do" to JsonPrimitive(0), "reminders" to JsonPrimitive("0"), "list_id" to JsonNull, "icon" to JsonPrimitive("home"),
          "updated_at" to JsonPrimitive("2026-12-17T14:10:00.000Z"), "deleted_at" to JsonNull,
        ),
      ),
    )
    expect(b.apply(listOf(stale)) == 0 && dbB.tasks.find(task).title == "Editada agora", "an older row from the server does not undo a newer edit here")
    expect(b.dirtyCount() == 1, "and the newer edit is still to send")

    // A deletion travels.
    db.tasks.remove(task, "2026-12-17T15:00:00.000Z")
    a.sync()
    b.sync()
    expect(dbB.taskOrNull(task) == null, "a deleted task leaves the other phone")

    // A server restored from an old backup answers with a cursor behind ours:
    // what it does not send back goes to it again.
    val lost = db.tasks.create("Perdida no servidor", "2026-12-22", now = "2026-12-17T16:00:00.000Z")
    db.write { it.exec("INSERT INTO sync_state (tbl, id, updated_at) VALUES ('tasks', ?, '2026-12-17T16:00:00.000Z')", lost) }
    expect(a.dirtyCount() == 0, "the row looks held by the server")
    a.setRev(999999)
    expect(a.sync().ok && a.dirtyCount() == 0 && a.settings().rev < 999999, "a cursor behind ours sends the lost row again")
    b.sync()
    expect(dbB.taskOrNull(lost) != null, "the other phone gets the row back")

    // A refused token.
    val (_, c) = phone()
    c.connect(url!!, "wrong-token")
    expect(c.sync().status == "token" && c.settings().error == "token", "a refused token shows as an error")
  }

  @Test
  fun customHolidaysTravel() {
    assumeTrue("needs the sync server: run android/test/run.sh", url != null)
    val a = SyncClient(db).also { it.connect(url!!, token) }
    val id = db.holidays.add("2026-08-15", "Folga da empresa", true, "2026-12-17T10:00:00.000Z")
    expect(a.pending().any { it.table == "custom_holidays" && it.row["yearly"] == JsonPrimitive(1) }, "a new holiday of one's own is a change to send")
    expect(a.sync().ok && a.dirtyCount() == 0, "it goes up")
    val (dbB, b) = phone()
    expect(b.sync().ok && dbB.holidays.list().any { it.id == id && it.name == "Folga da empresa" && it.yearly }, "and reaches the other phone")
    dbB.holidays.remove(id, "2026-12-17T11:00:00.000Z")
    b.sync()
    a.sync()
    expect(db.holidays.list().none { it.id == id }, "a deletion travels back")
  }

  @Test
  fun aSeenBellTravels() {
    assumeTrue("needs the sync server: run android/test/run.sh", url != null)
    val a = SyncClient(db).also { it.connect(url!!, token) }
    db.write { it.exec("INSERT INTO bell_seen (id, at, updated_at) VALUES ('bell', '2026-12-18T15:00:00.000Z', '2026-12-18T15:00:01.000Z')") }
    expect(a.sync().ok && a.dirtyCount() == 0, "a bell seen here goes up")
    val (dbB, b) = phone()
    expect(b.sync().ok && dbB.read { it.first("SELECT at FROM bell_seen WHERE id = 'bell'") }?.get("at") == "2026-12-18T15:00:00.000Z", "and is seen on the other phone")
  }

  @Test
  fun offlineChangeGoesUpWhenBack() {
    assumeTrue("needs the sync server: run android/test/run.sh", url != null)
    var offline = false
    val real = HttpTransport()
    val a = SyncClient(db, { method, address, key, body -> if (offline) throw IOException("airplane mode") else real.request(method, address, key, body) })
    a.connect(url!!, token)
    expect(a.sync().ok, "online first")

    offline = true
    val task = db.tasks.create("Feita sem rede", "2026-12-21")
    expect(a.sync().status == "offline" && a.dirtyCount() == 1, "offline, the change waits")
    offline = false
    expect(a.sync().ok && a.dirtyCount() == 0, "back online, it goes up")

    val (dbB, b) = phone()
    b.sync()
    expect(dbB.tasks.find(task).title == "Feita sem rede", "and reaches the other phone")
  }
}
