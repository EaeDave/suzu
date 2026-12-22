package xyz.eaedave.suzu.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import xyz.eaedave.suzu.R

/** Suzu's mark beside its name; decoration, so a screen reader skips it. */
@Composable
fun Mark(size: Dp) {
  Image(painterResource(R.drawable.ic_mark), contentDescription = null, modifier = Modifier.size(size), colorFilter = ColorFilter.tint(SuzuColors.foreground))
}
