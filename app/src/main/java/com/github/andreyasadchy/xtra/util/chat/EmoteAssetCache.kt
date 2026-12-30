package com.github.andreyasadchy.xtra.util.chat

import android.content.Context
import android.util.Log
import coil3.EventListener
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.github.andreyasadchy.xtra.BuildConfig
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.EmoteProxy
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.blackholeSink
import okio.buffer
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.coroutines.resume

internal enum class EmoteCacheSize(val mib: Int) {
    COMPACT(100), BALANCED(250), EXTENDED(500), MAXIMUM(1024);

    val bytes get() = mib * 1024L * 1024L

    companion object {
        fun read(value: String?) = entries.firstOrNull { it.mib.toString() == value } ?: BALANCED
    }
}

internal val Context.emoteAssets: EmoteAssetCache
    get() = (applicationContext as XtraApp).xtraModule.emoteAssets

/** Only called from emote bindings. A pasted CDN link is still a normal chat preview. */
internal fun isEmoteAsset(value: String?) = value?.toHttpUrlOrNull()?.let(::isEmoteAssetUrl) == true

private fun isEmoteAssetUrl(url: HttpUrl) =
    (url.host == "cdn.7tv.app" || url.host == "cdn.betterttv.net") && EmoteProxy.supports(url) &&
        url.pathSegments.size == 3 && url.pathSegments.none { it.isBlank() || '/' in it }

internal class EmoteAssetCache(
    private val context: Context,
    private val directory: File = File(context.cacheDir, "emotes_cache"),
    private val accepts: (HttpUrl) -> Boolean = ::isEmoteAssetUrl,
) : Call.Factory {
    data class Usage(val bytes: Long, val capacity: EmoteCacheSize, val hits: Long, val network: Long)

    private class Counters {
        val cacheHits = AtomicLong()
        val networkFetches = AtomicLong()

        fun record(source: String, url: String) {
            if (source == "NETWORK_FETCH") networkFetches.incrementAndGet() else cacheHits.incrementAndGet()
            if (BuildConfig.DEBUG) Log.d("EmoteCacheVerify", "[$source] ${url.substringBefore('?').substringBefore('#')}")
        }
    }

    private val maintenance = Mutex()
    @Volatile private var session = Session(EmoteCacheSize.read(context.prefs().getString(C.EMOTE_CACHE_SIZE, null)), Counters())

    // The disk owner is OkHttp alone. Coil and Glide must not write a second encoded copy.
    private inner class Session(
        val capacity: EmoteCacheSize,
        val counters: Counters,
        @Volatile var emptyAfterClear: Boolean = false,
    ) {
        val disk = Cache(directory, capacity.bytes)
        private val access = ReentrantReadWriteLock()
        @Volatile private var retiring = false

        val client = OkHttpClient.Builder()
            .cache(disk)
            .followRedirects(false)
            .callTimeout(25, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                // Only worker threads enter this lock. A request created before a resize
                // must never reach OkHttp's CacheInterceptor with a closed journal.
                val response = access.read {
                    if (retiring) throw IOException("Emote cache replaced")
                    emptyAfterClear = false
                    chain.proceed(chain.request())
                }
                if (response.code != 200 || response.body.contentType()?.type != "image") {
                    response
                } else {
                    val source = if (response.cacheResponse != null && response.networkResponse == null) "DISK_HIT" else "NETWORK_FETCH"
                    val call = chain.call()
                    val url = chain.request().url
                    val body = CountedBody(response.body) {
                        if (!call.isCanceled()) counters.record(source, url.toString())
                    }
                    response.newBuilder().body(body).build()
                }
            }
            .addNetworkInterceptor(ImmutableAssetHeaders(accepts))
            .build()
        // A separate dispatcher keeps background traffic out of the foreground call queue.
        val background = client.newBuilder().dispatcher(okhttp3.Dispatcher()).build()
        val imageLoader = lazy {
            ImageLoader.Builder(context)
                .diskCache(null)
                .memoryCache(MemoryCache.Builder().maxSizeBytes(32L * 1024 * 1024).weakReferencesEnabled(false).build())
                .components { add(OkHttpNetworkFetcherFactory(callFactory = { this@EmoteAssetCache })) }
                .eventListener(object : EventListener() {
                    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                        if (result.dataSource == DataSource.MEMORY_CACHE) counters.record("MEMORY_HIT", request.data.toString())
                    }
                })
                .build()
        }

        fun retire(clear: Boolean) {
            retiring = true
            for (base in listOf(client, background)) {
                base.dispatcher.cancelAll()
                EmoteProxy.release(base)
            }
            if (imageLoader.isInitialized()) imageLoader.value.shutdown()
            access.write {
                if (clear) disk.delete() else disk.close()
            }
        }
    }

    val loader get() = session.imageLoader.value
    internal val epoch: Any get() = session.counters

    // Headers alone do not mean that an image arrived. Count the last byte, or EOF for
    // chunked bodies, without buffering a second copy of the image in memory.
    private class CountedBody(private val body: ResponseBody, completed: () -> Unit) : ResponseBody() {
        private val stream = object : ForwardingSource(body.source()) {
            private val expected = body.contentLength()
            private var received = 0L
            private var counted = false

            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = super.read(sink, byteCount)
                if (n > 0) received += n
                if (!counted && received > 0 && (received == expected || (expected < 0 && n == -1L))) {
                    counted = true
                    completed()
                }
                return n
            }
        }.buffer()

        override fun source() = stream
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
    }

    private class ImmutableAssetHeaders(private val accepts: (HttpUrl) -> Boolean) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val response = chain.proceed(request)
            if (request.method != "GET" || !accepts(request.url)) return response
            val image = response.body.contentType()?.type == "image"
            val builder = response.newBuilder().removeHeader("Pragma").removeHeader("Cache-Control")
            return if (response.code == 200 && image && response.body.contentLength() != 0L) {
                builder.header("Cache-Control", "public, max-age=2592000").build()
            } else {
                // In particular, never persist a transient CDN failure or an HTML challenge.
                builder.header("Cache-Control", "no-store").build()
            }
        }
    }

    override fun newCall(request: Request): Call = call(session, request, false)

    private fun call(current: Session, request: Request, lowPriority: Boolean): Call {
        require(request.method == "GET" && accepts(request.url))
        val base = if (lowPriority) current.background else current.client
        val client = EmoteProxy.forUrl(request.url.toString(), base) ?: base
        return client.newCall(request.newBuilder()
            .removeHeader("Pragma").removeHeader("Cache-Control")
            .header("User-Agent", "Xtra/" + BuildConfig.VERSION_NAME).build())
    }

    /** Consume the response stream to commit OkHttp's cache editor, without decoding frames. */
    suspend fun warm(url: String, expectedEpoch: Any = epoch): Boolean = suspendCancellableCoroutine { continuation ->
        // Pin the same session we checked. An old prefetch queue must not refill a cleared cache.
        val current = session
        if (current.counters !== expectedEpoch) {
            continuation.resume(false)
            return@suspendCancellableCoroutine
        }
        val call = call(current, Request.Builder().url(url).build(), true)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(false)
            override fun onResponse(call: Call, response: Response) {
                val complete = try {
                    response.use {
                        if (it.code != 200 || it.body.contentType()?.type != "image") false
                        else it.body.source().readAll(blackholeSink()) > 0
                    }
                } catch (_: IOException) {
                    false
                }
                continuation.resume(complete)
            }
        })
    }

    suspend fun usage() = withContext(Dispatchers.IO) {
        maintenance.withLock {
            val current = session
            // OkHttp tracks size in its journal. Do not list thousands of files on every UI tick
            // or recreate the journal just to display zero immediately after clearing.
            val bytes = if (current.emptyAfterClear) 0L else current.disk.size()
            Usage(bytes, current.capacity, current.counters.cacheHits.get(), current.counters.networkFetches.get())
        }
    }

    suspend fun resize(size: EmoteCacheSize) = replace(size, false)
    suspend fun clear() = replace(null, true)

    private suspend fun replace(size: EmoteCacheSize?, clear: Boolean) = withContext(Dispatchers.IO + NonCancellable) {
        maintenance.withLock {
            val old = session
            if (size == old.capacity) return@withLock
            val next = Session(size ?: old.capacity, if (clear) Counters() else old.counters, emptyAfterClear = clear)
            try {
                old.retire(clear)
            } finally {
                session = next
            }
            if (!clear) {
                next.disk.size() // Open the existing journal before trimming to a smaller tier.
                next.disk.flush()
            }
        }
    }
}
