package xyz.eaedave.suzu.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.ui.SuzuColors
import xyz.eaedave.suzu.ui.SuzuText

/** What the open app knows of its version: the last check and the release its sheet shows. */
class UpdateState(private val app: Context, private val url: String, private val scope: CoroutineScope) {
  /** Null until the first check ends. */
  var status by mutableStateOf<Status?>(null)
    private set
  var checking by mutableStateOf(false)
    private set
  /** When the last check ended. */
  var at by mutableLongStateOf(0L)
    private set
  var offer by mutableStateOf<Release?>(null)
    private set

  /** Asks GitHub and opens the sheet over a newer release; a skipped one only when asked for by hand. */
  fun check(byHand: Boolean = false) {
    if (checking) return
    checking = true
    scope.launch {
      val (found, shown) = withContext(Dispatchers.IO) {
        val found = Updates.check(app, url)
        // The screen says it now: a sync landing meanwhile must not notify too.
        found.newer?.let { Updates.told(app, it.version) }
        UpdateNotice.cancel(app)
        found to if (byHand) found.newer else Updates.offer(app, found)
      }
      status = found
      at = System.currentTimeMillis()
      checking = false
      if (shown != null) offer = shown
    }
  }

  /** The screen came to the front: opening it always asks, coming back only after a while. */
  fun resumed() {
    if (System.currentTimeMillis() - at >= Updates.AGAIN_MS) check()
  }

  fun open() {
    offer = status?.newer
  }

  fun close() {
    offer = null
  }

  fun skip(version: String) {
    offer = null
    scope.launch(Dispatchers.IO) { Updates.skip(app, version) }
  }
}

@Composable
fun rememberUpdates(url: String): UpdateState {
  val app = LocalContext.current.applicationContext
  val scope = rememberCoroutineScope()
  return remember { UpdateState(app, url, scope) }
}

/** The sheet, while there is a release to offer. */
@Composable
fun UpdateOffer(state: UpdateState) {
  val context = LocalContext.current
  val release = state.offer ?: return
  UpdateSheet(
    release,
    state.status?.installed.orEmpty(),
    update = {
      state.close()
      try {
        context.startActivity(Intent(Intent.ACTION_VIEW, release.url.toUri()))
      } catch (_: ActivityNotFoundException) {
      }
    },
    skip = { state.skip(release.version) },
    close = state::close,
  )
}

/**
 * "Update available", over the settings: what changed and two choices. Back or a
 * tap outside closes it until the app opens again; "Skip" until a newer release.
 */
@Composable
fun UpdateSheet(release: Release, installed: String, update: () -> Unit, skip: () -> Unit, close: () -> Unit) {
  BackHandler(onBack = close)
  Box(
    Modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = 0.55f))
      .clickable(interactionSource = null, indication = null, onClick = close)
      .windowInsetsPadding(WindowInsets.statusBars),
  ) {
    Column(
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .clickable(interactionSource = null, indication = null) {}
        .background(SuzuColors.background)
        .border(1.dp, SuzuColors.border)
        .windowInsetsPadding(WindowInsets.navigationBars)
        .verticalScroll(rememberScrollState())
        .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
    ) {
      Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(48.dp).height(4.dp).background(SuzuColors.muted, RoundedCornerShape(2.dp)))
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText("鈴", style = SuzuText.title)
        Spacer(Modifier.width(14.dp))
        Column {
          BasicText(stringResource(R.string.update_title), style = SuzuText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold))
          Spacer(Modifier.height(4.dp))
          BasicText(
            buildAnnotatedString {
              append("v$installed → ")
              withStyle(SpanStyle(color = SuzuColors.accent, fontWeight = FontWeight.Bold)) { append("v${release.version}") }
            },
            style = SuzuText.small,
          )
        }
      }
      if (release.notes.isNotEmpty()) {
        Line()
        BasicText(stringResource(R.string.update_changes), style = SuzuText.section)
        Spacer(Modifier.height(12.dp))
        // Release notes are text from GitHub: shown plain, never as markup.
        for (note in release.notes) {
          Row(Modifier.padding(bottom = 8.dp)) {
            BasicText("•", style = SuzuText.body.copy(color = SuzuColors.accent), modifier = Modifier.width(18.dp))
            BasicText(note, style = SuzuText.body)
          }
        }
      }
      Line()
      BasicText(stringResource(R.string.update_how), style = SuzuText.note)
      Spacer(Modifier.height(20.dp))
      Box(
        Modifier.fillMaxWidth().height(44.dp).background(SuzuColors.foreground).clickable(onClick = update),
        contentAlignment = Alignment.Center,
      ) {
        BasicText(stringResource(R.string.update_now), style = SuzuText.body.copy(color = SuzuColors.background, fontWeight = FontWeight.Bold))
      }
      Spacer(Modifier.height(10.dp))
      Box(
        Modifier.fillMaxWidth().height(44.dp).border(1.dp, SuzuColors.border).clickable(onClick = skip),
        contentAlignment = Alignment.Center,
      ) {
        BasicText(stringResource(R.string.update_skip), style = SuzuText.body)
      }
    }
  }
}

@Composable
private fun Line() {
  Spacer(Modifier.height(18.dp))
  Box(Modifier.fillMaxWidth().height(1.dp).background(SuzuColors.divider))
  Spacer(Modifier.height(18.dp))
}
