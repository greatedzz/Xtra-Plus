package com.github.andreyasadchy.xtra.util.chat

import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View

/** A layer owns the callbacks of all its children. Forward frame updates to the chat row. */
internal class EmoteLayers(parts: Array<Drawable>, host: View) : LayerDrawable(parts) {
    // Drawable.setCallback keeps a weak reference. Keep the bridge alive for the life of this span.
    private val frames = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) = host.invalidate()

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            host.postDelayed(what, (`when` - SystemClock.uptimeMillis()).coerceAtLeast(0L))
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            host.removeCallbacks(what)
        }
    }

    init {
        val width = parts.maxOf { it.bounds.width() }
        val height = parts.maxOf { it.bounds.height() }
        for (i in parts.indices) {
            val size = parts[i].bounds
            setLayerSize(i, size.width(), size.height())
            setLayerGravity(i, Gravity.CENTER)
        }
        setBounds(0, 0, width, height)
        callback = frames
    }
}
