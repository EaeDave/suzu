package xyz.eaedave.suzu.update

import android.content.ActivityNotFoundException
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.ui.SuzuColors
import xyz.eaedave.suzu.ui.SuzuText

/** Asks GitHub (at most every few hours) when the app opens; shows the sheet when a newer release is out. */
@Composable
fun UpdateOffer(url: String = Updates.LATEST_URL) {
  val context = LocalContext.current
  val app = context.applicationContext
  val scope = rememberCoroutineScope()
  var offer by remember { mutableStateOf<Pair<Release, String>?>(null) }
  LaunchedEffect(Unit) {
    offer = withContext(Dispatchers.IO) { Updates.pending(app, url)?.let { it to Updates.installed(app).orEmpty() } }
  }
  val (release, installed) = offer ?: return
  UpdateSheet(
    release,
    installed,
    update = {
      offer = null
      try {
        context.startActivity(Intent(Intent.ACTION_VIEW, release.url.toUri()))
      } catch (_: ActivityNotFoundException) {
      }
    },
    skip = {
      offer = null
      scope.launch(Dispatchers.IO) { Updates.skip(app, release.version) }
    },
    close = { offer = null },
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
