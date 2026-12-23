package xyz.eaedave.suzu.reminders

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import androidx.room.InvalidationTracker
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.data.Db
import xyz.eaedave.suzu.data.Task
import xyz.eaedave.suzu.ui.BellView
import xyz.eaedave.suzu.ui.SuzuColors
import xyz.eaedave.suzu.ui.SuzuText
import xyz.eaedave.suzu.widget.SuzuWidget

/**
 * A starred task's time with the phone locked: the screen lights up with the
 * bell hung from the camera and two answers, over the lock screen. A minute
 * with no answer closes it, unseen; the notice stays either way.
 */
class BellActivity : ComponentActivity() {
  companion object {
    private const val EXTRA_RANG = "xyz.eaedave.suzu.reminders.RANG"
    private const val OPEN_MS = 60_000L

    fun open(context: Context): PendingIntent = PendingIntent.getActivity(
      context, 0,
      Intent(context, BellActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_RANG, SystemClock.uptimeMillis()),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
  }

  /** When the notice's sound began. */
  private var rang by mutableLongStateOf(0)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setShowWhenLocked(true)
    setTurnScreenOn(true)
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    // Up to the camera, which it hangs from. The system's bars stay: hidden, Android would explain that over the bell.
    enableEdgeToEdge(SystemBarStyle.dark(AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
    window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
    rang = intent.getLongExtra(EXTRA_RANG, 0)
    setContent { BellScreen(rang) { finish() } }
  }

  // Another starred task's time while this one is up.
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    rang = intent.getLongExtra(EXTRA_RANG, 0)
  }

  @Composable
  private fun BellScreen(rang: Long, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bell = remember { BellView(context, big = true) }
    // The starred ones that wait, null until read, and the last to ring, which stays while it all goes.
    var tasks by remember { mutableStateOf<List<Task>?>(null) }
    var shown by remember { mutableStateOf<Task?>(null) }
    var lists by remember { mutableStateOf(emptyMap<String, String>()) }
    val discreet = remember { Bell.discreet(context) }
    // Answered: what it shows stays until the bell is gone.
    var answering by remember { mutableStateOf(false) }

    suspend fun load() = withContext(Dispatchers.IO) {
      val db = Db.get(context)
      lists = db.lists.lists().associate { it.id to it.name }
      tasks = Bell.waiting(db).tasks.filter { it.important }.also { if (it.isNotEmpty()) shown = it.last() }
    }
    suspend fun leave() {
      bell.takeUp()
      close()
    }
    fun answer(done: Task?) {
      if (answering) return
      answering = true
      scope.launch {
        if (done == null) {
          Bell.seen(context)
          return@launch leave()
        }
        val write = launch(Dispatchers.IO) {
          ReminderAlarm.done(context, done.id)
          SuzuWidget.refresh(context)
        }
        bell.fillUp()
        delay(250)
        write.join()
        load()
        if (tasks!!.isEmpty()) return@launch leave()
        bell.empty()
        answering = false
      }
    }

    DisposableEffect(Unit) {
      val tracker = Db.get(context).room.invalidationTracker
      // Seen or done on another device meanwhile.
      val watch = object : InvalidationTracker.Observer(arrayOf("tasks", "bell_seen")) {
        override fun onInvalidated(tables: Set<String>) {
          scope.launch { if (!answering) load() }
        }
      }
      scope.launch(Dispatchers.IO) { tracker.addObserver(watch) }
      onDispose { thread(name = "suzu-bell") { tracker.removeObserver(watch) } }
    }
    LaunchedEffect(rang) {
      load()
      bell.awaitLayout()
      launch { bell.letDown(1000) }
      delay(BellView.untilStrike(true, rang, SystemClock.uptimeMillis()))
      bell.ring()
    }
    // A minute for each one it shows; an answer given just then is not cut short.
    LaunchedEffect(rang, shown?.id) {
      delay(OPEN_MS)
      while (answering) delay(100)
      leave()
    }
    LaunchedEffect(tasks) { if (tasks?.isEmpty() == true && !answering) leave() }
    BackHandler { answer(null) }

    Box(Modifier.fillMaxSize().background(SuzuColors.background)) {
      AndroidView({ bell }, Modifier.fillMaxSize())
      val task = shown ?: return@Box
      val more = tasks.orEmpty().size - 1
      Column(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 104.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        BasicText(task.time, style = SuzuText.body.copy(fontSize = 56.sp))
        Spacer(Modifier.height(10.dp))
        BasicText(if (discreet) stringResource(R.string.bell_discreet) else task.title, style = SuzuText.body.copy(fontSize = 23.sp, textAlign = TextAlign.Center), maxLines = 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        BasicText(if (more > 0) stringResource(R.string.bell_more, more) else if (discreet) "" else lists[task.listId].orEmpty(), style = SuzuText.small.copy(fontSize = 16.sp), maxLines = 1)
        Spacer(Modifier.height(36.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
          if (!discreet) Word(R.string.bell_done, SuzuColors.accent, SuzuColors.accent, Modifier.weight(1f)) { answer(task) }
          Word(R.string.bell_close, SuzuColors.muted, SuzuColors.dim, Modifier.weight(1f)) { answer(null) }
        }
      }
    }
  }

  @Composable
  private fun Word(text: Int, border: Color, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(58.dp).border(1.dp, border).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
      BasicText(stringResource(text), style = SuzuText.body.copy(fontSize = 17.sp, color = color))
    }
  }
}

/** Once it is laid out, hangs it from the camera, or from the top when there is none. */
private suspend fun BellView.awaitLayout() = suspendCancellableCoroutine<Unit> { next ->
  doOnLayout {
    size = width * 0.47f
    rest = height * 0.24f
    rootWindowInsets?.displayCutout?.boundingRectTop?.takeIf { it.width() > 0 }?.let { camera ->
      hookX = camera.exactCenterX()
      hookY = camera.bottom.toFloat()
    }
    if (next.isActive) next.resume(Unit)
  }
}
