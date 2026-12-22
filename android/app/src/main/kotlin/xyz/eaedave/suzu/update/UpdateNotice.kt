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

/** The "new version" and "installed" notices, each on its own channel: a tap opens the app. */
object UpdateNotice {
  private const val NEW = "updates"
  private const val INSTALLED = "updates-installed"
  private const val TAG = "update"
  private const val ID = 1

  /** False when notifications are off, for the app or for this channel: nothing was shown. */
  fun show(context: Context, release: Release): Boolean = post(
    context,
    NotificationChannel(NEW, context.getString(R.string.updates_channel), NotificationManager.IMPORTANCE_DEFAULT),
    context.getString(R.string.update_notice, release.version),
    context.getString(R.string.update_notice_tap),
  )

  /** Shows over what is on the screen, without a sound: the app was there a moment before and closed by itself. */
  fun installed(context: Context, version: String): Boolean = post(
    context,
    NotificationChannel(INSTALLED, context.getString(R.string.updates_installed_channel), NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) },
    context.getString(R.string.update_installed, version),
    context.getString(R.string.update_installed_tap),
  )

  private fun post(context: Context, channel: NotificationChannel, title: String, text: String): Boolean {
    val notices = context.getSystemService(NotificationManager::class.java)
    if (!notices.areNotificationsEnabled()) return false
    if (notices.getNotificationChannel(channel.id)?.importance == NotificationManager.IMPORTANCE_NONE) return false
    notices.createNotificationChannel(channel)
    // CLEAR_TOP opens the screen anew when it was left open, so it checks and offers.
    val open = PendingIntent.getActivity(
      context, 0,
      Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val notice = NotificationCompat.Builder(context, channel.id)
      .setSmallIcon(R.drawable.ic_mark)
      .setColor(SuzuColors.accent.toArgb())
      .setContentTitle(title)
      .setContentText(text)
      .setContentIntent(open)
      .setAutoCancel(true)
      .build()
    notices.notify(TAG, ID, notice)
    return true
  }

  /** The app is open and shows it itself. */
  fun cancel(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(TAG, ID)
}
