package com.github.andreyasadchy.xtra.util.chat

import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.util.Diagnostics
import com.github.andreyasadchy.xtra.util.EmoteProxy
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ReplacementSpan
import android.text.style.URLSpan
import android.view.View
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.core.graphics.withTranslation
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
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.ui.view.ChatMessageTextView
import com.github.andreyasadchy.xtra.ui.chat.InlineMediaLayout
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.math.roundToInt

private val decoders = Semaphore(3)
private val downloads by lazy {
    val app = XtraApp.INSTANCE
    val prefs = app.prefs()
    PreviewDownloads(EmoteProxy.factory(previewClient().build()), app.cacheDir) {
        prefs.getBoolean(C.CHAT_UNLIMITED_PREVIEWS, false)
    }
}

// Only encoded bytes from the restricted downloader reach Coil/Glide, never a chat URL.
internal fun previewFormat(bytes: ByteArray): String? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    return checkedType(bounds, bytes)
}

private fun checkedType(bounds: BitmapFactory.Options, header: ByteArray): String? {
    if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return null
    val type = bounds.outMimeType
    val animatedWebP = type == "image/webp" && header.size > 20 &&
            header[15] == 'X'.code.toByte() && header[20].toInt() and 2 != 0
    val limit = when (type) {
        "image/gif" -> 1920 * 1080
        "image/webp" -> if (animatedWebP) 1_048_576 else 6_000_000
        "image/jpeg", "image/png", "image/avif" -> 6_000_000
        else -> return null
    }
    return type.takeIf { bounds.outWidth * bounds.outHeight <= limit }
}

// Inspect a mapped file without copying the entire body into a ByteArray.
private fun previewFormat(buffer: ByteBuffer): String? {
    val input = buffer.duplicate()
    val header = ByteArray(21)
    input.duplicate().get(header)
    val stream = object : InputStream() {
        override fun read() = if (input.hasRemaining()) input.get().toInt() and 255 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!input.hasRemaining()) return -1
            val count = minOf(len, input.remaining())
            input.get(b, off, count)
            return count
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeStream(stream, null, bounds)
    return checkedType(bounds, header)
}

internal class PreviewRow @JvmOverloads constructor(
    private val view: TextView,
    private val store: PreviewDownloads = downloads
) :
    View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    private val visibleRect = Rect()
    private var observer: ViewTreeObserver? = null
    private var visible = false
    private val autoLink = view.autoLinkMask
    private val spans = mutableListOf<PreviewSpan>()
    private var current: SpannableStringBuilder? = null

    internal val readyCount get() = spans.count { it.ready }
    internal val posterCount get() = spans.count { it.hasPoster }
    internal val runningCount get() = spans.count { it.running }
    internal val busy get() = spans.any { it.busy }

    fun owns(text: SpannableStringBuilder) = current === text

    fun clear() {
        current = null
        if (spans.isEmpty()) return
        (view as? ChatMessageTextView)?.inlineMedia = null
        view.removeOnAttachStateChangeListener(this)
        stopTracking()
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
            val preset = if (link.emote) null else ChatImageSize.read(view.context)
            val height = preset?.heightPx(view.resources.displayMetrics.density, gifSize)
                ?: emoteSize.coerceAtLeast(1) * (if (link.sevenTV) 3 else 1)
            val preview = PreviewSpan(view, store, link, preset, height, library, animate, ::restoreLink)
            // Preserve the URLSpan and all original offsets, including adjacent Twitch emotes.
            text.setSpan(preview, start, end, SPAN_EXCLUSIVE_EXCLUSIVE)
            spans.add(preview)
        }
        if (spans.isNotEmpty()) {
            updateInlineLayout(text)
            // TextView's automatic Linkify pass would replace URLSpans and truncate fragments.
            view.autoLinkMask = 0
            view.addOnAttachStateChangeListener(this)
            if (view.isAttachedToWindow) onViewAttachedToWindow(view)
        }
    }

    private fun updateInlineLayout(text: SpannableStringBuilder) {
        if (view !is ChatMessageTextView) return
        val inline = spans.filter { it.preset == ChatImageSize.MEDIUM && text.getSpanStart(it) >= 0 }
            .sortedBy(text::getSpanStart)
        view.inlineMedia = if (inline.isEmpty()) null else InlineMediaLayout(text, inline, ChatImageSize.MEDIUM)
    }

    private fun restoreLink(span: PreviewSpan) {
        val text = current ?: return
        if (text.getSpanStart(span) < 0) return // The holder may already belong to a different message.
        text.removeSpan(span)
        updateInlineLayout(text)
        // TextView copies the spans. Rebind so the original URLSpan wraps at normal text height.
        view.text = text
    }

    override fun onViewAttachedToWindow(v: View) {
        if (observer != null) return
        // RecyclerView can keep rows attached outside the viewport. Wait for final
        // layout before starting any transfer, including when a holder is rebound.
        observer = v.viewTreeObserver.also { it.addOnPreDrawListener(this) }
    }

    override fun onPreDraw(): Boolean {
        if (observer == null) return true
        val nowVisible = view.windowVisibility == View.VISIBLE && view.isShown &&
                view.getLocalVisibleRect(visibleRect) && !visibleRect.isEmpty
        if (nowVisible != visible) {
            visible = nowVisible
            spans.forEach { if (visible) it.load() else it.release() }
        }
        return true
    }

    override fun onViewDetachedFromWindow(v: View) = stopTracking()

    private fun stopTracking() {
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        observer = null
        visible = false
        spans.forEach { it.release() }
    }
}

// Successful downloads only repaint the view. Failed Discord and Kappa links revert to ordinary text.
private class PreviewSpan(
    private val view: TextView,
    private val store: PreviewDownloads,
    private val link: PreviewLink,
    val preset: ChatImageSize?,
    private val height: Int,
    private val library: String?,
    private val animate: Boolean,
    private val restoreLink: (PreviewSpan) -> Unit
) : ReplacementSpan(), Drawable.Callback, InlineMediaLayout.InlinePreview {
    override var inlineWidth: Int? = null
    private var width = if (link.emote) height else height * 2
    private var image: Drawable? = null
    private var loading = false
    private var restored = false
    private var poster: Drawable? = null
    private var unavailable = false
    private var progressLabel: String? = null
    val ready get() = image != null
    val hasPoster get() = poster != null
    val running get() = (image as? Animatable)?.isRunning == true
    val busy get() = loading
    private var job: Job? = null
    private var target: CustomTarget<Drawable>? = null

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        val content = (view as? ChatMessageTextView)?.messageWidth?.takeIf { it > 0 }
            ?: (view.width - view.compoundPaddingLeft - view.compoundPaddingRight)
        if (content > 0) width = inlineWidth ?: preset?.widthPx(content, height) ?: minOf(height, content)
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
        val drawable = image ?: poster
        if (drawable == null) {
            val url = text.subSequence(start, end).toString()
            val label = if (!loading && unavailable) {
                view.context.getString(R.string.plus_file_unavailable)
            } else if (loading && url.substringBefore('?').substringBefore('#').endsWith(".gif", ignoreCase = true)) {
                progressLabel ?: "GIF…"
            } else {
                url
            }
            val fitted = TextUtils.ellipsize(label, TextPaint(paint), width.toFloat(), TextUtils.TruncateAt.MIDDLE)
            canvas.drawText(fitted.toString(), x, y.toFloat(), paint)
            return
        }
        val scale = minOf(width.toFloat() / drawable.intrinsicWidth, height.toFloat() / drawable.intrinsicHeight)
        val w = (drawable.intrinsicWidth * scale).roundToInt().coerceAtLeast(1)
        val h = (drawable.intrinsicHeight * scale).roundToInt().coerceAtLeast(1)
        drawable.setBounds(0, 0, w, h)
        canvas.withTranslation(x + (width - w) / 2f, y + (paint.ascent() + paint.descent() - h) / 2f) {
            drawable.draw(this)
        }
    }

    fun load() {
        if (job != null || restored) return
        job = view.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
            loading = true
            view.invalidate()
            try {
                withTimeoutOrNull(95_000L) {
                    for (source in link.sources) {
                        val drawable = try {
                            val data = download(source) ?: continue
                            decoders.withPermit {
                                when (data) {
                                    is PreviewData.Small -> {
                                        val type = withContext(Dispatchers.Default) { previewFormat(data.bytes) }
                                        type?.let { decode(data, it) }
                                    }
                                    is PreviewData.Mapped -> decodeMapped(data.buffer)
                                }
                            } ?: run {
                                store.discard(source, data)
                                Diagnostics.record(Diagnostics.Event.PREVIEW_DECODE_ERROR)
                                null
                            } ?: continue
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            Diagnostics.record(Diagnostics.Event.PREVIEW_DECODE_ERROR)
                            continue
                        }
                        ensureActive()
                        if (drawable.intrinsicWidth <= 0 || drawable.intrinsicHeight <= 0) continue
                        Diagnostics.record(Diagnostics.Event.PREVIEW_SHOWN)
                        image = drawable
                        drawable.callback = this@PreviewSpan
                        if (drawable is Animatable) {
                            if (animate) drawable.start() else drawable.stop()
                        }
                        break
                    }
                }
            } finally {
                if (isActive) {
                    poster = null
                    progressLabel = null
                    loading = false
                    if (image == null && link.restoreOnFailure) {
                        restored = true
                        restoreLink(this@PreviewSpan)
                    } else {
                        view.invalidate()
                    }
                }
            }
        }
    }

    private suspend fun download(source: String): PreviewData? = coroutineScope {
        var monitor: Job? = null
        var observed: PreviewTransfer? = null
        try {
            val result = store.get(source) { transfer ->
                observed = transfer
                monitor = launch {
                    // Short transfers and cache hits should never need a second decode.
                    delay(300)
                    while (isActive) {
                        val frame = transfer.firstFrame
                        if (frame != null) {
                            if (Build.VERSION.SDK_INT >= 28) showFirstFrame(frame)
                            break
                        }
                        val bytes = transfer.received
                        val total = transfer.total
                        val next = when {
                            bytes <= 0 -> null
                            total > 0 -> "GIF ${(bytes * 100 / total).coerceAtMost(99)}%"
                            else -> "GIF ${bytes / 1024} KiB"
                        }
                        if (progressLabel != next) {
                            progressLabel = next
                            view.invalidate()
                        }
                        delay(300)
                    }
                }
            }
            ensureActive()
            unavailable = result == null && observed?.unavailable == true
            result
        } finally {
            monitor?.cancel()
        }
    }

    @androidx.annotation.RequiresApi(28)
    private suspend fun showFirstFrame(bytes: ByteArray) {
        try {
            val drawable = decoders.withPermit {
                if (withContext(Dispatchers.Default) { previewFormat(bytes) } != "image/gif") return
                decodePlatform(ByteBuffer.wrap(bytes), width, "image/gif")
            }
            if (drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
                poster = drawable
                Diagnostics.record(Diagnostics.Event.PREVIEW_FRAME, bytes.size.toLong())
                view.invalidate()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A partial preview is optional. Continue receiving the full animation.
        }
    }

    private suspend fun decodeMapped(buffer: ByteBuffer): Drawable? {
        val maxWidth = width
        val type = withContext(Dispatchers.Default) { previewFormat(buffer) } ?: return null
        // Platform decoding accepts a direct buffer. Some library fetchers otherwise
        // copy the whole file, and Glide hashes the ByteBuffer on the UI thread.
        if (Build.VERSION.SDK_INT < 28) return decodeGlide(buffer.duplicate(), maxWidth)
        return decodePlatform(buffer.duplicate(), maxWidth, type)
    }

    @androidx.annotation.RequiresApi(28)
    private suspend fun decodePlatform(buffer: ByteBuffer, maxWidth: Int, type: String): Drawable =
        withContext(Dispatchers.IO) {
            val source = ImageDecoder.createSource(buffer)
            ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                require(info.mimeType == type)
                val size = info.size
                val scale = minOf(1f, maxWidth.toFloat() / size.width, height.toFloat() / size.height)
                if (type == "image/gif") {
                    // An even stride repeatedly picks the same colour from an ordered
                    // dither pattern. Use an odd stride, then fit the drawable in draw().
                    val sample = (1f / scale).toInt().coerceAtLeast(1)
                    decoder.setTargetSampleSize(if (sample % 2 == 0) sample - 1 else sample)
                } else {
                    decoder.setTargetSize(
                        (size.width * scale).roundToInt().coerceAtLeast(1),
                        (size.height * scale).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        }

    private suspend fun decode(data: PreviewData.Small, type: String): Drawable? {
        val still = type == "image/jpeg" || type == "image/png"
        val context = view.context.applicationContext
        val maxWidth = width
        if (type == "image/gif" && Build.VERSION.SDK_INT >= 28) {
            try {
                return decodePlatform(ByteBuffer.wrap(data.bytes), maxWidth, type)
            } catch (_: java.io.IOException) {
                // Some GIF encoders require the library decoder.
            }
        }
        val preferCoil = library == "0" || (library == "1" && type != "image/webp")
        if (!preferCoil) {
            val result = decodeGlide(data.bytes, maxWidth, still)
            // A missing native WebP decoder should not prevent platform decoding.
            if (result != null || type != "image/webp") return result
        }
        val request = ImageRequest.Builder(context).data(data.bytes).size(maxWidth, height)
            .apply {
                if (still) memoryCacheKey("chat-preview-${data.id}-$maxWidth-$height")
                else memoryCachePolicy(CachePolicy.DISABLED)
            }
            .diskCachePolicy(CachePolicy.DISABLED).build()
        return (context.imageLoader.execute(request) as? SuccessResult)?.image?.asDrawable(view.resources)
    }

    private suspend fun decodeGlide(model: Any, maxWidth: Int, still: Boolean = false): Drawable? {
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
            manager.load(model).fitCenter().skipMemoryCache(!still).diskCacheStrategy(DiskCacheStrategy.NONE).into(receiver)
        }
    }

    fun release() {
        job?.cancel()
        job = null
        unavailable = false
        poster = null
        progressLabel = null
        loading = false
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
