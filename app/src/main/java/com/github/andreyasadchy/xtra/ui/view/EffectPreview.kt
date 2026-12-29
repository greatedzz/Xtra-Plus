package com.github.andreyasadchy.xtra.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.appcompat.widget.AppCompatImageView
import com.github.andreyasadchy.xtra.util.chat.EffectPainter

/** Each source has one attached loader target. All options reuse the same frames. */
class EffectPreview(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    internal var onFrame: (() -> Unit)? = null
    internal var painter: EffectPainter? = null
        set(value) {
            field = value
            invalidate()
        }

    internal fun addSource(): ImageView {
        val image = object : AppCompatImageView(context) {
            override fun setImageDrawable(drawable: Drawable?) {
                super.setImageDrawable(drawable)
                frameChanged()
            }

            override fun invalidateDrawable(dr: Drawable) {
                super.invalidateDrawable(dr)
                if (dr === drawable) frameChanged()
            }
        }
        image.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        return image
    }

    private fun frameChanged() {
        invalidate()
        onFrame?.invoke()
    }

    private fun layer(index: Int) = (getChildAt(index) as ImageView).drawable

    override fun dispatchDraw(canvas: Canvas) {
        drawStack(canvas, this, painter, null, false)
    }

    internal fun drawStack(canvas: Canvas, target: View, effect: EffectPainter?, fallback: Drawable?, tight: Boolean) {
        // Match chat geometry: equal heights, original aspect ratios and common center.
        val count = if (childCount > 0 && layer(0) != null) childCount else 0
        if (count == 0 && fallback == null) return
        fun image(index: Int) = if (count == 0) fallback else layer(index)
        val layers = maxOf(1, count)
        var ratio = 0f
        for (i in 0 until layers) {
            val bounds = image(i)?.bounds ?: continue
            if (!bounds.isEmpty) ratio = maxOf(ratio, bounds.width().toFloat() / bounds.height())
        }
        if (ratio == 0f) return
        val budget = target.width * (if (tight) .48f else .92f) / (effect?.space ?: 1f).coerceAtLeast(1f)
        val h = minOf(target.height * .70f, budget / ratio)
        val w = h * ratio
        val save = canvas.save()
        canvas.translate((target.width - w) / 2f, (target.height - h) / 2f)
        if (tight) canvas.translate(-w * .375f, 0f)
        fun render() {
            for (i in 0 until layers) {
                val drawable = image(i) ?: continue
                val bounds = drawable.bounds
                if (bounds.isEmpty) continue
                val scale = h / bounds.height()
                val part = canvas.save()
                canvas.translate((w - scale * bounds.width()) / 2f, 0f)
                canvas.scale(scale, scale)
                canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
                drawable.draw(canvas)
                canvas.restoreToCount(part)
            }
        }
        if (effect == null) render() else effect.draw(canvas, target, w, h) {
            render()
            if (tight) {
                canvas.translate(w * .75f, 0f)
                render()
            }
        }
        canvas.restoreToCount(save)
    }
}

class EffectSample(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    internal var source: EffectPreview? = null
    internal var example: Drawable? = null
    internal var painter: EffectPainter? = null
    internal var tight = false

    override fun onDraw(canvas: Canvas) {
        source?.drawStack(canvas, this, painter, example, tight)
    }
}
