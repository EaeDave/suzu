package xyz.eaedave.suzu.update

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.res.vectorResource
import xyz.eaedave.suzu.R
import xyz.eaedave.suzu.ui.SuzuColors

/** The mold: the mark's body and corner as one, its ring and its clapper, in the mark's 100x100 box. */
private const val MOLD = "M50 11.49C31.42 11.49 22.62 25.18 21.64 42.79C20.66 61.37 16.75 70.17 7.95 80.93L92.05 80.93C83.25 70.17 79.34 61.37 78.36 42.79C77.38 25.18 68.58 11.49 50 11.49Z" +
  "M42.91 7.09A7.09 7.09 0 1 0 57.09 7.09A7.09 7.09 0 1 0 42.91 7.09ZM42.67 92.67A7.33 7.33 0 1 0 57.33 92.67A7.33 7.33 0 1 0 42.67 92.67Z"

/** How far under the surface the metal is still hot, and how far over it the glow reaches, in that box. */
private const val HOT = 50f
private const val GLOW = 12f

/** From the glow down to the set metal; the bright line is the surface. */
private val HEAT = arrayOf(
  0f to SuzuColors.accent.copy(alpha = 0f),
  0.19f to SuzuColors.accent.copy(alpha = 0.4f),
  0.1935f to Color.White,
  0.215f to Color.White,
  0.235f to lerp(SuzuColors.accent, SuzuColors.foreground, 0.35f),
  0.34f to SuzuColors.accent,
  0.56f to SuzuColors.accent,
  1f to SuzuColors.foreground,
)

/**
 * The new version cast as Suzu's bell while it downloads. [fraction] of the
 * metal is in (null while its size is not known: an empty mold): only the last of it is hot, a band climbing the dark mold, and
 * what it leaves behind is already the white bell. [whole], the heat goes out
 * at the top while Android installs. It does not ring: Android may still ask,
 * or refuse. With the phone's animations off it just stands at the fraction.
 */
@Composable
internal fun CastingBell(fraction: Float?, whole: Boolean, modifier: Modifier = Modifier) {
  // The download reports in jumps: the surface follows a breath behind. One
  // that goes on from where it stopped shows at once what is already in.
  val level by key(fraction == null) { animateFloatAsState((fraction ?: 0f).coerceIn(0f, 1f), spring(stiffness = Spring.StiffnessLow)) }
  val cooled by animateFloatAsState(if (whole) 1f else 0f, tween(900, 350, CubicBezierEasing(0.3f, 0f, 0.35f, 1f)))
  val mark = ImageVector.vectorResource(R.drawable.ic_mark)
  Spacer(
    modifier.drawWithCache {
      val unit = size.minDimension / 100
      val scale = Matrix().apply { scale(unit, unit) }
      val (bell, corner) = (mark.root.first() as VectorGroup).map { (it as VectorPath).pathData.toPath().apply { transform(scale) } }
      val mold = PathParser().parsePathString(MOLD).toPath().apply { transform(scale) }
      val line = Stroke(0.9f * unit)
      onDrawBehind {
        drawPath(mold, SuzuColors.border, style = line)
        drawPath(bell, Color(0xFF1D1A1C))
        drawPath(corner, Color(0xFF141213))
        // The surface goes from under the clapper to over the ring; cooling takes the heat on up and out.
        val surface = 101 - 102 * level - (HOT + 4) * cooled
        val metal = Brush.linearGradient(*HEAT, start = Offset(0f, (surface - GLOW) * unit), end = Offset(0f, (surface + HOT) * unit))
        drawPath(bell, metal)
        drawPath(corner, metal, alpha = 0.5f)
      }
    },
  )
}
