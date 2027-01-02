package com.github.andreyasadchy.xtra.util.chat

import androidx.collection.LruCache
import com.github.andreyasadchy.xtra.util.Diagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

internal const val DEFAULT_PREVIEW_BYTES = 50L * 1024 * 1024
internal const val MEMORY_THRESHOLD = 5L * 1024 * 1024

private const val DISK_RESERVE = 128L * 1024 * 1024
private const val SPACE_CHECK_INTERVAL = 1024L * 1024

private val nextPreviewId = AtomicLong()

internal sealed interface PreviewData {
    class Small(val bytes: ByteArray) : PreviewData {
        // Process-local key for decoded stills, without URLs or byte-array hashing.
        val id = nextPreviewId.incrementAndGet()
    }
    class Mapped(val buffer: ByteBuffer) : PreviewData
}

// The declared length may be missing, compressed or wrong. Always bound the actual stream.
@JvmOverloads
internal fun readPreview(
    body: ResponseBody,
    cacheDir: File? = null,
    call: Call? = null,
    progress: PreviewTransfer? = null,
    unlimited: () -> Boolean = { false }
): PreviewData? {
    val length = body.contentLength()
    progress?.total = length
    if (length > Int.MAX_VALUE) return null
    if (length > DEFAULT_PREVIEW_BYTES && !unlimited()) {
        Diagnostics.record(Diagnostics.Event.PREVIEW_LIMIT)
        return null
    }
    val source = body.source()
    if (length <= MEMORY_THRESHOLD || progress != null) {
        // Check between buffered reads even when the response has no known length.
        while (source.buffer.size <= MEMORY_THRESHOLD &&
            (length <= MEMORY_THRESHOLD || progress?.probing == true)) {
            if (call?.isCanceled() == true) return null
            progress?.inspect(source.buffer)
            if (length > MEMORY_THRESHOLD && progress?.probing != true) break
            if (!source.request(source.buffer.size + 1)) {
                if (length >= 0 && length != source.buffer.size) return null
                val bytes = source.readByteArray()
                return PreviewData.Small(bytes)
            }
        }
    }
    // Android's private temp directory. Unlink immediately so cancellation and process
    // death leave no file behind. A read-only mapping keeps encoded frames off the heap.
    // A single mapped ByteBuffer is indexed by Int. Fail cleanly if the platform
    // cannot address this resource, independent of the user's download preference.
    if (cacheDir != null && length > cacheDir.usableSpace - DISK_RESERVE) return null
    val file = File.createTempFile("xtra-preview-", ".tmp", cacheDir)
    try {
        RandomAccessFile(file, "rw").use { output ->
            if (!file.delete()) throw IOException("Cannot unlink preview")
            val chunk = ByteArray(64 * 1024)
            var total = 0L
            var checkSpaceAt = 0L
            while (true) {
                if (call?.isCanceled() == true) return null
                val n = source.read(chunk)
                if (n == -1) break
                total += n
                progress?.received = total
                if (total > Int.MAX_VALUE || (total > DEFAULT_PREVIEW_BYTES && !unlimited())) {
                    Diagnostics.record(Diagnostics.Event.PREVIEW_LIMIT)
                    return null
                }
                if (cacheDir != null && total >= checkSpaceAt) {
                    if (cacheDir.usableSpace < DISK_RESERVE + SPACE_CHECK_INTERVAL) return null
                    checkSpaceAt = total + SPACE_CHECK_INTERVAL
                }
                output.write(chunk, 0, n)
            }
            if (length >= 0 && length != total) return null
            return PreviewData.Mapped(output.channel.map(FileChannel.MapMode.READ_ONLY, 0, total))
        }
    } finally {
        if (file.exists()) file.delete()
    }
}

internal fun publicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress) return false
    val bytes = address.address
    val first = bytes[0].toInt() and 255
    val second = bytes[1].toInt() and 255
    if (bytes.size == 16) {
        // Global unicast only. Exclude 6to4 and Teredo tunnels.
        return first in 0x20..0x3f && !(first == 0x20 && (second == 2 ||
                (second == 1 && bytes[2].toInt() == 0 && bytes[3].toInt() == 0)))
    }
    return first in 1..223 && !(first == 100 && second in 64..127) &&
            !(first == 198 && second in 18..19) && !(first == 192 && second == 0)
}

// Never inherit Twitch interceptors, cookies, credentials or automatic redirects.
internal fun previewClient() = OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY)
    .dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            Dns.SYSTEM.lookup(hostname).filter(::publicAddress).ifEmpty { throw UnknownHostException() }
    })
    .dispatcher(Dispatcher().apply { maxRequests = 3 })
    .followRedirects(false)
    .retryOnConnectionFailure(true) // Recover stale connections and try alternative public DNS addresses for GETs.
    .connectTimeout(4, TimeUnit.SECONDS)
    .readTimeout(12, TimeUnit.SECONDS)
    .callTimeout(90, TimeUnit.SECONDS)

internal class PreviewDownloads(
    private val client: Call.Factory,
    private val cacheDir: File? = null,
    worker: CoroutineContext = Dispatchers.IO,
    private val unlimited: () -> Boolean = { false }
) {
    private val scope = CoroutineScope(worker + SupervisorJob())
    private class Pending(val transfer: PreviewTransfer, val task: Deferred<PreviewData?>, var readers: Int = 0)
    // Wait outside OkHttp so a backlog of large GIFs cannot occupy all three HTTP slots.
    private val gifSlots = Semaphore(2)
    private val pending = mutableMapOf<String, Pending>()

    // Keep encoded bytes only. Each row needs its own animation and callback.
    private val cache = LinkedHashMap<String, PreviewData.Small>(16, 0.75f, true)
    private val mapped = LinkedHashMap<String, PreviewData.Mapped>(2, 0.75f, true)
    private var cacheBytes = 0
    private val resolved = LruCache<String, String>(200)

    suspend fun get(source: String, onTransfer: (PreviewTransfer) -> Unit = {}): PreviewData? {
        val url = PreviewLink.direct(source) ?: return null
        val request = synchronized(this) {
            cache[url]?.let {
                Diagnostics.record(Diagnostics.Event.PREVIEW_CACHE)
                return it
            }
            mapped[url]?.let {
                if (it.buffer.capacity() <= DEFAULT_PREVIEW_BYTES || unlimited()) return it
                mapped.remove(url)
                return null
            }
            pending.getOrPut(url) {
                val transfer = PreviewTransfer()
                Pending(transfer, scope.async {
                    // Ignore rows that scroll offscreen before a network transfer is useful.
                    val extension = URI(url).rawPath.substringAfterLast('.', "").lowercase()
                    delay(when (extension) {
                        "jpg", "jpeg", "png" -> 50L
                        else -> 100L
                    })
                    withTimeoutOrNull(92_000) { download(url, transfer) }
                })
            }.also { it.readers++ }
        }
        try {
            onTransfer(request.transfer)
            val result = request.task.await() ?: return null
            synchronized(this) {
                if (result is PreviewData.Mapped) {
                    if (result.buffer.capacity() > DEFAULT_PREVIEW_BYTES && !unlimited()) return null
                    mapped[url] = result
                    if (mapped.size > 2) mapped.remove(mapped.keys.first())
                } else if (result is PreviewData.Small && url !in cache) {
                    cache[url] = result
                    cacheBytes += result.bytes.size
                    while (cacheBytes > 12 * 1024 * 1024 || cache.size > 64) {
                        cacheBytes -= cache.remove(cache.keys.first())!!.bytes.size
                    }
                }
            }
            return result
        } finally {
            synchronized(this) {
                if (--request.readers == 0) {
                    pending.remove(url)
                    if (request.task.isActive) Diagnostics.record(Diagnostics.Event.PREVIEW_CANCEL)
                    request.task.cancel()
                }
            }
        }
    }

    // A CDN can answer with an HTML error page and HTTP 200. Do not keep
    // serving that body to later viewers once the decoder has rejected it.
    @Synchronized fun discard(source: String, data: PreviewData) {
        resolved.remove(source)
        if (data is PreviewData.Small && cache[source] === data) {
            cache.remove(source)
            cacheBytes -= data.bytes.size
        }
        if (data is PreviewData.Mapped && mapped[source] === data) mapped.remove(source)
    }

    private suspend fun downloadKappa(
        service: Kappa, input: String, transfer: PreviewTransfer
    ): PreviewData? {
        val id = service.viewerId(URI(input))
        val api = if (service == Kappa.FUN && id != null) "https://kappalol.fun/api/v1/files/$id/download" else null
        val cached = resolved[input]
        var url = cached ?: api ?: input
        var allowPage = id != null && url == input
        val visited = mutableSetOf<String>()
        repeat(6) {
            if (!visited.add(url)) return null
            val result = fetch(url, transfer, service, allowPage)
            result?.data?.let {
                resolved.put(input, url)
                return it
            }
            if (result?.redirect != null) {
                url = service.destination(url, result.redirect) ?: return null
                allowPage = !result.fromMetadata && (allowPage || url == input) && service.viewerId(URI(url)) != null
            } else {
                resolved.remove(input)
                if (result?.blockedMedia == true) return null
                // A stale mapping can be refreshed once. FUN tries the viewer after its API.
                url = when {
                    cached != null && api != null && api !in visited -> api
                    id != null && input !in visited -> input
                    else -> return null
                }
                allowPage = url == input
            }
        }
        return null
    }

    private suspend fun download(initial: String, transfer: PreviewTransfer): PreviewData? {
        var url = initial
        var triedMedium = false
        repeat(4) {
            val kappa = Kappa.forHost(URI(url).host.lowercase())
            if (kappa != null) return downloadKappa(kappa, url, transfer)
            val result = fetch(url, transfer) ?: return null
            result.data?.let { return it }
            val destination = when {
                result.gatewayFailure && !triedMedium -> {
                    triedMedium = true
                    Gifyu.medium(url) ?: return null
                }
                else -> result.redirect ?: return null
            }
            val next = try {
                URI(url).resolve(destination).toString()
            } catch (_: IllegalArgumentException) {
                return null
            } catch (_: URISyntaxException) {
                return null
            }
            url = PreviewLink.direct(next) ?: return null
        }
        return null
    }

    private class Result(
        val data: PreviewData? = null,
        val redirect: String? = null,
        val gatewayFailure: Boolean = false,
        val fromMetadata: Boolean = false,
        val blockedMedia: Boolean = false
    )

    private suspend fun fetch(
        url: String, transfer: PreviewTransfer, kappa: Kappa? = null, allowPage: Boolean = false
    ): Result? {
        // Evaluate each validated target (including redirects), never the signed query.
        if (URI(url).rawPath.endsWith(".gif", ignoreCase = true)) {
            return gifSlots.withPermit { fetchNow(url, transfer, kappa, allowPage) }
        }
        return fetchNow(url, transfer, kappa, allowPage)
    }

    private suspend fun fetchNow(
        url: String, transfer: PreviewTransfer, kappa: Kappa?, allowPage: Boolean
    ): Result? = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url)
        if (kappa != null) request.header("Accept", if (allowPage) Kappa.ACCEPT + ", text/html" else Kappa.ACCEPT)
        val call = client.newCall(request.build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) Diagnostics.record(Diagnostics.Event.PREVIEW_ERROR)
                continuation.resume(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        Diagnostics.record(Diagnostics.Event.PREVIEW_HTTP, it.code.toLong())
                        val body = it.body
                        when {
                            it.isRedirect -> Result(redirect = it.header("Location"))
                            it.code != 200 -> {
                                val file = it.request.url
                                val gifyu = Gifyu.accepts(file.host, file.encodedPath)
                                val gateway = gifyu && (it.code == 502 || it.code == 504)
                                val missing = (it.code == 404 || it.code == 410) &&
                                        (gifyu || file.host == "litter.catbox.moe")
                                if (gateway || missing) transfer.unavailable = true
                                if (gateway) Result(gatewayFailure = true) else null
                            }
                            kappa != null -> {
                                val type = it.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                                when {
                                    Kappa.matchesImage(type, body) ->
                                        readPreview(body, cacheDir, call, transfer, unlimited)?.let { data -> Result(data = data) }
                                    type == "text/html" && allowPage -> {
                                        val source = body.source()
                                        source.request(Kappa.HTML_LIMIT)
                                        val html = source.readUtf8(minOf(Kappa.HTML_LIMIT, source.buffer.size))
                                        kappa.metadata(url, html)?.let { image -> Result(redirect = image, fromMetadata = true) }
                                    }
                                    type?.startsWith("video/") == true || type?.startsWith("audio/") == true ->
                                        Result(blockedMedia = true)
                                    else -> null
                                }
                            }
                            Gifyu.isPage(url) -> {
                                val source = body.source()
                                val limit = 256L * 1024
                                source.request(limit)
                                val head = source.readUtf8(minOf(limit, source.buffer.size))
                                Gifyu.original(head)?.let { image -> Result(redirect = image) }
                            }
                            else -> readPreview(body, cacheDir, call, transfer, unlimited)?.let { data -> Result(data = data) }
                        }
                    }
                } catch (e: IOException) {
                    if (!call.isCanceled()) Diagnostics.record(
                        if (e is java.io.InterruptedIOException) Diagnostics.Event.PREVIEW_TIMEOUT
                        else Diagnostics.Event.PREVIEW_IO, transfer.received
                    )
                    null
                }
                if (!call.isCanceled()) {
                    when (val data = result?.data) {
                        is PreviewData.Small -> Diagnostics.record(Diagnostics.Event.PREVIEW_BYTES, data.bytes.size.toLong())
                        is PreviewData.Mapped -> Diagnostics.record(Diagnostics.Event.PREVIEW_BYTES, data.buffer.capacity().toLong())
                        null -> if (result == null) Diagnostics.record(Diagnostics.Event.PREVIEW_REJECTED)
                    }
                }
                continuation.resume(result)
            }
        })
    }
}
