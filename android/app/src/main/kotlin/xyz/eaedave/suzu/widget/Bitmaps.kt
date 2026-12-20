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
 * around them and the "鈴 Month D" title are drawn here. Cached, so a redraw
 * sends the same bitmaps again.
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

  private fun blank(width: Int, height: Int) = createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1))

  /** Draws `glyph` centered in `box`, its ink filling `fill` of the box's height. */
  private fun Canvas.glyph(context: Context, glyph: String, box: RectF, fill: Float, color: Int) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(context, false); this.color = color; textSize = box.height() }
    val ink = Rect()
    paint.getTextBounds(glyph, 0, glyph.length, ink)
    paint.textSize *= box.height() * fill / max(1, max(ink.width(), ink.height()))
    paint.getTextBounds(glyph, 0, glyph.length, ink)
    drawText(glyph, box.centerX() - ink.exactCenterX(), box.centerY() - ink.exactCenterY(), paint)
  }

  /** A white glyph in a square `px` wide; Image tints it. */
  fun glyph(context: Context, glyph: String, px: Int): Bitmap = cached("g$glyph@$px") {
    blank(px, px).also { Canvas(it).glyph(context, glyph, RectF(0f, 0f, px.toFloat(), px.toFloat()), 0.86f, Color.WHITE) }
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

  /** A progress bar `fraction` full, stretched to its slot. */
  fun bar(fraction: Float, fill: Int, track: Int): Bitmap {
    val percent = (fraction.coerceIn(0f, 1f) * 100).toInt()
    return cached("r$percent:$fill:$track") {
      blank(400, 8).also { bitmap ->
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawRect(0f, 0f, 400f, 8f, paint.apply { color = track })
        canvas.drawRect(0f, 0f, 4f * percent, 8f, paint.apply { color = fill })
      }
    }
  }

  /** One line of bold text `px` tall, in the bundled font (the kanji falls back to the system's). */
  fun title(context: Context, text: String, px: Int, color: Int): Bitmap = cached("t$text@$px:$color") {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(context, true); this.color = color; textSize = px * 0.78f }
    val metrics = paint.fontMetrics
    blank(ceil(paint.measureText(text)).toInt(), px).also {
      Canvas(it).drawText(text, 0f, (px - metrics.descent - metrics.ascent) / 2, paint)
    }
  }
}
