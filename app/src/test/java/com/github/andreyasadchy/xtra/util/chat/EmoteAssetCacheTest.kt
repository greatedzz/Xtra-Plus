package com.github.andreyasadchy.xtra.util.chat

import android.graphics.Bitmap
import coil3.decode.DataSource
import com.bumptech.glide.Priority
import com.bumptech.glide.Registry
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.InputStream
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.github.andreyasadchy.xtra.XtraApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = XtraApp::class, manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class EmoteAssetCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private val app get() = RuntimeEnvironment.getApplication() as XtraApp

    // Real sockets exercise OkHttp's network and cache interceptors, unlike an application mock.
    private fun server(test: suspend (EmoteAssetCache, String, AtomicInteger, File) -> Unit) {
        val png = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        val requests = AtomicInteger()
        val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            while (!socket.isClosed) {
                val connection = try { socket.accept() } catch (_: java.io.IOException) { break }
                connection.use {
                    val input = it.getInputStream().bufferedReader()
                    val path = input.readLine() ?: return@use
                    while (!input.readLine().isNullOrEmpty()) Unit
                    requests.incrementAndGet()
                    if ("/pending/" in path) {
                        it.soTimeout = 5000
                        // No response headers. A cancelled call must close this socket.
                        try { input.read() } catch (_: java.io.IOException) { }
                        return@use
                    }
                    val type = if ("error" in path) "text/html" else "image/png"
                    val size = if ("/truncated/" in path) png.size * 2 else png.size
                    it.getOutputStream().apply {
                        write(("HTTP/1.1 200 OK\r\nCache-Control: no-store, no-cache\r\nPragma: no-cache\r\n" +
                            "Content-Type: $type\r\nContent-Length: $size\r\nConnection: close\r\n\r\n").toByteArray())
                        write(png)
                        flush()
                    }
                }
            }
        }
        val dir = folder.newFolder("emotes_cache")
        val cache = EmoteAssetCache(app, dir) { it.host == "127.0.0.1" && it.port == socket.localPort }
        try {
            runBlocking {
                val task = async(Dispatchers.IO) { test(cache, "http://127.0.0.1:${socket.localPort}/emote", requests, dir) }
                while (!task.isCompleted) {
                    shadowOf(android.os.Looper.getMainLooper()).idle()
                    Thread.sleep(5)
                }
                task.await()
            }
        } finally {
            socket.close()
            worker.join(2000)
            runBlocking { cache.clear() }
        }
    }

    @Test fun noCacheBecomesDiskHitAndClearResetsOnlyEmotes() = server { cache, base, requests, dir ->
        val other = folder.newFile("unrelated")
        val request = Request.Builder().url("$base/test/1x.png").build()
        repeat(2) { pass ->
            cache.newCall(request).execute().use {
                assertEquals("public, max-age=2592000", it.header("Cache-Control"))
                assertNull(it.header("Pragma"))
                assertEquals(pass == 1, it.cacheResponse != null)
                assertEquals(pass == 0, it.networkResponse != null)
                assertTrue(it.body.bytes().isNotEmpty())
            }
        }
        assertEquals(1, requests.get())
        assertEquals(1L, cache.usage().hits)
        assertEquals(1L, cache.usage().network)
        assertTrue(cache.usage().bytes > 0)
        cache.resize(EmoteCacheSize.COMPACT)
        assertEquals(100L * 1024 * 1024, cache.usage().capacity.bytes)
        assertTrue(cache.warm(request.url.toString()))
        assertEquals(1, requests.get())
        cache.clear()
        assertTrue(dir.listFiles().isNullOrEmpty())
        assertTrue(other.exists())
        assertEquals(EmoteAssetCache.Usage(0, EmoteCacheSize.COMPACT, 0, 0), cache.usage())
        assertTrue(cache.warm(request.url.toString()))
        assertEquals(2, requests.get())
    }

    @Test fun diskHitSurvivesFreshSessionWithoutMemoryOrRevalidation() = server { cache, base, requests, dir ->
        val url = "$base/persistent/1x.png"
        assertTrue(cache.warm(url))
        cache.resize(EmoteCacheSize.EXTENDED)
        val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
        cache.newCall(request).execute().use {
            assertNull(it.networkResponse)
            assertNotNull(it.cacheResponse)
            assertTrue(it.body.bytes().isNotEmpty())
        }
        assertEquals(1, requests.get())
        assertEquals(1L, cache.usage().hits)
        assertEquals(1L, cache.usage().network)
        assertEquals(0L, cache.loader.memoryCache!!.size)
        cache.clear()
        assertEquals(EmoteAssetCache.Usage(0, EmoteCacheSize.EXTENDED, 0, 0), cache.usage())
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test fun clearedCacheRejectsQueuedPrefetchFromPreviousSession() = server { cache, base, requests, dir ->
        val oldEpoch = cache.epoch
        cache.clear()
        assertFalse(cache.warm("$base/stale/1x.png", oldEpoch))
        assertEquals(0, requests.get())
        assertTrue(dir.listFiles().isNullOrEmpty())
        assertTrue(cache.warm("$base/current/1x.png"))
        assertEquals(1, requests.get())
    }

    @Test fun truncatedTransfersNeverCountAsSuccessOrPoisonDisk() = server { cache, base, requests, _ ->
        repeat(2) { assertFalse(cache.warm("$base/truncated/1x.png")) }
        assertEquals(2, requests.get())
        assertEquals(0L, cache.usage().network)
        assertEquals(0L, cache.usage().hits)
    }

    @Test fun coilReadsPrefetchThenMemoryAndNewVersionDownloadsOnce() = server { cache, base, requests, _ ->
        val url = "$base/test/1x.png"
        assertTrue(cache.warm(url))
        assertEquals(0L, cache.loader.memoryCache!!.size)
        assertEquals(32L * 1024 * 1024, cache.loader.memoryCache!!.maxSize)
        assertNull(cache.loader.diskCache)
        val request = ImageRequest.Builder(app).data(url).size(8, 8).build()
        repeat(2) { pass ->
            val result = cache.loader.execute(request)
            assertTrue(result.toString(), result is SuccessResult)
            if (pass == 1) assertEquals(DataSource.MEMORY_CACHE, (result as SuccessResult).dataSource)
        }
        assertEquals(1, requests.get())
        assertEquals(2L, cache.usage().hits)
        assertTrue(cache.warm("$base/new/1x.png"))
        assertEquals(2, requests.get())
        cache.clear()
        assertEquals(0L, cache.loader.memoryCache!!.size)
    }

    @Test fun glideModelSharesThePrefetchedFileWithoutTouchingOtherUrls() = server { cache, base, requests, _ ->
        val url = "$base/test/1x.png"
        assertTrue(cache.warm(url))
        val registry = Registry().append(EmoteAssetModel::class.java, InputStream::class.java,
            EmoteAssetModel.Factory { request -> cache.newCall(request.newBuilder().url(url).build()) })
        val model = EmoteAssetModel("https://cdn.betterttv.net/emote/test/1x.png")
        val loader = registry.getModelLoaders(model).single()
        assertFalse(loader.handles(EmoteAssetModel("https://cdn.7tv.app/user/avatar.png")))
        @Suppress("UNCHECKED_CAST")
        val fetcher = loader.buildLoadData(model, 8, 8, Options())!!.fetcher as DataFetcher<InputStream>
        val bytes = CompletableDeferred<Int>()
        try {
            fetcher.loadData(Priority.NORMAL, object : DataFetcher.DataCallback<InputStream> {
                override fun onDataReady(data: InputStream?) { bytes.complete(data?.readBytes()?.size ?: 0) }
                override fun onLoadFailed(e: Exception) { bytes.completeExceptionally(e) }
            })
            assertTrue(withTimeout(5000) { bytes.await() } > 0)
        } finally {
            fetcher.cleanup()
        }
        assertEquals(1, requests.get())
        assertEquals(1L, cache.usage().hits)
    }

    @Test fun clearCancelsAnInFlightRequestAndRejectsLateCalls() = server { cache, base, requests, dir ->
        val stale = cache.newCall(Request.Builder().url("$base/test/1x.png").build())
        coroutineScope {
            val pending = async { cache.warm("$base/pending/1x.png") }
            withTimeout(4000) {
                while (requests.get() == 0) delay(10)
                cache.clear()
                assertFalse(pending.await())
            }
        }
        assertTrue(dir.listFiles().isNullOrEmpty())
        assertEquals(0L, cache.usage().network)
        assertTrue(runCatching { stale.execute().close() }.exceptionOrNull() is java.io.IOException)
        assertTrue(cache.warm("$base/test/1x.png"))
        assertEquals(2, requests.get())
        assertEquals(1L, cache.usage().network)
    }

    @Test fun errorResponsesAreNotCached() = server { cache, base, requests, _ ->
        repeat(2) { assertFalse(cache.warm("$base/error/1x.png")) }
        assertEquals(2, requests.get())
    }

    @Test fun onlyThirdPartyEmotePathsAndFourBudgets() {
        assertTrue(isEmoteAsset("https://cdn.7tv.app/emote/abc/3x.webp"))
        assertTrue(isEmoteAsset("https://cdn.betterttv.net/emote/123/1x"))
        for (url in listOf("https://cdn.7tv.app/user/avatar.png", "https://7tv.io/v3/emote-sets/global",
            "https://cdn.7tv.app.other/emote/abc/3x.webp", "https://i.imgur.com/h9eJJFR.gif",
            "https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/3.0", "http://cdn.7tv.app/emote/abc/3x.webp")) {
            assertFalse(url, isEmoteAsset(url))
        }
        assertEquals(listOf(100, 250, 500, 1024), EmoteCacheSize.entries.map { it.mib })
        assertEquals(EmoteCacheSize.BALANCED, EmoteCacheSize.read(null))
        assertEquals(EmoteCacheSize.BALANCED, EmoteCacheSize.read("99"))
    }
}
