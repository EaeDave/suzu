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
 * A day tapped on the calendar, or the title (back to today). A day's radio
 * button already shows it picked and the title already lit while pressed (the
 * launcher did both on the tap); this brings the day's tasks below. The title
 * comes here, not through Glance's callback, so both take the same short way.
 */
class DayReceiver : BroadcastReceiver() {
  companion object {
    private const val SCHEME = "suzu-day"
    private const val TODAY = "today"

    /** What a day's button sends: mutable, so the launcher can add whether it got checked. */
    fun intent(context: Context, appWidgetId: Int, day: LocalDate): PendingIntent = PendingIntent.getBroadcast(
      context,
      0,
      Intent(context, DayReceiver::class.java).setData(Uri.fromParts(SCHEME, "$appWidgetId/$day", null)),
      PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** What the title sends: back to today. */
    fun today(context: Context, appWidgetId: Int): PendingIntent = PendingIntent.getBroadcast(
      context,
      0,
      Intent(context, DayReceiver::class.java).setData(Uri.fromParts(SCHEME, "$appWidgetId/$TODAY", null)),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * The widget and the day a tap picked, null day for the title (back to
     * today); null for the day its week's group let go of.
     */
    fun picked(intent: Intent): Pair<Int, LocalDate?>? {
      val parts = intent.data?.takeIf { it.scheme == SCHEME }?.schemeSpecificPart?.split("/") ?: return null
      if (parts[1] == TODAY) return parts[0].toInt() to null
      if (!intent.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false)) return null
      return parts[0].toInt() to LocalDate.parse(parts[1])
    }
  }

  override fun onReceive(context: Context, intent: Intent) {
    val (widget, day) = picked(intent) ?: return
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch {
      try {
        val id = GlanceAppWidgetManager(context).getGlanceIdBy(widget)
        if (day == null) StateAction.run(context, id, StateAction.TODAY, null)
        else StateAction.run(context, id, StateAction.DAY, day.toString())
      } catch (e: IllegalArgumentException) {
        // The widget was removed between drawing and the tap.
        Log.w(TAG, "day tap for widget $widget: ${e.message}")
      } finally {
        pending.finish()
      }
    }
  }
}
