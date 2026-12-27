package com.github.andreyasadchy.xtra.util.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal const val MAX_PREVIEW_BYTES = 5L * 1024 * 1024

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
    .retryOnConnectionFailure(false)
    .connectTimeout(4, TimeUnit.SECONDS)
    .readTimeout(5, TimeUnit.SECONDS)
    .callTimeout(8, TimeUnit.SECONDS)

internal class PreviewDownloads(private val client: OkHttpClient) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private class Pending(val task: Deferred<ByteArray?>, var readers: Int = 0)
    private val pending = mutableMapOf<String, Pending>()

    // Keep encoded bytes only. Each row needs its own animation and callback.
    private val cache = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private var cacheBytes = 0

    suspend fun get(source: String): ByteArray? {
        val url = PreviewLink.parse(source)?.sources?.singleOrNull() ?: return null
        val request = synchronized(this) {
            cache[url]?.let { return it }
            pending.getOrPut(url) {
                Pending(scope.async { withTimeoutOrNull(9000) { download(url) } })
            }.also { it.readers++ }
        }
        try {
            val result = request.task.await() ?: return null
            synchronized(this) {
                if (url !in cache) {
                    cache[url] = result
                    cacheBytes += result.size
                    while (cacheBytes > 12 * 1024 * 1024 || cache.size > 64) {
                        cacheBytes -= cache.remove(cache.keys.first())!!.size
                    }
                }
            }
            return result
        } finally {
            synchronized(this) {
                if (--request.readers == 0) {
                    pending.remove(url)
                    request.task.cancel()
                }
            }
        }
    }

    private suspend fun download(initial: String): ByteArray? {
        var url = initial
        repeat(4) {
            val result = fetch(url) ?: return null
            result.bytes?.let { return it }
            val next = try {
                URI(url).resolve(result.redirect ?: return null).toString()
            } catch (_: IllegalArgumentException) {
                return null
            } catch (_: URISyntaxException) {
                return null
            }
            url = PreviewLink.parse(next)?.sources?.singleOrNull() ?: return null
        }
        return null
    }

    private class Result(val bytes: ByteArray? = null, val redirect: String? = null)

    private suspend fun fetch(url: String): Result? = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        val body = it.body
                        when {
                            it.isRedirect -> Result(redirect = it.header("Location"))
                            it.code != 200 || body.contentLength() > MAX_PREVIEW_BYTES -> null
                            body.source().request(MAX_PREVIEW_BYTES + 1) -> null
                            else -> Result(bytes = body.source().readByteArray())
                        }
                    }
                } catch (_: IOException) {
                    null
                }
                continuation.resume(result)
            }
        })
    }
}
