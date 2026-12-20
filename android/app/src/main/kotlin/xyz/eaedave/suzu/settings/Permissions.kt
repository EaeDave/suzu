package xyz.eaedave.suzu.settings

import android.app.AlarmManager
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri

/** What reminders and the background sync need from the phone; Xiaomi's extras only on Xiaomi. */
data class PermissionState(
  val notifications: Boolean,
  val exactAlarms: Boolean,
  val battery: Boolean,
  /** null when the phone is not a Xiaomi or HyperOS does not say. */
  val autostart: Boolean?,
  val xiaomi: Boolean,
) {
  val total get() = if (xiaomi) 5 else 3
  // Locking in recents cannot be read: it counts as done, the row only explains it.
  val granted get() = listOf(notifications, exactAlarms, battery).count { it } + if (xiaomi) (if (autostart == true) 1 else 0) + 1 else 0
}

object Permissions {
  // Xiaomi's own app op for "Autostart", read the way the MIUI autostart libraries do.
  private const val OP_AUTO_START = 10008

  val isXiaomi: Boolean get() = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

  fun read(context: Context, forceXiaomi: Boolean = false): PermissionState {
    val xiaomi = isXiaomi || forceXiaomi
    return PermissionState(
      notifications = NotificationManagerCompat.from(context).areNotificationsEnabled(),
      exactAlarms = context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
      battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
      autostart = if (isXiaomi) autostart(context) else null,
      xiaomi = xiaomi,
    )
  }

  private fun autostart(context: Context): Boolean? = try {
    val ops = context.getSystemService(AppOpsManager::class.java)
    val check = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
    check.invoke(ops, OP_AUTO_START, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
  } catch (_: ReflectiveOperationException) {
    null
  }

  private fun packageUri(context: Context) = "package:${context.packageName}".toUri()

  fun exactAlarmsIntent(context: Context) = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri(context))

  fun notificationsIntent(context: Context) =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

  // The app is a reminder clock: it asks to leave battery optimization, which
  // is what Xiaomi needs to keep alarms and pushes on time.
  @android.annotation.SuppressLint("BatteryLife")
  fun batteryIntent(context: Context) = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(context))

  /** Xiaomi's autostart list, or the app's settings when HyperOS moved it. */
  fun autostartIntents(context: Context) = listOf(
    Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context)),
  )
}
