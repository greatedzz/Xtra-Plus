package com.github.andreyasadchy.xtra.ui.view

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import com.github.andreyasadchy.xtra.util.chat.EffectPainter

class EffectPreview(context: Context, attrs: AttributeSet?) : AppCompatImageView(context, attrs) {
    internal var onFrame: (() -> Unit)? = null

    override fun setImageDrawable(drawable: android.graphics.drawable.Drawable?) {
        super.setImageDrawable(drawable)
        onFrame?.invoke()
    }

    override fun invalidateDrawable(dr: android.graphics.drawable.Drawable) {
        super.invalidateDrawable(dr)
        if (dr === drawable) onFrame?.invoke()
    }

    internal var painter: EffectPainter? = null
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val active = painter
        if (drawable == null || active == null) super.onDraw(canvas)
        else active.draw(canvas, this, width.toFloat(), height.toFloat()) { super.onDraw(canvas) }
    }
}

/** Samples draw the loaded image without changing its bounds, callback or animation state. */
class EffectSample(context: Context, attrs: AttributeSet?) : android.view.View(context, attrs) {
    internal var source: EffectPreview? = null
    internal var example: android.graphics.drawable.Drawable? = null
    internal var painter: EffectPainter? = null
    internal var tight = false

    override fun onDraw(canvas: Canvas) {
        val image = source?.drawable ?: example ?: return
        val bounds = image.bounds
        if (bounds.isEmpty) return
        val factor = minOf(
            width * (if (tight) .48f else .92f) / (painter?.space ?: 1f).coerceAtLeast(1f) / bounds.width(),
            height * .70f / bounds.height()
        )
        val w = bounds.width() * factor
        val h = bounds.height() * factor
        val save = canvas.save()
        canvas.translate((width - w) / 2f, (height - h) / 2f)
        if (tight) canvas.translate(-w * .375f, 0f)
        painter?.draw(canvas, this, w, h) {
            canvas.scale(factor, factor)
            canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
            image.draw(canvas)
            if (tight) {
                canvas.translate(bounds.width() * .75f, 0f)
                image.draw(canvas)
            }
        }
        canvas.restoreToCount(save)
    }
}
