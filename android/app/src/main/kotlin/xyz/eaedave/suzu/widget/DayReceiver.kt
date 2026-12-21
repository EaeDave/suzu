package xyz.eaedave.suzu.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.RemoteViews
import androidx.glance.appwidget.GlanceAppWidgetManager
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import xyz.eaedave.suzu.sync.TAG

/**
 * A day tapped on the calendar. Its radio button already shows it picked
 * (the launcher did that on the tap); this brings the day's tasks below.
 */
class DayReceiver : BroadcastReceiver() {
  companion object {
    private const val SCHEME = "suzu-day"

    /** What a day's button sends: mutable, so the launcher can add whether it got checked. */
    fun intent(context: Context, appWidgetId: Int, day: LocalDate): PendingIntent = PendingIntent.getBroadcast(
      context,
      0,
      Intent(context, DayReceiver::class.java).setData(Uri.fromParts(SCHEME, "$appWidgetId/$day", null)),
      PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The widget and day a tap picked; null for the day its week's group let go of. */
    fun picked(intent: Intent): Pair<Int, LocalDate>? {
      if (!intent.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false)) return null
      val parts = intent.data?.takeIf { it.scheme == SCHEME }?.schemeSpecificPart?.split("/") ?: return null
      return parts[0].toInt() to LocalDate.parse(parts[1])
    }
  }

  override fun onReceive(context: Context, intent: Intent) {
    val (widget, day) = picked(intent) ?: return
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch {
      try {
        StateAction.run(context, GlanceAppWidgetManager(context).getGlanceIdBy(widget), StateAction.DAY, day.toString())
      } catch (e: IllegalArgumentException) {
        // The widget was removed between drawing and the tap.
        Log.w(TAG, "day tap for widget $widget: ${e.message}")
      } finally {
        pending.finish()
      }
    }
  }
}
