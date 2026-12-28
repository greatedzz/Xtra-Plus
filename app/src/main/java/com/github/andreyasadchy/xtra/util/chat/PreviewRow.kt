package com.github.andreyasadchy.xtra.util.chat

import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ReplacementSpan
import android.text.style.URLSpan
import android.view.View
import android.widget.TextView
import androidx.core.text.getSpans
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.roundToInt

private val downloads by lazy { PreviewDownloads(previewClient().build()) }

// Only encoded bytes from the restricted downloader reach Coil/Glide, never a chat URL.
internal fun previewFormat(bytes: ByteArray): String? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return null
    val pixels = bounds.outWidth * bounds.outHeight
    val type = bounds.outMimeType
    val limit = when (type) {
        "image/gif" -> 1_048_576
        "image/webp" -> if (bytes.size > 20 && bytes[15] == 'X'.code.toByte() && bytes[20].toInt() and 2 != 0) 1_048_576 else 6_000_000
        "image/jpeg", "image/png", "image/avif" -> 6_000_000
        else -> return null
    }
    return type.takeIf { pixels <= limit }
}

internal class PreviewRow(private val view: TextView) : View.OnAttachStateChangeListener {
    private val autoLink = view.autoLinkMask
    private val spans = mutableListOf<PreviewSpan>()
    private var current: SpannableStringBuilder? = null

    fun owns(text: SpannableStringBuilder) = current === text

    fun clear() {
        current = null
        if (spans.isEmpty()) return
        view.removeOnAttachStateChangeListener(this)
        spans.forEach { it.release() }
        spans.clear()
        view.autoLinkMask = autoLink
    }

    fun bind(text: SpannableStringBuilder, enabled: Boolean, library: String?, emoteSize: Int, gifSize: Int, animate: Boolean) {
        current = text
        if (!enabled) return
        for (span in text.getSpans<URLSpan>()) {
            val start = text.getSpanStart(span)
            val end = text.getSpanEnd(span)
            val link = PreviewLink.parse(text.substring(start, end)) ?: continue
            val height = if (link.emote) emoteSize else gifSize
            val preview = PreviewSpan(view, link, height.coerceIn(1, 512), library, animate)
            // Preserve the URLSpan and all original offsets, including adjacent Twitch emotes.
            text.setSpan(preview, start, end, SPAN_EXCLUSIVE_EXCLUSIVE)
            spans.add(preview)
        }
        if (spans.isNotEmpty()) {
            // TextView's automatic Linkify pass would replace URLSpans and truncate fragments.
            view.autoLinkMask = 0
            view.addOnAttachStateChangeListener(this)
            if (view.isAttachedToWindow) onViewAttachedToWindow(view)
        }
    }

    override fun onViewAttachedToWindow(v: View) = spans.forEach { it.load() }
    override fun onViewDetachedFromWindow(v: View) = spans.forEach { it.release() }
}

// Keep fixed line metrics, even on failure. Only repaint the view when a frame arrives.
private class PreviewSpan(
    private val view: TextView,
    private val link: PreviewLink,
    private val height: Int,
    private val library: String?,
    private val animate: Boolean
) : ReplacementSpan(), Drawable.Callback {
    private var width = height
    private var image: Drawable? = null
    private var job: Job? = null
    private var target: CustomTarget<Drawable>? = null

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        val available = (view.parent as? View)?.width?.takeIf { it > 0 } ?: view.resources.displayMetrics.widthPixels
        width = minOf(if (link.emote) height else height * 2, (available - view.paddingLeft - view.paddingRight).coerceAtLeast(1))
        if (fm != null) {
            paint.getFontMetricsInt(fm)
            val center = (fm.ascent + fm.descent) / 2
            fm.ascent = minOf(fm.ascent, center - height / 2)
            fm.descent = maxOf(fm.descent, center + (height + 1) / 2)
            fm.top = minOf(fm.top, fm.ascent)
            fm.bottom = maxOf(fm.bottom, fm.descent)
        }
        return width
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val drawable = image
        if (drawable == null) {
            val label = TextUtils.ellipsize(text.toString().substring(start, end), TextPaint(paint), width.toFloat(), TextUtils.TruncateAt.MIDDLE)
            canvas.drawText(label.toString(), x, y.toFloat(), paint)
            return
        }
        val scale = minOf(width.toFloat() / drawable.intrinsicWidth, height.toFloat() / drawable.intrinsicHeight)
        val w = (drawable.intrinsicWidth * scale).roundToInt().coerceAtLeast(1)
        val h = (drawable.intrinsicHeight * scale).roundToInt().coerceAtLeast(1)
        drawable.setBounds(0, 0, w, h)
        val save = canvas.save()
        canvas.translate(x + (width - w) / 2f, y + (paint.ascent() + paint.descent() - h) / 2f)
        drawable.draw(canvas)
        canvas.restoreToCount(save)
    }

    fun load() {
        if (job != null) return
        job = view.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
            withTimeoutOrNull(15_000) {
                for (source in link.sources) {
                    val drawable = try {
                        val bytes = downloads.get(source) ?: continue
                        val type = withContext(Dispatchers.Default) { previewFormat(bytes) } ?: continue
                        decode(bytes, type) ?: continue
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        continue
                    }
                    ensureActive()
                    if (drawable.intrinsicWidth <= 0 || drawable.intrinsicHeight <= 0) continue
                    image = drawable
                    drawable.callback = this@PreviewSpan
                    if (drawable is Animatable) {
                        if (animate) drawable.start() else drawable.stop()
                    }
                    view.invalidate()
                    break
                }
            }
        }
    }

    private suspend fun decode(bytes: ByteArray, type: String): Drawable? {
        val context = view.context.applicationContext
        val maxWidth = if (link.emote) height else height * 2
        val preferCoil = library == "0" || (library == "1" && type != "image/webp")
        if (!preferCoil) {
            val result = decodeGlide(bytes, maxWidth)
            // A missing native WebP decoder should not prevent platform decoding.
            if (result != null || type != "image/webp") return result
        }
        val request = ImageRequest.Builder(context).data(bytes).size(maxWidth, height)
            .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
        return (context.imageLoader.execute(request) as? SuccessResult)?.image?.asDrawable(view.resources)
    }

    private suspend fun decodeGlide(bytes: ByteArray, maxWidth: Int): Drawable? {
        val context = view.context.applicationContext
        return suspendCancellableCoroutine { continuation ->
            val manager = Glide.with(context)
            target?.let { manager.clear(it) }
            val receiver = object : CustomTarget<Drawable>(maxWidth, height) {
                override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
                    if (continuation.isActive) continuation.resume(resource)
                }
                override fun onLoadFailed(errorDrawable: Drawable?) {
                    if (continuation.isActive) continuation.resume(null)
                }
                override fun onLoadCleared(placeholder: Drawable?) = Unit
            }
            target = receiver
            continuation.invokeOnCancellation { manager.clear(receiver) }
            manager.load(bytes).fitCenter().skipMemoryCache(true).diskCacheStrategy(DiskCacheStrategy.NONE).into(receiver)
        }
    }

    fun release() {
        job?.cancel()
        job = null
        (image as? Animatable)?.stop()
        image?.let {
            it.callback = null
            view.handler?.removeCallbacksAndMessages(it)
        }
        image = null
        target?.let { Glide.with(view.context.applicationContext).clear(it) }
        target = null
    }

    override fun invalidateDrawable(who: Drawable) = view.invalidate()
    override fun scheduleDrawable(who: Drawable, what: Runnable, time: Long) {
        view.handler?.postAtTime(what, who, time)
    }
    override fun unscheduleDrawable(who: Drawable, what: Runnable) {
        view.handler?.removeCallbacks(what, who)
    }
}
