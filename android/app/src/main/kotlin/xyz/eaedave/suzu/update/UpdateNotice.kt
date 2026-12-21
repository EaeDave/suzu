package xyz.eaedave.suzu.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.settings.SettingsActivity
import xyz.eaedave.suzu.ui.SuzuColors

/** The "new version" notice, on its own channel: a tap opens the app, which shows what changed. */
object UpdateNotice {
  private const val CHANNEL = "updates"
  private const val TAG = "update"
  private const val ID = 1

  /** False when notifications are off, for the app or for this channel: nothing was shown. */
  fun show(context: Context, release: Release): Boolean {
    val notices = context.getSystemService(NotificationManager::class.java)
    if (!notices.areNotificationsEnabled()) return false
    if (notices.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
    notices.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.updates_channel), NotificationManager.IMPORTANCE_DEFAULT))
    // CLEAR_TOP opens the screen anew when it was left open, so it checks and offers.
    val open = PendingIntent.getActivity(
      context, 0,
      Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val notice = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_notification)
      .setColor(SuzuColors.accent.toArgb())
      .setContentTitle(context.getString(R.string.update_notice, release.version))
      .setContentText(context.getString(R.string.update_notice_tap))
      .setContentIntent(open)
      .setAutoCancel(true)
      .build()
    notices.notify(TAG, ID, notice)
    return true
  }

  /** The app is open and shows it itself. */
  fun cancel(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(TAG, ID)
}
