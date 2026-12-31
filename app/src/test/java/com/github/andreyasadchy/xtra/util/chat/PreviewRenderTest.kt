package com.github.andreyasadchy.xtra.util.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Point
import android.graphics.Rect
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.text.style.URLSpan
import android.view.View.MeasureSpec
import android.widget.TextView
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import okio.source
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = XtraApp::class, manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewRenderTest : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)

    @Before fun start() { lifecycle.currentState = Lifecycle.State.RESUMED }
    @After fun stop() { lifecycle.currentState = Lifecycle.State.DESTROYED }

    private fun store(body: (String) -> ResponseBody) = PreviewDownloads(
        previewClient().addInterceptor { chain ->
            val request = chain.request()
            val payload = body(request.url.toString())
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                .apply { payload.contentType()?.let { header("Content-Type", it.toString()) } }
                .body(payload).build()
        }.build()
    )

    private inner class Row(store: PreviewDownloads, val url: String, mode: String, animate: Boolean, viewer: Int) {
        val view = object : TextView(RuntimeEnvironment.getApplication()) {
            override fun getWindowVisibility() = VISIBLE
            override fun isShown() = true
            override fun getGlobalVisibleRect(rect: Rect, offset: Point?): Boolean {
                rect.set(0, 0, 800, 400)
                return true
            }
        }
        val preview = PreviewRow(view, store)
        val text = SpannableStringBuilder("Viewer$viewer: ").apply {
            append(url, URLSpan(url), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        init {
            view.setViewTreeLifecycleOwner(this@PreviewRenderTest)
            preview.bind(text, true, mode, 44, 128, animate)
            view.text = text
            preview.onViewAttachedToWindow(view)
            preview.onPreDraw()
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
        do {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(15))
            if (condition()) return
            Thread.sleep(6)
        } while (System.nanoTime() < deadline)
        fail("Timed out waiting for preview")
    }

    @Test fun unavailableFilesStayClickableAndReloadWhenRowReturns() {
        for (url in listOf("https://litter.catbox.moe/msol3h.jpg", "https://s13.gifyu.com/images/blWSI.gif")) {
            val requests = AtomicInteger()
            val outage = java.util.concurrent.atomic.AtomicBoolean(true)
            val client = previewClient().addInterceptor { chain ->
                requests.incrementAndGet()
                val code = if (!outage.get()) 200 else if (url.contains("litter.catbox.moe")) 404 else 502
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(code).message("test")
                    .body(PreviewFixtures.samples[1].toResponseBody()).build()
            }.build()
            val row = Row(PreviewDownloads(client), url, "0", true, 1)
            await { !row.preview.busy }
            assertEquals(0, row.preview.readyCount)
            val expected = if (url.contains("litter.catbox.moe")) 1 else 2
            assertEquals(expected, requests.get())
            val visible = row.view.text as Spanned
            assertEquals(url, visible.getSpans(0, visible.length, URLSpan::class.java).single().url)
            assertEquals("Viewer1: $url", visible.toString())
            // Drawing the unavailable label must work even before a second bind.
            val span = visible.getSpans(0, visible.length, ReplacementSpan::class.java).single()
            span.draw(Canvas(Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)),
                visible, visible.getSpanStart(span), visible.length, 0f, 0, 100, 200, row.view.paint)
            row.preview.onViewDetachedFromWindow(row.view)
            outage.set(false)
            row.preview.onViewAttachedToWindow(row.view)
            row.preview.onPreDraw()
            await { !row.preview.busy }
            assertEquals(1, row.preview.readyCount)
            assertEquals(expected + 1, requests.get())
            row.preview.clear()
        }
    }

    @Test fun kappaViewerApiRedirectAndThumbnailRenderStillsAndAnimations() {
        val viewer = "https://kappalol.fun/H88l9b"
        val api = "https://kappalol.fun/api/v1/files/H88l9b/download"
        val page = "https://kappalol.com/NwfXg0"
        val thumbnail = "https://kappalol.com/t/NwfXg0"
        for (format in PreviewFixtures.types.indices) KappaServer().use { mock ->
            for (input in listOf(viewer, api, page, thumbnail)) {
                if (input == page) {
                    if (format == 0) mock.redirect("/t/NwfXg0")
                    else mock.html("""<meta property="og:image" content="$thumbnail">""")
                }
                mock.image(format)
                val row = Row(mock.store, input, "0", true, 1)
                await { !row.preview.busy }
                assertEquals(1, row.preview.readyCount)
                assertEquals(if (format == 2 || format == 4) 1 else 0, row.preview.runningCount)
                assertEquals(input, row.text.getSpans(0, row.text.length, URLSpan::class.java).single().url)
                row.preview.clear()
            }
            assertEquals(listOf(api, api, page, thumbnail, thumbnail), mock.urls.toList())
            assertEquals(5, mock.requests)
        }
    }

    @Test fun kappaVideoRestoresFullClickableLinkWithoutPlaceholder() {
        KappaServer().use { mock ->
            mock.enqueue("video/mp4", PreviewFixtures.samples[2])
            val input = "https://kappalol.com/t/NwfXg0"
            val row = Row(mock.store, input, "0", true, 2)
            await { !row.preview.busy }
            val text = row.view.text as Spanned
            assertEquals("Viewer2: $input", text.toString())
            assertEquals(input, text.getSpans(0, text.length, URLSpan::class.java).single().url)
            assertTrue(text.getSpans(0, text.length, ReplacementSpan::class.java).isEmpty())
            row.preview.clear()
        }
    }

    @Test fun expiredDiscordAttachmentRestoresOriginalClickableTextAndAcceptsRenewedSignature() {
        val requests = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val client = previewClient().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request.url.toString())
            val code = request.url.queryParameter("ex")!!.toInt()
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(code).message("test")
                .body(PreviewFixtures.samples[1].toResponseBody()).build()
        }.build()
        val store = PreviewDownloads(client)
        for (host in PreviewFixtures.discordHosts) {
            for (code in listOf(403, 404, 200)) {
                val url = "https://$host/attachments/1/2/My%20file.PnG?ex=$code&is=cd&hm=a%2Bb%3D&format=webp&width=800&height=600"
                val row = Row(store, url, "0", true, 4)
                await { !row.preview.busy }
                assertEquals(url, requests.remove())
                val expected = if (code == 200) 1 else 0
                assertEquals(expected, row.preview.readyCount)
                for (text in listOf(row.text, row.view.text as Spanned)) {
                    assertEquals("Viewer4: $url", text.toString())
                    assertEquals(url, text.getSpans(0, text.length, URLSpan::class.java).single().url)
                    assertEquals(expected, text.getSpans(0, text.length, ReplacementSpan::class.java).size)
                }
                row.preview.onViewDetachedFromWindow(row.view)
                row.preview.onViewAttachedToWindow(row.view)
                row.preview.onPreDraw()
                if (code != 200) assertFalse(row.preview.busy)
                row.preview.clear()
            }
        }
        assertTrue(requests.isEmpty())
    }

    @Test fun mediumFitsWholeFourByThreeImageInsideBothBounds() {
        val prefs = RuntimeEnvironment.getApplication().prefs()
        prefs.edit { putString(C.CHAT_IMAGE_SIZE, "medium") }
        val store = store { PreviewFixtures.samples[2].toResponseBody() } // opaque 32 × 24 GIF
        try {
            for (widthDp in listOf(200, 460)) {
                val row = Row(store, "https://tubbo.lol/fit.gif", "0", false, 1)
                val view = row.view
                val density = view.resources.displayMetrics.density
                val width = (widthDp * density).toInt()
                val height = (170 * density).toInt()
                view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                view.layout(0, 0, width, view.measuredHeight)
                await { !row.preview.busy }
                assertEquals(1, row.preview.readyCount)
                val span = row.text.getSpans(0, row.text.length, ReplacementSpan::class.java).single()
                val start = row.text.getSpanStart(span)
                val maxWidth = span.getSize(view.paint, row.text, start, row.text.length, null)
                assertEquals((width * .62f).toInt(), maxWidth)
                val bitmap = Bitmap.createBitmap(width, height * 2, Bitmap.Config.ARGB_8888)
                span.draw(Canvas(bitmap), row.text, start, row.text.length, 0f, 0, height, height * 2, view.paint)
                val bounds = Rect()
                for (y in 0 until bitmap.height) for (x in 0 until width) {
                    if (bitmap.getPixel(x, y) ushr 24 != 0) bounds.union(x, y, x + 1, y + 1)
                }
                assertEquals(minOf(maxWidth.toDouble(), height * 4.0 / 3), bounds.width().toDouble(), 1.0)
                assertEquals(minOf(height.toDouble(), maxWidth * 3.0 / 4), bounds.height().toDouble(), 1.0)
                row.preview.clear()
            }
        } finally {
            prefs.edit { remove(C.CHAT_IMAGE_SIZE) }
        }
    }

    @Test fun incomingMediaAcrossAllHostsAndImageLibraries() {
        val samples = PreviewFixtures.samples
        val formats = listOf("jpg", "png", "gif", "webp", "webp", "avif")
        val sources = ConcurrentHashMap<String, Int>()
        val store = store {
            val format = sources.getValue(it)
            samples[format].toResponseBody(PreviewFixtures.types.getOrNull(format)?.toMediaType())
        }
        val errors = mutableListOf<String>()
        repeat(36) { wave ->
            val mode = (wave / 12).toString()
            val animate = wave % 12 < 6
            val rows = PreviewFixtures.hosts.mapIndexed { i, host ->
                val discord = host in PreviewFixtures.discordHosts
                val format = if (discord) (i + wave) % 5 else PreviewFixtures.format(host, i + wave)
                val id = (wave * 100 + i + 1).toString(16).padStart(24, '0')
                val path = when {
                    discord -> when (format) {
                        3 -> "attachments/1/2/$id.jpeg?format=webp"
                        4 -> "attachments/1/2/$id.gif?format=webp"
                        else -> "attachments/1/2/$id.${formats[format]}"
                    }
                    host == "static-cdn.jtvnw.net" -> "emoticons/v2/$id"
                    host.startsWith("cdn.") -> "emote/$id/3x.webp"
                    "gifyu." in host -> "images/$id.${formats[format]}"
                    "7tv." in host -> "emotes/$id"
                    else -> "$id.${formats[format]}"
                }
                val url = "https://$host/$path"
                PreviewLink.parse(url)!!.sources.forEach { sources[it] = format }
                Row(store, url, mode, animate, (wave * PreviewFixtures.hosts.size + i) % 150) to format
            }
            await { rows.none { it.first.preview.busy } }
            for ((row, format) in rows) {
                val supported = format != 5 || ImageDecoder.isMimeTypeSupported("image/avif")
                val animated = animate && (format == 2 || format == 4)
                val preview = row.preview
                if (preview.readyCount != (if (supported) 1 else 0) ||
                    preview.runningCount != (if (animated) 1 else 0)) {
                    errors += "${row.url} format=$format mode=$mode animate=$animate"
                }
                assertEquals(row.url, row.text.getSpans(0, row.text.length, URLSpan::class.java).single().url)
                preview.clear()
                assertFalse(preview.busy)
            }
        }
        assertTrue(errors.take(5).toString(), errors.isEmpty())
    }

    @Test fun twoViewersShareOneSlowGifAndCanLeaveIndependently() {
        val gate = CountDownLatch(1)
        val calls = AtomicInteger()
        val gif = PreviewFixtures.samples[2]
        // A large comment after the frames lets us pause a lengthless response before EOF.
        val bytes = gif.dropLast(1).toByteArray() + byteArrayOf(0x21, 0xfe.toByte()) +
            ByteArray(256 * 600) { (if (it % 256 == 0) -1 else 65).toByte() } + byteArrayOf(0, 0x3b)
        val store = store {
            calls.incrementAndGet()
            object : ByteArrayInputStream(bytes) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= 64 * 1024) gate.await(15, TimeUnit.SECONDS)
                    return super.read(b, off, len)
                }
            }.source().buffer().asResponseBody(contentLength = -1)
        }
        val url = "https://tubbo.lol/example.gif"
        val a = Row(store, url, "0", true, 1)
        val b = Row(store, url, "2", true, 2)
        try {
            await { a.preview.posterCount == 1 && b.preview.posterCount == 1 }
            assertTrue(b.preview.busy)
            a.preview.clear()
        } finally {
            gate.countDown()
        }
        await { !b.preview.busy }
        assertEquals(1, calls.get())
        assertEquals(0, a.preview.readyCount)
        assertEquals(0, b.preview.posterCount)
        assertEquals(1, b.preview.runningCount)
        b.preview.clear()
    }

    @Test fun brokenResponsesDoNotPoisonSubsequentMessages() {
        val attempts = ConcurrentHashMap<String, AtomicInteger>()
        val store = store { url ->
            val count = attempts.computeIfAbsent(url) { AtomicInteger() }.incrementAndGet()
            when {
                count > 1 -> PreviewFixtures.samples[1]
                "html" in url -> "<html>service unavailable</html>".toByteArray()
                else -> byteArrayOf(71, 73, 70, 56, 57, 97)
            }.toResponseBody("image/png".toMediaType())
        }
        for (attempt in 0..1) {
            val rows = PreviewFixtures.hosts.take(17).flatMapIndexed { i, host ->
                listOf("html", "broken").map { file ->
                    Row(store, "https://$host/$file.gif", "0", true, i + 30 * attempt)
                }
            }
            await { rows.none { it.preview.busy } }
            for (row in rows) {
                assertEquals(attempt, row.preview.readyCount)
                assertEquals(row.url, row.text.getSpans(0, row.text.length, URLSpan::class.java).single().url)
                row.preview.clear()
            }
        }
        assertEquals(34, attempts.size)
        assertTrue(attempts.values.all { it.get() == 2 })
    }
}
