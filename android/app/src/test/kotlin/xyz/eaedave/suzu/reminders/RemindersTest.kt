package xyz.eaedave.suzu.reminders

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowSettings
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.HabitFields
import xyz.eaedave.suzu.data.StoreTest
import xyz.eaedave.suzu.data.TaskReminder
import xyz.eaedave.suzu.data.TaskStore
import xyz.eaedave.suzu.data.isoOf
import xyz.eaedave.suzu.data.wipe

/** Android lights the whole screen up for a notice that comes, not for one that changes: this keeps the tags of the latter. */
@Implements(NotificationManager::class)
class ShadowArrivals : ShadowNotificationManager() {
  companion object {
    val changed = mutableListOf<String?>()
  }

  @Implementation
  override fun notify(tag: String?, id: Int, notification: Notification) {
    if (activeNotifications.any { it.tag == tag }) changed += tag
    super.notify(tag, id, notification)
  }
}

/** tests/RemindersTest.qml.in, ported: the same clock ticks against the phone's stores. */
@RunWith(RobolectricTestRunner::class)
class RemindersTest : StoreTest() {
  // New York: 2027-03-14 starts daylight saving there.
  private val zone = ZoneId.of("America/New_York")
  private val everyDay = listOf(0, 1, 2, 3, 4, 5, 6)

  private fun at(day: String, time: String) = Reminders.taskAt(day, time, 0, zone)
  private fun iso(day: String, time: String) = isoOf(Instant.ofEpochMilli(at(day, time)))
  private fun tick(day: String, time: String) = Reminders.check(db, at(day, time), zone)
  private fun names(check: Check) = check.tasks.joinToString("|") { it.task.title }
  private fun rel(check: Check, day: String, time: String) = check.tasks.map { Reminders.relative(it.at, at(day, time), zone) }

  @Before
  @After
  fun cleanAppDb() = runBlocking(Dispatchers.IO) { Db.get(ApplicationProvider.getApplicationContext()).wipe() }

  @Test
  fun tasks() {
    val t = db.tasks
    val day = "2026-12-18"
    val made = iso(day, "08:00")
    t.create("Academia", day, time = "18:00", reminders = listOf(0, 10), now = made)
    t.create("Reunião", day, time = "18:00", reminders = listOf(0), now = made)
    val done = t.create("Remédio", day, time = "12:00", reminders = listOf(5), now = made)
    val gone = t.create("Excluída", day, time = "12:00", reminders = listOf(0), now = made)
    t.create("<b>x</b> & y", day, time = "09:00", reminders = listOf(0), now = made)
    t.create("-u", day, time = "09:30", reminders = listOf(0), now = made)
    t.create("Antes de existir", day, time = "07:00", reminders = listOf(0), now = made)

    // The phone comes back at 10:00: what came due while it was off is one notice, by time.
    var check = tick(day, "10:00")
    expect(check.missed && names(check) == "<b>x</b> & y|-u", "missed reminders become one notice, by time: ${names(check)} ${check.missed}")
    expect(tick(day, "10:00").tasks.isEmpty(), "a reminder is sent once")

    t.setDone(done, true, iso(day, "11:00"))
    t.remove(gone)
    expect(tick(day, "12:00").tasks.isEmpty(), "a done or deleted task does not warn")

    check = tick(day, "17:50")
    expect(names(check) == "Academia" && rel(check, day, "17:50") == listOf(Relative.In(10)), "10 min before: ${names(check)} ${rel(check, day, "17:50")}")
    check = tick(day, "18:00")
    expect(names(check) == "Academia|Reunião" && !check.missed, "two at the same time warn apart: ${names(check)} ${check.missed}")
    expect(rel(check, day, "18:00") == listOf(Relative.Now, Relative.Now), "at the time says now")
    expect(tick(day, "18:00").tasks.isEmpty(), "and once each")

    // Woken at 21:00 after its three reminders passed: one notice, no "in".
    t.create("Dormiu", day, time = "20:00", reminders = listOf(0, 5, 10), now = made)
    check = tick(day, "21:00")
    expect(names(check) == "Dormiu" && !check.missed && check.tasks[0].fireAt == at(day, "20:00"), "reminders passed in sleep warn once, with the latest")
    expect(rel(check, day, "21:00") == listOf(null), "a passed time has no relative word")

    t.create("Amanhã cedo", "2026-12-19", time = "22:00", reminders = listOf(1440), now = made)
    check = tick(day, "22:00")
    expect(names(check) == "Amanhã cedo" && rel(check, day, "22:00") == listOf(Relative.Tomorrow), "1 day before says tomorrow")

    // 1 day before is the same clock time the day before, even across daylight saving.
    t.create("Depois da troca", "2027-03-14", time = "09:00", reminders = listOf(1440), now = made)
    expect(tick("2027-03-13", "08:59").tasks.isEmpty(), "not before the day before at 09:00")
    check = tick("2027-03-13", "09:00")
    expect(names(check) == "Depois da troca" && rel(check, "2027-03-13", "09:00") == listOf(Relative.Tomorrow), "1 day before keeps the clock time across DST")

    // Editing the time: the new one warns, one already past and the old one stay quiet.
    val moved = t.create("Mudou de hora", day, time = "23:00", reminders = listOf(0), now = made)
    t.update(moved, time = "22:00", now = iso(day, "22:35"))
    expect(tick(day, "22:36").tasks.isEmpty(), "a time moved to one already past does not warn")
    t.update(moved, time = "23:30", now = iso(day, "22:40"))
    expect(tick(day, "23:00").tasks.isEmpty(), "the old time does not warn")
    expect(names(tick(day, "23:30")) == "Mudou de hora", "the new time warns")

    // An overdue task already warned that gains a repeat moves to a later day still past.
    val old = t.create("Atrasada", "2026-12-01", time = "09:00", reminders = listOf(0), now = iso("2026-11-30", "08:00"))
    t.update(old, title = "Atrasada", now = iso("2026-12-01", "08:00"))
    expect(tick("2026-12-01", "09:00").tasks.size == 1, "the overdue task warned on its day")
    t.update(old, repeat = "weekly:4", now = iso(day, "22:20"))
    expect(t.find(old).day == "2026-12-03", "gaining Thursdays moves it to the 3rd")
    expect(tick(day, "22:21").tasks.isEmpty(), "and the 3rd, already past, does not warn")

    val bills = db.lists.create("Contas a pagar")
    t.create("Pagar luz", day, time = "23:45", reminders = listOf(0), listId = bills, now = made)
    expect(names(tick(day, "23:45")) == "Pagar luz", "a task in a list warns")

    // An overdue daily task checked late moves to a day already past: quiet there.
    val daily = t.create("Água", "2026-12-16", repeat = "daily", time = "07:00", reminders = listOf(0), now = iso("2026-12-15", "08:00"))
    t.setDone(daily, true, iso(day, "22:30"))
    expect(tick(day, "22:31").tasks.isEmpty(), "a task moved to a past day does not warn for it")
  }

  @Test
  fun habits() {
    val h = db.habits
    val hday = "2026-12-21" // a Monday
    val water = h.create(HabitFields("Beber água", "goal", everyDay, icon = "water", goal = 3.0, unit = "copos", step = 1.0, times = listOf("10:30", "12:00", "13:30")), hday, iso(hday, "08:00"))
    h.create(HabitFields("Feito depois", "once", everyDay, times = listOf("09:00")), hday, iso(hday, "09:30"))
    h.create(HabitFields("Academia", "once", listOf(3), times = listOf("10:30")), hday, iso(hday, "08:00"))

    var check = tick(hday, "10:30")
    expect(check.habits.map { it.habit.id to it.latest } == listOf(water to "10:30"), "a habit warns at its time, not one made after it nor one off its weekday: ${check.habits}")
    expect(check.habits[0].habit.amount == 0.0 && check.day == hday, "with the day's progress")
    expect(tick(hday, "10:30").habits.isEmpty(), "a habit time warns once")
    check = tick(hday, "13:40")
    expect(check.habits.size == 1 && check.habits[0].latest == "13:30" && check.habits[0].times == listOf("12:00", "13:30"), "times passed in sleep warn once, with the latest: ${check.habits}")

    // Goal met before its time: quiet, and still handled after an undo.
    val read = h.create(HabitFields("Ler", "goal", everyDay, goal = 2.0, unit = "", step = 1.0, times = listOf("15:00")), hday, iso(hday, "08:00"))
    h.setAmount(read, hday, 2.0)
    expect(tick(hday, "15:00").habits.isEmpty(), "a habit with its goal met stays quiet")
    h.setAmount(read, hday, 0.0)
    expect(tick(hday, "15:01").habits.isEmpty(), "its time is handled even after an undo")
  }

  @Test
  fun next() {
    val day = "2026-12-21" // a Monday
    val made = iso(day, "08:00")
    expect(Reminders.next(db, at(day, "09:00"), zone) == null, "nothing to remind: no alarm")

    val late = db.tasks.create("Tarde", day, time = "20:00", reminders = listOf(0, 30), now = made)
    val early = db.tasks.create("Cedo", day, time = "12:00", reminders = listOf(10), now = made)
    expect(Reminders.next(db, at(day, "09:00"), zone) == Next(at(day, "11:50"), early), "the soonest reminder across tasks")
    db.tasks.setDone(early, true, iso(day, "10:00"))
    expect(Reminders.next(db, at(day, "10:00"), zone) == Next(at(day, "19:30"), late), "a done task leaves the alarm")

    // A habit on Wednesdays only: its next time is two days ahead; one sooner wins.
    db.habits.create(HabitFields("Academia", "once", listOf(3), times = listOf("07:00")), day, made)
    db.tasks.remove(late)
    expect(Reminders.next(db, at(day, "10:00"), zone) == Next(at("2026-12-23", "07:00"), null), "a habit's next weekday time")
    val water = db.habits.create(HabitFields("Água", "once", everyDay, times = listOf("09:00", "16:00")), day, made)
    expect(Reminders.next(db, at(day, "10:00"), zone) == Next(at(day, "09:00"), null), "a habit time passed but not sent is due now")
    db.habits.markNotified(water, day, listOf("09:00"))
    expect(Reminders.next(db, at(day, "10:00"), zone) == Next(at(day, "16:00"), null), "then its next time today")

    // Daylight saving: 1 day before stays at the clock time.
    db.tasks.create("Depois da troca", "2027-03-14", time = "09:00", reminders = listOf(1440), now = made)
    db.habits.remove(water)
    expect(Reminders.next(db, at("2027-03-13", "00:00"), zone)?.at == at("2027-03-13", "09:00"), "the alarm for 1 day before keeps the clock time")
  }

  /** The habit notice's button: one step, the notice shown until met, and a stale button adds nothing. */
  @Test
  fun step() = runBlocking(Dispatchers.IO) {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val shared = Db.get(context)
    val today = java.time.LocalDate.now().toString()
    val id = shared.habits.create(HabitFields("Passo", "goal", everyDay, goal = 2.0, unit = "x", step = 1.0), today)
    val notices = shadowOf(context.getSystemService(NotificationManager::class.java))
    fun shown() = notices.activeNotifications.firstOrNull { it.tag == "habit:$id" }
    fun amount() = shared.habits.forDay(today).first { it.id == id }.amount

    ReminderAlarm.step(context, id, today)
    expect(amount() == 1.0, "the button adds a step")
    expect(shown()?.notification?.extras?.getString("android.text") == "1/2 x", "the notice shows the new progress: ${shown()?.notification?.extras}")
    ReminderAlarm.step(context, id, today)
    expect(amount() == 2.0 && shown() == null, "at the goal the notice goes")
    ReminderAlarm.step(context, id, today)
    expect(amount() == 2.0, "a click after the goal adds nothing")
  }

  /** What each notice brings with it: its channel, the whole screen, the bell inside, and "seen". */
  @Test
  fun whatComesWithANotice() = runBlocking(Dispatchers.IO) {
    val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    val shared = Db.get(context)
    val notices = shadowOf(context.getSystemService(NotificationManager::class.java))
    val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
    val now = System.currentTimeMillis()
    val at = java.time.LocalDateTime.now()
    fun rings(title: String, star: Boolean, ahead: Boolean = false): android.app.Notification {
      val moment = at.plusMinutes(if (ahead) 5 else 0)
      val id = shared.tasks.create(
        title, moment.toLocalDate().toString(), star, time = "%02d:%02d".format(moment.hour, moment.minute),
        reminders = listOf(0, 5), now = isoOf(Instant.ofEpochMilli(now - 3_600_000)),
      )
      if (!ahead) shared.tasks.markNotified(id, isoOf(Instant.ofEpochMilli(now - 300_000)))
      ReminderAlarm.update(context)
      return notices.activeNotifications.first { it.tag == "task:$id" }.notification
    }

    keyguard.setKeyguardLocked(true)
    ShadowSettings.setCanDrawOverlays(true)
    val usual = rings("Comum", star = false)
    expect(usual.channelId == "reminders-sound" && usual.fullScreenIntent == null, "a usual task on a locked phone is a notice only: ${usual.channelId}")
    expect(usual.contentView != null, "with the bell in it, as none comes down over a locked phone")
    ShadowSettings.setCanDrawOverlays(false)
    val ahead = rings("Avisa antes", star = true, ahead = true)
    expect(ahead.channelId == "reminders-sound" && ahead.fullScreenIntent == null, "so is a starred one's warning ahead: ${ahead.channelId}")
    val starred = rings("Com estrela", star = true)
    expect(starred.channelId == "reminders-starred" && shadowOf(starred.fullScreenIntent).savedIntent.component?.className == BellActivity::class.java.name, "a starred one's own time lights the screen: ${starred.channelId}")
    keyguard.setKeyguardLocked(false)
    val inUse = rings("Com estrela, em uso", star = true)
    expect(inUse.channelId == "reminders-starred" && inUse.fullScreenIntent == null, "but not of a phone in use")
    expect(inUse.contentView != null, "where the bell may not come down, it is in the notice")
    ShadowSettings.setCanDrawOverlays(true)
    expect(rings("Com permissão", star = false).contentView == null, "where it may, the notice is as the others")

    val waiting = Bell.waiting(shared).tasks.map { it.title }
    expect(waiting == listOf("Comum", "Com estrela", "Com estrela, em uso", "Com permissão"), "what rang at its own time waits: $waiting")
    expect(shadowOf(inUse.deleteIntent).savedIntent.action == ReminderReceiver.SEEN, "swiping a notice away is seeing it")
    expect(Bell.see(shared) && Bell.waiting(shared).ids.isEmpty(), "seen, nothing waits")
    val stamp = shared.read { it.first("SELECT updated_at FROM bell_seen") }
    expect(!Bell.see(shared) && shared.read { it.first("SELECT updated_at FROM bell_seen") } == stamp, "and seeing again writes nothing to sync")
  }

  /** With an earlier notice of a starred task still in the list, its time lights the screen up all the same. */
  @Test
  @Config(shadows = [ShadowArrivals::class])
  fun aStarredTaskThatRingsAgain() = runBlocking(Dispatchers.IO) {
    val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    val shared = Db.get(context)
    val notices = shadowOf(context.getSystemService(NotificationManager::class.java))
    val at = java.time.LocalDateTime.now()
    val time = "%02d:%02d".format(at.hour, at.minute)
    val before = isoOf(Instant.now().minusSeconds(3600))
    val id = shared.tasks.create("Entregar o contrato", at.toLocalDate().toString(), true, time = time, reminders = listOf(0), now = before)
    fun shown() = notices.activeNotifications.count { it.tag == "task:$id" }
    ReminderAlarm.update(context)
    expect(shown() == 1, "it rang once, and nobody took the notice away")
    ShadowArrivals.changed.clear()
    shared.tasks.markNotified(id, before)
    ReminderAlarm.update(context)
    expect(shown() == 1 && ShadowArrivals.changed.isEmpty(), "ringing again it comes as a new notice: ${ShadowArrivals.changed}")
    shared.tasks.update(id, time = if (time == "12:00") "12:01" else "12:00")
    ReminderAlarm.update(context)
    expect(shown() == 0, "and given another time, the notice of the old one goes")
  }

  /** Android 16 mutes an app's notices from the second on, unless they are a group of its own with a summary. */
  @Test
  @Config(sdk = [36])
  fun noticesAreAGroupOfTheirOwn() = runBlocking(Dispatchers.IO) {
    val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    val shared = Db.get(context)
    val notices = shadowOf(context.getSystemService(NotificationManager::class.java))
    fun shown() = notices.activeNotifications.filter { it.notification.group == "reminders" }
    fun summaries() = shown().count { it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0 }
    val at = java.time.LocalDateTime.now()
    val ids = listOf("Um", "Dois").map { title ->
      shared.tasks.create(
        title, at.toLocalDate().toString(), time = "%02d:%02d".format(at.hour, at.minute), reminders = listOf(0),
        now = isoOf(Instant.now().minusSeconds(3600)),
      ).also { ReminderAlarm.update(context) }
    }
    expect(ids.all { id -> shown().any { it.tag == "task:$id" } } && summaries() == 1, "both in the group, with its one summary: ${shown().map { it.tag }}")
    fun alerts(tag: String) = shown().first { it.tag == tag }.notification.groupAlertBehavior
    expect(alerts("task:${ids[1]}") != android.app.Notification.GROUP_ALERT_SUMMARY && alerts("reminders") == android.app.Notification.GROUP_ALERT_CHILDREN, "and each rings by itself, never the summary")
    ReminderAlarm.done(context, ids[0])
    ReminderAlarm.update(context)
    expect(shown().map { it.tag }.toSet() == setOf("task:${ids[1]}", "reminders"), "one done, the other stays with it: ${shown().map { it.tag }}")
    // Done on the computer: a sync brings it, no button here.
    shared.tasks.setDone(ids[1], true)
    ReminderAlarm.update(context)
    expect(shown().isEmpty(), "with the last one gone nothing is left: ${shown().map { it.tag }}")
  }

  @Test
  fun malformedSyncedRowsNeverFire() {
    val since = iso("2026-12-18", "08:00")
    val now = at("2026-12-18", "23:00")
    val bad = listOf(
      TaskReminder("a", "hora", "2026-12-18", "9:00", listOf(0), "", since),
      TaskReminder("b", "dia", "18/12/2026", "09:00", listOf(0), "", since),
    )
    expect(Reminders.due(bad, now, zone).isEmpty(), "a bad day or time is skipped")
    expect(TaskStore.remindersOf("5,x,10") == listOf(5, 10), "an unparsable offset is ignored: ${TaskStore.remindersOf("5,x,10")}")
    db.write { it.exec("INSERT INTO tasks (id, title, day, time, reminders, created_at, updated_at) VALUES ('t1', 'x', '2026-12-18', '9:00', '0,x', ?, ?)", since, since) }
    expect(Reminders.next(db, now, zone) == null, "next skips it too")
  }
}
