package xyz.eaedave.suzu.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.data.Db

/** The home-screen widget: a full page of calendar and day, or only the day when short. */
class SuzuWidget : GlanceAppWidget() {
  companion object {
    private val SMALL = DpSize(250.dp, 180.dp)
    private val BIG = DpSize(250.dp, 560.dp)

    /** Reads the database again in every Suzu widget: after a write, a sync, midnight or a clock change. */
    suspend fun refresh(context: Context) {
      val ids = GlanceAppWidgetManager(context).getGlanceIds(SuzuWidget::class.java)
      if (ids.isEmpty()) return
      for (id in ids) {
        updateAppWidgetState(context, id) { it[WidgetKeys.REV] = (it[WidgetKeys.REV] ?: 0L) + 1 }
        SuzuWidget().update(context, id)
      }
      SuzuWidgetReceiver.scheduleMidnight(context)
    }
  }

  override val sizeMode = SizeMode.Responsive(setOf(SMALL, BIG))

  override suspend fun provideGlance(context: Context, id: GlanceId) {
    val db = Db.get(context)
    val load = { p: Preferences -> WidgetData.load(db, p, LocalDate.now()) }
    val first = withContext(Dispatchers.IO) { load(getAppWidgetState(context, PreferencesGlanceStateDefinition, id)) }
    provideContent {
      val prefs = currentState<Preferences>()
      val data by produceState(first, prefs) { value = withContext(Dispatchers.IO) { load(prefs) } }
      WidgetContent(data, LocalSize.current.height >= BIG.height)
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
