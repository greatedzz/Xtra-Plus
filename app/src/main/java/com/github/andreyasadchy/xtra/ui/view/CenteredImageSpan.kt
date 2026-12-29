package com.github.andreyasadchy.xtra.ui.view

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Paint.FontMetricsInt
import android.graphics.drawable.Drawable
import android.text.style.ImageSpan
import android.view.View
import com.github.andreyasadchy.xtra.util.chat.EffectPainter
import kotlin.math.roundToInt


class CenteredImageSpan(
    drawable: Drawable,
    effects: List<String> = emptyList(),
    private val host: View? = null,
    animate: Boolean = true,
) : ImageSpan(drawable) {
    private val painter = if (effects.isEmpty()) null else EffectPainter(effects, animate)

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fontMetricsInt: FontMetricsInt?): Int {
        val drawable = drawable
        val rect = drawable.bounds
        if (fontMetricsInt != null) {
            val fmPaint = paint.fontMetricsInt
            val fontHeight = fmPaint.descent - fmPaint.ascent
            val drHeight = rect.bottom - rect.top
            val centerY = fmPaint.ascent + fontHeight / 2
            fontMetricsInt.ascent = centerY - drHeight / 2
            fontMetricsInt.top = fontMetricsInt.ascent
            fontMetricsInt.bottom = centerY + drHeight / 2
            fontMetricsInt.descent = fontMetricsInt.bottom
        }
        return (rect.right * (painter?.space ?: 1f)).roundToInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val drawable = drawable
        canvas.save()
        val fmPaint = paint.fontMetricsInt
        val fontHeight = fmPaint.descent - fmPaint.ascent
        val centerY = y + fmPaint.descent - fontHeight / 2
        val transY = centerY - (drawable.bounds.bottom - drawable.bounds.top) / 2
        val extra = drawable.bounds.width() * ((painter?.space ?: 1f) - 1f)
        canvas.translate(x + extra / 2f, transY.toFloat())
        if (painter != null && host != null) {
            painter.draw(canvas, host, drawable.bounds.width().toFloat(), drawable.bounds.height().toFloat()) {
                drawable.draw(canvas)
            }
        } else drawable.draw(canvas)
        canvas.restore()
    }
}