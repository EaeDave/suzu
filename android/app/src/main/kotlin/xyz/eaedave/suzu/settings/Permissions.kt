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
  /** The bell over the open app; without it, it rings inside the notice. */
  val overlay: Boolean,
  /** Xiaomi's own two; null when the phone is not a Xiaomi or HyperOS does not say. */
  val autostart: Boolean?,
  val lockScreen: Boolean?,
  val xiaomi: Boolean,
) {
  val total get() = if (xiaomi) 7 else 4
  // Locking in recents cannot be read: it counts as done, the row only explains it.
  val granted get() = listOf(notifications, exactAlarms, battery, overlay).count { it } + if (xiaomi) listOf(autostart, lockScreen, true).count { it == true } else 0
}

object Permissions {
  // Xiaomi's own app ops, read the way the MIUI autostart libraries do: "Autostart", and the two a starred task
  // needs to light up a locked phone, "Show on Lock screen" and "Open new windows while running in the background".
  private const val OP_AUTO_START = 10008
  private const val OP_SHOW_WHEN_LOCKED = 10020
  private const val OP_BACKGROUND_START = 10021

  val isXiaomi: Boolean get() = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

  fun read(context: Context, forceXiaomi: Boolean = false): PermissionState {
    val xiaomi = isXiaomi || forceXiaomi
    return PermissionState(
      notifications = NotificationManagerCompat.from(context).areNotificationsEnabled(),
      exactAlarms = context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
      battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
      overlay = Settings.canDrawOverlays(context),
      autostart = if (isXiaomi) xiaomiAllows(context, OP_AUTO_START) else null,
      lockScreen = if (isXiaomi) xiaomiAllows(context, OP_SHOW_WHEN_LOCKED)?.let { it && xiaomiAllows(context, OP_BACKGROUND_START) == true } else null,
      xiaomi = xiaomi,
    )
  }

  private fun xiaomiAllows(context: Context, op: Int): Boolean? = try {
    val ops = context.getSystemService(AppOpsManager::class.java)
    val check = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
    check.invoke(ops, op, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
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

  fun overlayIntent(context: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri(context))

  /** Xiaomi's "Other permissions" of the app, where both of the lock screen's are, or the app's settings when HyperOS moved it. */
  fun lockScreenIntents(context: Context) = listOf(
    Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", context.packageName),
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context)),
  )

  /** Xiaomi's autostart list, or the app's settings when HyperOS moved it. */
  fun autostartIntents(context: Context) = listOf(
    Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context)),
  )
}
