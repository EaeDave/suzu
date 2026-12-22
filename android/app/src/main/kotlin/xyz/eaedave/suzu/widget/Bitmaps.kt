package xyz.eaedave.suzu.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.LruCache
import androidx.core.graphics.createBitmap
import kotlin.math.ceil
import kotlin.math.max
import xyz.eaedave.suzu.R

/**
 * Glance draws text only in system fonts: the Nerd Font's icons, the boxes
 * around them and the "Month D" title with the mark are drawn here. Cached, so a redraw
 * sends the same bitmaps again. One-color drawings are alpha masks (1 byte a
 * pixel instead of 4) that Image tints: every update carries them to the
 * launcher, and the title alone was ~380 KB in color.
 */
internal object Bitmaps {
  private val cache = LruCache<String, Bitmap>(128)
  private var regular: Typeface? = null
  private var bold: Typeface? = null

  private fun font(context: Context, heavy: Boolean): Typeface = if (heavy) {
    bold ?: context.resources.getFont(R.font.jetbrains_mono_nerd_bold).also { bold = it }
  } else {
    regular ?: context.resources.getFont(R.font.jetbrains_mono_nerd).also { regular = it }
  }

  private fun cached(key: String, draw: () -> Bitmap): Bitmap = cache.get(key) ?: draw().also { cache.put(key, it) }

  private fun blank(width: Int, height: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888) =
    createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), config)

  /** Draws `glyph` centered in `box`, its ink filling `fill` of the box's height. */
  private fun Canvas.glyph(context: Context, glyph: String, box: RectF, fill: Float, color: Int) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(context, false); this.color = color; textSize = box.height() }
    val ink = Rect()
    paint.getTextBounds(glyph, 0, glyph.length, ink)
    paint.textSize *= box.height() * fill / max(1, max(ink.width(), ink.height()))
    paint.getTextBounds(glyph, 0, glyph.length, ink)
    drawText(glyph, box.centerX() - ink.exactCenterX(), box.centerY() - ink.exactCenterY(), paint)
  }

  /**
   * A glyph's mask in a square `px` wide, `alpha` (0-255) see-through; Image
   * tints it with an opaque color, since a see-through tint on a mask darkens
   * instead of fading (the filter is SRC_ATOP).
   */
  fun glyph(context: Context, glyph: String, px: Int, alpha: Int): Bitmap = cached("g$glyph@$px:$alpha") {
    blank(px, px, Bitmap.Config.ALPHA_8).also {
      Canvas(it).glyph(context, glyph, RectF(0f, 0f, px.toFloat(), px.toFloat()), 0.86f, Color.argb(alpha, 255, 255, 255))
    }
  }

  /** A notice's large icon: the glyph in the foreground on a background-colored disc, readable on a light or dark shade. */
  fun badge(context: Context, glyph: String, px: Int, disc: Int, ink: Int): Bitmap = cached("n$glyph@$px:$disc:$ink") {
    blank(px, px).also { bitmap ->
      val canvas = Canvas(bitmap)
      canvas.drawCircle(px / 2f, px / 2f, px / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = disc })
      val inset = px * 0.22f
      canvas.glyph(context, glyph, RectF(inset, inset, px - inset, px - inset), 0.9f, ink)
    }
  }

  /** A square box (a checkbox, the habit button): optional fill, outline and glyph. */
  fun box(context: Context, px: Int, fill: Int, stroke: Int, glyph: String?, glyphColor: Int): Bitmap =
    cached("b$px:$fill:$stroke:$glyph:$glyphColor") {
      blank(px, px).also { bitmap ->
        val canvas = Canvas(bitmap)
        val line = max(2f, px / 14f)
        val rect = RectF(line / 2, line / 2, px - line / 2, px - line / 2)
        val radius = px / 10f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (Color.alpha(fill) > 0) canvas.drawRoundRect(rect, radius, radius, paint.apply { style = Paint.Style.FILL; color = fill })
        if (Color.alpha(stroke) > 0) canvas.drawRoundRect(rect, radius, radius, paint.apply { style = Paint.Style.STROKE; strokeWidth = line; color = stroke })
        if (glyph != null) canvas.glyph(context, glyph, rect, 0.5f, glyphColor)
      }
    }

  /** A progress bar `fraction` full, stretched to its slot: one pixel tall, since every column is one color. */
  fun bar(fraction: Float, fill: Int, track: Int): Bitmap {
    val percent = (fraction.coerceIn(0f, 1f) * 100).toInt()
    return cached("r$percent:$fill:$track") {
      blank(400, 1).also { bitmap ->
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawRect(0f, 0f, 400f, 1f, paint.apply { color = track })
        canvas.drawRect(0f, 0f, 4f * percent, 1f, paint.apply { color = fill })
      }
    }
  }

  /** The mask of Suzu's mark and one line of bold text, `px` tall, in the bundled font; Image tints it. */
  fun title(context: Context, text: String, px: Int): Bitmap = cached("t$text@$px") {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(context, true); color = Color.WHITE; textSize = px * 0.78f }
    val metrics = paint.fontMetrics
    val baseline = (px - metrics.descent - metrics.ascent) / 2
    // The mark stands on the baseline, a little taller than the digits, as in the panel.
    val mark = (px * 0.78f).toInt()
    val left = mark + px / 4
    blank(left + ceil(paint.measureText(text)).toInt(), px, Bitmap.Config.ALPHA_8).also {
      val canvas = Canvas(it)
      val bottom = (baseline + px * 0.07f).toInt()
      context.getDrawable(R.drawable.ic_mark)!!.run {
        setBounds(0, bottom - mark, mark, bottom)
        draw(canvas)
      }
      canvas.drawText(text, left.toFloat(), baseline, paint)
    }
  }
}
