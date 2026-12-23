package xyz.eaedave.suzu.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.AnimationUtils
import android.view.animation.PathInterpolator
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.res.vectorResource
import kotlin.coroutines.resume
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.suspendCancellableCoroutine
import xyz.eaedave.suzu.R

/** The mark's body and corner as one, in its 100x100 box (brand/BellShape.js OUTLINE). */
internal const val BELL_OUTLINE = "M50 11.49C31.42 11.49 22.62 25.18 21.64 42.79C20.66 61.37 16.75 70.17 7.95 80.93L92.05 80.93C83.25 70.17 79.34 61.37 78.36 42.79C77.38 25.18 68.58 11.49 50 11.49Z"

/** How far down its box the bell hangs from: the middle of its ring. */
private const val HOOK = 7.09f

private val OUT_SINE = PathInterpolator(0.61f, 1f, 0.88f, 1f)
private val IN_SINE = PathInterpolator(0.12f, 0f, 0.39f, 0f)

/**
 * Suzu's mark as a real bell on a thread, brand/Bell.qml on the phone: it comes
 * from above the view down to [rest] and goes back, swings when rung, and each
 * hit of its clapper sends out one echo, its own outline. A `big` one, a starred
 * task's, swings slower: each swings as its sound strikes (sounds/reminder.wav
 * and important.wav). Still, it asks for no frames.
 */
internal class BellView(context: Context, big: Boolean) : View(context) {
  private class Echo(val at: Long, val force: Float)

  companion object {
    /** From the push to the clapper's first hit, and from that to the other two, in ms: usual and big. */
    private val FIRST = longArrayOf(69, 94)
    private val STRIKES = arrayOf(longArrayOf(0, 504, 983), longArrayOf(0, 683, 1335))

    /** How long to wait so that a hit falls on the next strike of a sound that began at `began`; 0 when they are over. */
    fun untilStrike(big: Boolean, began: Long, now: Long): Long {
      val i = if (big) 1 else 0
      return STRIKES[i].map { began + it - FIRST[i] - now }.firstOrNull { it >= 0 } ?: 0
    }
  }

  private val dp = resources.displayMetrics.density
  private val swing = Swing(if (big) 1.2175 else 0.8971)
  private val travel = if (big) 1460f else 1320f
  private val echoes = ArrayDeque<Echo>()
  private var last = 0L

  /** Its size and where its top is when down, in pixels. */
  var size = 0f
  var rest = 0f
  /** What it hangs from: the view's middle and top, unless the camera is there. */
  var hookX = Float.NaN
  var hookY = 0f
  /** Moved this far from where it hangs, by the finger. */
  var pull = 0f
    set(value) {
      field = value
      invalidate()
    }
  /** 0 out of sight above, 1 down. */
  private var down = 0f
  /** How much of it is full of the accent, from the clapper up. */
  private var level = 0f
  private var move: ValueAnimator? = null

  private val hanging: Path
  private val corner: Path
  private val clapper: Path
  private val outline: Path = PathParser().parsePathString(BELL_OUTLINE).toPath().asAndroidPath()

  init {
    val mark = ImageVector.vectorResource(context.theme, resources, R.drawable.ic_mark).root.first() as VectorGroup
    val (a, b, c) = mark.map { (it as VectorPath).pathData.toPath().asAndroidPath() }
    hanging = a
    corner = b
    clapper = c
  }

  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }

  /** A push: three hits hard enough to hear. */
  fun ring() {
    if (!swing.moving) last = AnimationUtils.currentAnimationTimeMillis()
    swing.strike(25.0)
    invalidate()
  }

  suspend fun letDown(ms: Long) = slide(down, 1f, ms, OUT_SINE) { down = it }

  /** Back up, from wherever it is. */
  suspend fun takeUp() = slide(down, 0f, 600, IN_SINE) { down = it }

  suspend fun fillUp() = slide(0f, 1f, 420, null) { level = it }

  fun empty() {
    level = 0f
    invalidate()
  }

  /** One at a time: a new one takes over where the last one was. */
  private suspend fun slide(from: Float, to: Float, ms: Long, curve: PathInterpolator?, set: (Float) -> Unit) = suspendCancellableCoroutine<Unit> { next ->
    move?.cancel()
    move = ValueAnimator.ofFloat(from, to).apply {
      duration = ms
      if (curve != null) interpolator = curve
      addUpdateListener {
        set(it.animatedValue as Float)
        invalidate()
      }
      addListener(object : AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: Animator) {
          if (next.isActive) next.resume(Unit)
        }
      })
      start()
    }
  }

  private fun Paint.with(color: Color, alpha: Float = 1f, width: Float = 0f) = apply {
    this.color = color.copy(alpha = alpha).toArgb()
    strokeWidth = width
  }

  override fun onDraw(canvas: Canvas) {
    val now = AnimationUtils.currentAnimationTimeMillis()
    if (swing.moving) swing.move((now - last) / 1000.0).forEach { echoes += Echo(now, min(it, 1.3).toFloat()) }
    last = now
    echoes.removeAll { now - it.at >= travel }

    val unit = size / 100
    val x = if (hookX.isNaN()) width / 2f else hookX
    val top = -1.06f * size + (rest + 1.06f * size) * down + pull
    // A bell swings about its weight, so its ring gives to the other side.
    val give = -0.0022f * size * swing.angle * down
    val ink = SuzuColors.foreground
    val halo = SuzuColors.background
    if (top + HOOK * unit > hookY) canvas.drawLine(x, hookY, x + give, top + 0.04f * size, line.with(ink, 0.55f, dp))

    canvas.save()
    canvas.translate(x - size / 2 + give, top)
    canvas.scale(unit, unit)
    for (echo in echoes) {
      val gone = (now - echo.at) / travel
      val grown = 1.04f + 0.9f * echo.force * (1 - (1 - gone).pow(2.4f))
      val alpha = min(1f, echo.force) * 0.95f * (1 - gone).pow(1.25f)
      canvas.save()
      canvas.scale(grown, grown, 50f, 48f)
      canvas.drawPath(outline, line.with(halo, 0.45f * alpha, 3f * dp / unit / grown))
      canvas.drawPath(outline, line.with(ink, alpha, 1.2f * dp / unit / grown))
      canvas.restore()
    }

    // The dark behind it, so it reads over any app.
    canvas.save()
    canvas.rotate(swing.angle, 50f, HOOK)
    canvas.drawPath(outline, line.with(halo, 0.28f, 13f))
    canvas.drawPath(outline, line.with(halo, 0.4f, 6f))
    canvas.drawPath(outline, fill.with(halo))
    metal(canvas, ink) { canvas.drawPath(hanging, fill.with(it)) }
    metal(canvas, ink) { canvas.drawPath(corner, fill.with(it, 0.5f)) }
    canvas.restore()
    canvas.save()
    canvas.rotate(swing.clapperAngle, 50f, HOOK)
    canvas.drawPath(clapper, line.with(halo, 0.45f, 5f))
    metal(canvas, ink) { canvas.drawPath(clapper, fill.with(it)) }
    canvas.restore()
    canvas.restore()
    if (swing.moving || echoes.isNotEmpty()) postInvalidateOnAnimation()
  }

  /** Draws a piece in `ink` and, up to [level], in the accent. */
  private fun metal(canvas: Canvas, ink: Color, draw: (Color) -> Unit) {
    val surface = 101 - 102 * level
    if (level < 1) draw(ink)
    if (level > 0) {
      canvas.save()
      canvas.clipRect(-20f, surface, 120f, 120f)
      draw(SuzuColors.accent)
      canvas.restore()
    }
  }
}
