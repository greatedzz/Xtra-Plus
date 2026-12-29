package com.github.andreyasadchy.xtra.ui.view

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import com.github.andreyasadchy.xtra.util.chat.EffectPainter

class EffectPreview(context: Context, attrs: AttributeSet?) : AppCompatImageView(context, attrs) {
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
