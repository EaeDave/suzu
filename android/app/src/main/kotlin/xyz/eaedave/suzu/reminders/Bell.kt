package xyz.eaedave.suzu.reminders

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import java.time.Instant
import kotlin.concurrent.thread
import kotlin.math.min
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.Habit
import xyz.eaedave.suzu.data.Task
import xyz.eaedave.suzu.data.isoOf
import xyz.eaedave.suzu.sync.TAG
import xyz.eaedave.suzu.ui.BellView
import xyz.eaedave.suzu.widget.SuzuWidget

/** What rang on this phone and nobody saw yet (the bar's bell on the computer waits with the same). */
data class Waiting(val tasks: List<Task>, val habits: List<Habit>) {
  val ids = (tasks.map { it.id } + habits.map { it.id }).toSet()
}

/**
 * The bell that comes with each notice. In use, the phone's comes down from
 * behind the notice, over the open app, rings and goes back up; without the
 * permission for that it swings inside the notice (ReminderAlarm), and a
 * starred task finds a locked phone with [BellActivity]. In the widget it goes
 * on ringing until what rang is seen, here or on another device.
 */
object Bell {
  /** Blocking. */
  fun waiting(db: Db, now: Long = System.currentTimeMillis()): Waiting =
    Waiting(db.tasks.waiting(now), db.habits.waiting(Reminders.dayOf(now), db.tasks.waitsSince(now), now))

  fun canComeDown(context: Context): Boolean = Settings.canDrawOverlays(context)

  fun locked(context: Context): Boolean =
    context.getSystemService(KeyguardManager::class.java).isKeyguardLocked || !context.getSystemService(PowerManager::class.java).isInteractive

  /**
   * The phone keeps what its notices say to itself while locked: the bell's
   * screen does too. The two settings have no public name; where a phone refuses
   * to tell them, the screen is as always.
   */
  internal fun discreet(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceLocked &&
    listOf("lock_screen_show_notifications", "lock_screen_allow_private_notifications")
      .any { runCatching { Settings.Secure.getInt(context.contentResolver, it, 1) }.getOrDefault(1) == 0 }

  /**
   * Everything that rang until `now` is seen: the bell goes up here and, by syncing, on the
   * other devices. Blocking; false when nothing waited, or the database failed:
   * its callers have no catch around them.
   */
  fun see(db: Db, now: Long = System.currentTimeMillis()): Boolean = runCatching {
    waiting(db, now).ids.isNotEmpty().also { if (it) db.tasks.see(isoOf(Instant.ofEpochMilli(now))) }
  }.onFailure { Log.w(TAG, "bell not marked as seen", it) }.getOrDefault(false)

  /** [see] from a screen, off its thread, and the widget stops ringing. */
  fun seen(context: Context) {
    val app = context.applicationContext
    // A throw on this thread would kill the app.
    thread(name = "suzu-seen") { if (see(Db.get(app))) runCatching { runBlocking { SuzuWidget.refresh(app) } } }
  }

  /** A notice just went out on `channel`; one the user made silent, or Do Not Disturb, keeps the bell away too. */
  internal fun ring(context: Context, channel: String, important: Boolean) {
    val notices = context.getSystemService(NotificationManager::class.java)
    val quiet = notices.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL || !notices.areNotificationsEnabled() ||
      (notices.getNotificationChannel(channel)?.importance ?: 0) < NotificationManager.IMPORTANCE_DEFAULT
    if (canComeDown(context) && !locked(context) && !quiet && ValueAnimator.areAnimatorsEnabled()) BellOverlay.show(context, important)
  }

  /** What waits changed: seen, done or stepped, here or elsewhere, the bell has nothing left to tell. */
  internal fun settle(db: Db) {
    if (BellOverlay.tells && waiting(db).ids.isEmpty()) BellOverlay.hide()
  }
}

/**
 * The bell over the other apps, there only while it is out, under the notice,
 * which the system draws above it. A tap or a swipe up on it sends it back, and
 * that is "seen"; left alone, it goes by itself. Two windows: the one it is drawn
 * in, which lets every touch through to the app, and one over the bell alone.
 */
internal object BellOverlay {
  private const val OUT_MS = 10_000L
  // On the main thread a throw kills the app: the permission taken away just now, a phone that refuses a window.
  private val scope = MainScope() + CoroutineExceptionHandler { _, e -> Log.w(TAG, "bell over the apps", e) }
  private var bell: BellView? = null
  private var touch: View? = null
  private var stay: Job? = null

  /** It came down with something that waits to be seen. */
  @Volatile var tells = false
    private set

  /** Down, or coming down; not on its way back. */
  internal val out get() = bell != null

  fun show(context: Context, big: Boolean) {
    val waits = Bell.waiting(Db.get(context)).ids.isNotEmpty()
    scope.launch {
      tells = waits
      bell?.ring() ?: open(context, big)
      stay?.cancel()
      stay = launch {
        delay(OUT_MS)
        // A notice that comes as it leaves gets a bell of its own; this one still goes.
        withContext(NonCancellable) { leave() }
      }
    }
  }

  fun hide() {
    scope.launch { leave() }
  }

  private suspend fun leave() {
    val out = bell ?: return
    bell = null
    tells = false
    val windows = out.context.getSystemService(WindowManager::class.java)
    windows.removeView(touch)
    out.takeUp()
    windows.removeView(out)
  }

  private fun open(app: Context, big: Boolean) {
    val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    val context = app.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    val windows = context.getSystemService(WindowManager::class.java)
    val metrics = windows.currentWindowMetrics
    val dp = context.resources.displayMetrics.density
    val view = BellView(context, big)
    view.size = (if (big) 180 else 148) * dp
    // From the status bar down to under a notice with its button, whatever its height; higher on a phone lying down.
    val bar = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
    view.hookY = bar.toFloat()
    view.rest = min(bar + 172 * dp, metrics.bounds.height() - view.size - 24 * dp)
    // A full-screen video or game keeps its screen, as on the computer: the notice and the sound are enough.
    view.setOnApplyWindowInsetsListener { _, insets ->
      if (!insets.isVisible(WindowInsets.Type.statusBars())) hide()
      insets
    }
    val hand = View(context)
    hand.contentDescription = context.getString(R.string.bell_label)
    hand.setOnClickListener {
      hide()
      Bell.seen(app)
    }
    // Clickable is focusable too, and Android draws a gray box over what has the focus.
    hand.isFocusable = false
    follow(hand, view)

    fun place(what: View, width: Float, top: Float, height: Float, flag: Int, opacity: Float) = windows.addView(
      what,
      WindowManager.LayoutParams(
        width.toInt(), height.toInt(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flag or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = top.toInt()
        alpha = opacity
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        title = "Suzu bell"
      },
    )
    // As wide as its echoes. Android drops a touch that goes through another app's window more opaque than this.
    val clear = context.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch
    place(view, view.size * 1.65f, 0f, view.rest + view.size * 1.2f, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, clear)
    place(hand, view.size * 0.9f, view.rest, view.size, 0, 1f)
    bell = view
    touch = hand
    view.ring()
    scope.launch { view.letDown(700) }
  }

  /** Up with the finger, a little down against it; let go, it leaves. */
  @android.annotation.SuppressLint("ClickableViewAccessibility")
  private fun follow(hand: View, bell: BellView) {
    var from = 0f
    hand.setOnTouchListener { _, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> from = event.rawY
        MotionEvent.ACTION_MOVE -> (event.rawY - from).let { bell.pull = if (it < 0) it else it * 0.25f }
        MotionEvent.ACTION_UP -> hand.performClick()
        MotionEvent.ACTION_CANCEL -> bell.pull = 0f
      }
      true
    }
  }
}
