package xyz.eaedave.suzu.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.Holidays
import xyz.eaedave.suzu.sync.TAG

/** The home-screen widget: a full page of calendar and day, or only the day when short. */
class SuzuWidget : GlanceAppWidget() {
  companion object {
    private val SMALL = DpSize(250.dp, 180.dp)
    private val BIG = DpSize(250.dp, 560.dp)

    /**
     * The data each widget draws next, read before asking for its redraw.
     * Glance redraws the moment a widget's state changes, with whatever the
     * composition holds: read after that, a tap drew twice (old data, then new).
     */
    // Without the holiday rules (an unreadable asset) the widget still draws, with no holidays.
    private fun rules(context: Context) = runCatching { Holidays.data(context) }.onFailure { Log.w(TAG, "holiday rules unreadable", it) }.getOrNull()

    private val next = ConcurrentHashMap<GlanceId, Pair<Preferences, WidgetData>>()

    /** Reads the database again in every Suzu widget: after a write, a sync, midnight or a clock change. */
    suspend fun refresh(context: Context) {
      val ids = GlanceAppWidgetManager(context).getGlanceIds(SuzuWidget::class.java)
      if (ids.isEmpty()) return
      for (id in ids) {
        updateAppWidgetState(context, id) { it[WidgetKeys.REV] = (it[WidgetKeys.REV] ?: 0L) + 1 }
        redraw(context, id)
      }
      SuzuWidgetReceiver.scheduleMidnight(context)
    }

    /**
     * Redraws one widget once, with its current state already read from the
     * database. A failed read leaves it to the composition, which shows Glance's
     * error: this runs in receivers and alarms, where a throw kills the app.
     */
    suspend fun redraw(context: Context, id: GlanceId) {
      val prefs = getAppWidgetState(context, PreferencesGlanceStateDefinition, id)
      try {
        next[id] = prefs to withContext(Dispatchers.IO) { WidgetData.load(Db.get(context), prefs, LocalDate.now(), rules(context)) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: RuntimeException) {
        next.remove(id)
        Log.w(TAG, "widget read failed", e)
      }
      SuzuWidget().update(context, id)
    }
  }

  override val sizeMode = SizeMode.Responsive(setOf(SMALL, BIG))

  override suspend fun provideGlance(context: Context, id: GlanceId) {
    val db = Db.get(context)
    val load = { p: Preferences -> WidgetData.load(db, p, LocalDate.now(), rules(context)) }
    val first = withContext(Dispatchers.IO) { load(getAppWidgetState(context, PreferencesGlanceStateDefinition, id)) }
    provideContent {
      val prefs = currentState<Preferences>()
      // Read ahead by redraw; otherwise (Glance's own updates) read here and draw again.
      val ready = remember(prefs) { next[id]?.takeIf { it.first == prefs }?.second }
      val loaded by produceState(first, prefs) { value = ready ?: withContext(Dispatchers.IO) { load(prefs) } }
      WidgetContent(ready ?: loaded, LocalSize.current.height >= BIG.height)
    }
  }
}

class SuzuWidgetReceiver : GlanceAppWidgetReceiver() {
  companion object {
    private const val ACTION_MIDNIGHT = "xyz.eaedave.suzu.widget.MIDNIGHT"
    private val REFRESH = setOf(ACTION_MIDNIGHT, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)

    /** A new day redraws today; inexact and not waking the phone: a screen that is off shows nothing. */
    fun scheduleMidnight(context: Context) {
      val at = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 1000
      val intent = Intent(context, SuzuWidgetReceiver::class.java).setAction(ACTION_MIDNIGHT)
      val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
      context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, at, pending)
    }
  }

  override val glanceAppWidget: GlanceAppWidget = SuzuWidget()

  override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
    super.onUpdate(context, appWidgetManager, appWidgetIds)
    scheduleMidnight(context)
  }

  override fun onReceive(context: Context, intent: Intent) {
    super.onReceive(context, intent)
    if (intent.action !in REFRESH) return
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch {
      try {
        SuzuWidget.refresh(context)
      } finally {
        pending.finish()
      }
    }
  }
}
