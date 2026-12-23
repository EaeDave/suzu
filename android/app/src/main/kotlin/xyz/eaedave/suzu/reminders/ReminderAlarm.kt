package xyz.eaedave.suzu.reminders

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.media.AudioAttributes
import android.util.Log
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import androidx.room.InvalidationTracker
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.Habit
import xyz.eaedave.suzu.data.Icons
import xyz.eaedave.suzu.data.StoreError
import xyz.eaedave.suzu.settings.SettingsActivity
import xyz.eaedave.suzu.sync.TAG
import xyz.eaedave.suzu.ui.Sounds
import xyz.eaedave.suzu.ui.SuzuColors
import xyz.eaedave.suzu.widget.Bitmaps
import xyz.eaedave.suzu.widget.EditContract
import xyz.eaedave.suzu.widget.SuzuWidget

/**
 * The phone's reminder clock (reminders/ReminderClock.qml): sends what fell
 * due, drops notices whose task or habit is settled, and sets one alarm clock
 * for the soonest reminder left. setAlarmClock, as Doze lets other exact
 * alarms ring only once every 9 minutes per app; it shows the alarm icon in
 * the status bar while one is set.
 */
object ReminderAlarm {
  // Android keeps a channel's sound once made: the chime came with a new channel, the old one goes.
  private const val CHANNEL = "reminders-sound"
  private const val STARRED_CHANNEL = "reminders-starred"
  private const val OLD_CHANNEL = "reminders"
  private const val ID = 1
  private const val TASK = "task:"
  private const val HABIT = "habit:"
  private const val MISSED = "missed"
  private const val GROUP = "reminders"
  private const val EXTRA_ID = "xyz.eaedave.suzu.reminders.ID"
  private const val EXTRA_DAY = "xyz.eaedave.suzu.reminders.DAY"
  private const val EXTRA_TIME = "xyz.eaedave.suzu.reminders.TIME"
  private val WATCHED = arrayOf("tasks", "habits", "habit_times", "habit_logs", "bell_seen")
  private val DATE get() = Locale.getDefault().let { DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(it, "EEEMMMd"), it) }
  private val lock = Any()
  // Room tells of writes on its own thread; the check writes too, so it runs on this one.
  private val worker = Executors.newSingleThreadExecutor()

  /** At process start: every write and sync of tasks or habits runs a check, and one runs now. */
  fun start(context: Context) {
    val app = context.applicationContext
    Db.get(app).room.invalidationTracker.addObserver(object : InvalidationTracker.Observer(WATCHED) {
      override fun onInvalidated(tables: Set<String>) {
        worker.execute { update(app) }
      }
    })
    worker.execute { update(app) }
  }

  /** Sends what is due, clears settled notices and sets the alarm for the next reminder. Blocking. */
  fun update(context: Context) = synchronized(lock) {
    val app = context.applicationContext
    val db = Db.get(app)
    val now = System.currentTimeMillis()
    val check = Reminders.check(db, now)
    val notices = app.getSystemService(NotificationManager::class.java)
    notices.createNotificationChannels(listOf(channel(app), starredChannel(app)))
    notices.deleteNotificationChannel(OLD_CHANNEL)
    val rings = check.tasks.isNotEmpty() || check.habits.isNotEmpty()
    // The group's summary before what goes in it.
    group(app, notices, sweep(db, notices) || rings)
    if (check.missed) notices.notify(MISSED, ID, missed(app, check))
    else check.tasks.forEach {
      // Android lights the whole screen up for a notice that comes, not for one that changes: the task's earlier one goes first.
      if (it.starred) notices.cancel(TASK + it.task.id, ID)
      notices.notify(TASK + it.task.id, ID, task(app, db, it, now))
    }
    check.habits.forEach { notices.notify(HABIT + it.habit.id, ID, habit(app, it.habit, check.day, it.latest + progress(app, it.habit, " · "), true)) }
    val starred = !check.missed && check.tasks.any { it.starred }
    if (rings) Bell.ring(app, if (starred) STARRED_CHANNEL else CHANNEL, starred) else Bell.settle(db)
    schedule(app, Reminders.next(db, now))
  }

  /**
   * Android 16 bundles an app's loose notices as soon as there are two, and
   * mutes the ones that come after: no sound, no showing at the top. A bundle of
   * the app's own, with its summary, leaves each of them as loud as the first.
   * `any`: it has something in it.
   */
  private fun group(context: Context, notices: NotificationManager, any: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA || any == notices.activeNotifications.any { it.tag == GROUP }) return
    if (!any) return notices.cancel(GROUP, ID)
    notices.notify(
      GROUP, ID,
      NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_mark).setColor(SuzuColors.accent.toArgb())
        .setGroup(GROUP).setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).build(),
    )
  }

  /** A starred task's own time: its own sound, and the whole screen of a locked phone. */
  private val DueTask.starred get() = task.important && fireAt == at

  /** The Done button: the task closes and its notice goes. */
  fun done(context: Context, id: String) {
    try {
      Db.get(context).tasks.setDone(id, true)
      Sounds.play(context, Sounds.COMPLETE)
    } catch (_: StoreError) {
      // Deleted meanwhile: only the notice is left to clear.
    }
    context.getSystemService(NotificationManager::class.java).cancel(TASK + id, ID)
  }

  /**
   * The habit's button: one step on the notice's day (one tapped after
   * midnight counts for its own day). The notice shows the new progress and
   * leaves on its own; it goes once the goal is met. A stale button (met
   * meanwhile, or not on that day) adds nothing.
   */
  fun step(context: Context, id: String, day: String) {
    val db = Db.get(context)
    val notices = context.getSystemService(NotificationManager::class.java)
    val before = db.habits.forDay(day).firstOrNull { it.id == id }
    val after = if (before != null && !before.done) db.habits.step(id, day) else null
    // The panel's + sound: the tap is yours, so it plays like the panel's.
    if (after != null) Sounds.play(context, Sounds.COMPLETE)
    if (after == null || after.done) notices.cancel(HABIT + id, ID)
    else notices.notify(HABIT + id, ID, habit(context, after, day, progress(context, after, ""), false))
  }

  // A task done, deleted or moved to another day (a repeating one checked
  // elsewhere) or time, or a habit met: on this phone or through a sync. True when one is left.
  private fun sweep(db: Db, notices: NotificationManager): Boolean {
    var left = false
    for (shown in notices.activeNotifications) {
      val tag = shown.tag ?: continue
      val day = shown.notification.extras.getString(EXTRA_DAY)
      val settled = when {
        tag.startsWith(TASK) -> try {
          val time = shown.notification.extras.getString(EXTRA_TIME)
          // A notice from before 0.1.12 does not say its time.
          db.tasks.find(tag.removePrefix(TASK)).let { it.done || it.day != day || (time != null && it.time != time) }
        } catch (_: StoreError) {
          true
        }
        tag.startsWith(HABIT) && day != null -> db.habits.forDay(day).firstOrNull { it.id == tag.removePrefix(HABIT) }?.done != false
        else -> false
      }
      if (settled) notices.cancel(tag, shown.id) else if (shown.notification.group == GROUP && tag != GROUP) left = true
    }
    return left
  }

  private fun schedule(context: Context, next: Next?) {
    val alarms = context.getSystemService(AlarmManager::class.java)
    val fire = PendingIntent.getBroadcast(
      context, 0, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.FIRE),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    if (next == null) {
      alarms.cancel(fire)
      Log.i(TAG, "reminders: none left")
      return
    }
    Log.i(TAG, "reminders: next at ${Instant.ofEpochMilli(next.at)}")
    // USE_EXACT_ALARM grants this from Android 13; on 12 it can be taken away, and the reminder comes late instead.
    if (!alarms.canScheduleExactAlarms()) return alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.at, fire)
    val show = if (next.taskId != null) EditContract.editTask(context, next.taskId) else Intent(context, SettingsActivity::class.java)
    val showPending = PendingIntent.getActivity(
      context, 0, show.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    alarms.setAlarmClock(AlarmManager.AlarmClockInfo(next.at, showPending), fire)
  }

  /** The panel's chime (sounds/reminder.wav); Do Not Disturb and the phone's notification volume apply. */
  private fun channel(context: Context) =
    NotificationChannel(CHANNEL, context.getString(R.string.reminders_channel), NotificationManager.IMPORTANCE_HIGH).apply { sound(context, "reminder") }

  /** A starred task's bigger bell (sounds/important.wav), the phone shaking with each of its strikes. */
  private fun starredChannel(context: Context) =
    NotificationChannel(STARRED_CHANNEL, context.getString(R.string.starred_channel), NotificationManager.IMPORTANCE_HIGH).apply {
      sound(context, "important")
      vibrationPattern = longArrayOf(0, 90, 593, 80, 572, 60)
    }

  private fun NotificationChannel.sound(context: Context, name: String) = setSound(
    // By name: a channel keeps its sound for good, and resource numbers change between builds.
    "android.resource://${context.packageName}/raw/$name".toUri(),
    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
  )

  /**
   * A notice led by the task's or habit's icon, as the panel's are; the bell
   * when it has none. One that rings on a locked phone, or where the bell may
   * not come down over the apps, has it swinging inside (layout/notice_bell.xml).
   */
  private fun base(context: Context, title: String, text: String, icon: String = "", rings: Boolean = true) = NotificationCompat.Builder(context, CHANNEL)
    .apply {
      if (Icons.has(icon)) {
        val glyph = Icons.glyph(icon)
        val px = { dp: Int -> (dp * context.resources.displayMetrics.density).toInt() }
        setSmallIcon(IconCompat.createWithBitmap(Bitmaps.glyph(context, glyph, px(24), 255)))
        setLargeIcon(Bitmaps.badge(context, glyph, px(48), SuzuColors.background.toArgb(), SuzuColors.foreground.toArgb()))
      } else {
        setSmallIcon(R.drawable.ic_mark)
      }
    }
    .setColor(SuzuColors.accent.toArgb())
    .setContentTitle(title)
    .setContentText(text)
    .apply {
      if (!rings || (Bell.canComeDown(context) && !Bell.locked(context))) return@apply
      val views = RemoteViews(context.packageName, R.layout.notice_bell).apply {
        setTextViewText(R.id.title, title)
        setTextViewText(R.id.text, text)
      }
      setLargeIcon(null as Bitmap?)
      setStyle(NotificationCompat.DecoratedCustomViewStyle()).setCustomContentView(views).setCustomBigContentView(views)
    }
    .setGroup(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) GROUP else null)
    // Swiped away is seen; a tap opens the task, which is too.
    .setDeleteIntent(broadcast(context, ReminderReceiver.SEEN, "suzu://seen", ""))
    .setCategory(NotificationCompat.CATEGORY_REMINDER)
    .setPriority(NotificationCompat.PRIORITY_HIGH)

  // Each notice's intents carry its own address, so one never overwrites another's extras.
  private fun broadcast(context: Context, action: String, uri: String, id: String, day: String? = null) = PendingIntent.getBroadcast(
    context, 0,
    Intent(context, ReminderReceiver::class.java).setAction(action).setData(uri.toUri()).putExtra(EXTRA_ID, id).putExtra(EXTRA_DAY, day),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
  )

  /** "Today 18:00 · in 10 min · Rotina": the task's day and time, how soon, and its list. */
  private fun task(context: Context, db: Db, due: DueTask, now: Long): Notification {
    val task = due.task
    val today = LocalDate.parse(Reminders.dayOf(now))
    val day = LocalDate.parse(task.day)
    val dayWord = when (day) {
      today -> context.getString(R.string.widget_today)
      today.plusDays(1) -> context.getString(R.string.remind_tomorrow_day)
      else -> DATE.format(day)
    }
    val soon = when (val rel = Reminders.relative(due.at, now)) {
      is Relative.In -> context.getString(R.string.remind_in, rel.minutes)
      Relative.InHour -> context.getString(R.string.remind_in_hour)
      else -> null
    }
    val listId = runCatching { db.tasks.find(task.id).listId }.getOrNull()
    val list = listId?.let { id -> db.lists.lists().firstOrNull { it.id == id }?.name }
    val open = PendingIntent.getActivity(
      context, 0, EditContract.editTask(context, task.id).setData("suzu://task/${task.id}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return base(context, task.title, listOfNotNull("$dayWord ${task.time}", soon, list).joinToString(" · "), task.icon)
      .setContentIntent(open)
      .setAutoCancel(true)
      .addExtras(Bundle().apply {
        putString(EXTRA_DAY, task.day)
        putString(EXTRA_TIME, task.time)
      })
      .addAction(0, context.getString(R.string.remind_done), broadcast(context, ReminderReceiver.DONE, "suzu://task/${task.id}", task.id))
      .apply {
        if (!due.starred) return@apply
        setChannelId(STARRED_CHANNEL)
        // Only then: in use, a notice with a full screen would not leave the top by itself.
        if (Bell.locked(context)) setFullScreenIntent(BellActivity.open(context), true)
      }
      .build()
  }

  /** "N missed reminders" listing each by time, for what fell due while the phone was off. */
  private fun missed(context: Context, check: Check): Notification {
    val lines = check.tasks.map { "${it.task.time}  ${it.task.title}" }
    val style = NotificationCompat.InboxStyle()
    lines.forEach { style.addLine(it) }
    return base(context, context.resources.getQuantityString(R.plurals.remind_missed, check.tasks.size, check.tasks.size), lines.joinToString(", "), rings = false)
      .setStyle(style)
      .setAutoCancel(true)
      .build()
  }

  private fun amount(value: Double) = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

  /** "5/12 copos"; a "once" habit says Done or nothing. Led by `sep` when not empty. */
  private fun progress(context: Context, habit: Habit, sep: String): String {
    val text = if (habit.mode == "once") (if (habit.done) context.getString(R.string.remind_done) else "")
    else amount(habit.amount) + "/" + amount(habit.goal) + (if (habit.unit != "") " ${habit.unit}" else "")
    return if (text == "") "" else sep + text
  }

  /**
   * A habit's notice with a button for one step. A reminder stays until the
   * habit is registered (ongoing); the update after a step is quiet and
   * leaves on its own.
   */
  private fun habit(context: Context, habit: Habit, day: String, body: String, reminder: Boolean): Notification {
    val label = if (habit.mode == "once") context.getString(R.string.remind_done)
    else "+" + amount(habit.step) + (if (habit.unit != "") " ${habit.unit}" else "")
    return base(context, habit.title, body, habit.icon, reminder)
      .setOngoing(reminder)
      .setSilent(!reminder)
      .addExtras(Bundle().apply { putString(EXTRA_DAY, day) })
      .addAction(0, label, broadcast(context, ReminderReceiver.STEP, "suzu://habit/${habit.id}/$day", habit.id, day))
      .build()
  }

  internal fun idOf(intent: Intent) = intent.getStringExtra(EXTRA_ID)

  internal fun dayOf(intent: Intent) = intent.getStringExtra(EXTRA_DAY)
}

/**
 * The alarm, the notices' buttons, and the moments the alarm must be set
 * again: boot (alarms do not survive it), a clock or time zone change, an app
 * update, and exact alarms allowed again. Not exported: only the system and
 * this app reach it.
 */
class ReminderReceiver : BroadcastReceiver() {
  companion object {
    const val FIRE = "xyz.eaedave.suzu.reminders.FIRE"
    const val DONE = "xyz.eaedave.suzu.reminders.DONE"
    const val STEP = "xyz.eaedave.suzu.reminders.STEP"
    const val SEEN = "xyz.eaedave.suzu.reminders.SEEN"
  }

  override fun onReceive(context: Context, intent: Intent) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val id = ReminderAlarm.idOf(intent)
        val day = ReminderAlarm.dayOf(intent)
        when (intent.action) {
          DONE -> if (id != null) ReminderAlarm.done(context, id)
          STEP -> if (id != null && day != null) ReminderAlarm.step(context, id, day)
          SEEN -> Bell.see(Db.get(context))
        }
        ReminderAlarm.update(context)
        // It rings with what just rang.
        SuzuWidget.refresh(context)
      } finally {
        pending.finish()
      }
    }
  }
}
