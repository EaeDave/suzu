package xyz.eaedave.suzu.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.eaedave.suzu.R

/** Suzu's fixed palette (no Material You), the desktop theme's colors. */
object SuzuColors {
  val background = Color(0xFF0C0B0C)
  val dark = Color(0xFF090809)
  val darker = Color(0xFF060606)
  val foreground = Color(0xFFFAFCFB)
  val light = Color(0xFFCFD3CD)
  val muted = Color(0xFF584E51)
  val selection = muted
  val accent = Color(0xFFB59790)
  val activeBorder = Color(0xFFD6D3DE)
  val border = Color(0xFF8A8588)
  val divider = Color(0xFF2A2628)
  val red = Color(0xFFC38B7B)
  val green = Color(0xFF87A9B0)
  val cyan = Color(0xFFA5A0B6)
  val magenta = Color(0xFFC4D8E2)
  /** Secondary text: the border gray reads on the background. */
  val dim = border
}

/** JetBrainsMono Nerd Font, bundled: its Material Design glyphs are the icons (data/Icons.kt). */
val SuzuFont = FontFamily(
  Font(R.font.jetbrains_mono_nerd, FontWeight.Normal),
  Font(R.font.jetbrains_mono_nerd_bold, FontWeight.Bold),
)

/** Material Design Icons glyphs of the Nerd Font used by the screens. */
object Glyphs {
  const val CHECK = "\uDB80\uDD2C" // F012C
  const val TRANSLATE = "\uDB81\uDDCA" // F05CA
  const val ALERT = "\uDB80\uDC26" // F0026
  const val INFO = "\uDB80\uDEFD" // F02FD
  const val CLOCK = "\uDB80\uDD50" // F0150
  const val BELL = "\uDB80\uDC9C" // F009C
  const val REPEAT = "\uDB81\uDC56" // F0456
  const val LIST = "\uDB80\uDE79" // F0279
  const val STAR = "\uDB81\uDCCE" // F04CE
  const val STAR_OUTLINE = "\uDB81\uDCD2" // F04D2
  const val SMILE = "\uDB80\uDDF2" // F01F2
  const val CLOSE = "\uDB80\uDD56" // F0156
  const val TRASH = "\uDB82\uDE7A" // F0A7A
  const val UNDO = "\uDB81\uDD4C" // F054C
  const val POUND = "\uDB81\uDC23" // F0423
  const val VOLUME = "\uDB81\uDD7E" // F057E
  const val VOLUME_OFF = "\uDB81\uDD81" // F0581
}

object Spacing {
  val xs = 4.dp
  val s = 8.dp
  val m = 12.dp
  val l = 16.dp
  val xl = 24.dp
  val page = 28.dp
  val field = 38.dp
}

object SuzuText {
  val title = TextStyle(fontFamily = SuzuFont, fontWeight = FontWeight.Bold, fontSize = 28.sp, color = SuzuColors.foreground)
  val body = TextStyle(fontFamily = SuzuFont, fontSize = 13.sp, color = SuzuColors.foreground)
  val small = TextStyle(fontFamily = SuzuFont, fontSize = 12.sp, color = SuzuColors.dim)
  val note = TextStyle(fontFamily = SuzuFont, fontSize = 10.5.sp, color = SuzuColors.dim)
  val section = TextStyle(fontFamily = SuzuFont, fontSize = 10.5.sp, letterSpacing = 1.4.sp, color = SuzuColors.light)
  val icon = TextStyle(fontFamily = SuzuFont, fontSize = 16.sp)
}
