package com.github.andreyasadchy.xtra.util.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import coil3.decode.BlackholeDecoder
import coil3.imageLoader
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.model.GlideUrl
import com.github.andreyasadchy.xtra.BuildConfig
import com.github.andreyasadchy.xtra.model.chat.Emote
import com.github.andreyasadchy.xtra.model.chat.RecentEmote
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.EmoteProxy
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Warm the very same encoded disk caches as visible cells, without starting animations. */
@OptIn(coil3.annotation.ExperimentalCoilApi::class)
internal class EmotePrefetch(private val context: Context) {
    private val attempted = mutableSetOf<String>()
    private val agent = "Xtra/" + BuildConfig.VERSION_NAME

    private fun allowed(): Boolean {
        if (!context.prefs().getBoolean(C.CHAT_PREFETCH_EMOTES, true)) return false
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    suspend fun run(catalog: Flow<EmoteCatalog>, recent: Flow<List<RecentEmote>>) {
        if (!allowed()) return
        val library = context.prefs().getString(C.CHAT_IMAGE_LIBRARY, "0")
        val quality = context.prefs().getString(C.CHAT_IMAGE_QUALITY, "4")
        catalog.combine(recent) { set, history -> plan(set, history, quality) }.collectLatest { queue ->
            delay(1500)
            for ((url, webp) in queue) {
                if (attempted.size >= LIMIT || !allowed()) break
                if (!attempted.add(url)) continue
                try {
                    withTimeoutOrNull(8000) {
                        if (library == "0" || (library == "1" && !webp)) {
                            context.imageLoader.execute(ImageRequest.Builder(context).data(url)
                                .httpHeaders(NetworkHeaders.Builder().add("User-Agent", agent).build())
                                .memoryCachePolicy(CachePolicy.DISABLED)
                                .decoderFactory(BlackholeDecoder.Factory())
                                .build())
                        } else {
                            val future = Glide.with(context).downloadOnly().load(GlideUrl(url) {
                                mapOf("User-Agent" to agent)
                            }).priority(Priority.LOW).submit()
                            try {
                                runInterruptible(Dispatchers.IO) { future.get() }
                            } finally {
                                future.cancel(true)
                                Glide.with(context).clear(future)
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A miss must never block normal loading when the emote becomes visible.
                }
                delay(120)
            }
        }
    }

    companion object {
        const val LIMIT = 80
        fun plan(catalog: EmoteCatalog, recent: List<RecentEmote>, quality: String?): List<Pair<String, Boolean>> {
            val items = catalog.rows(recent, "").filterIsInstance<EmoteCatalog.Row.Cell>().map { it.emote }
            val stv = items.filter { it.source == Emote.CHANNEL_STV }
            val bttv = items.filter { it.source == Emote.CHANNEL_BTTV }
            val ordered = sequence {
                yieldAll(items.takeWhile { item -> recent.any { it.name == item.name } })
                repeat(maxOf(stv.size, bttv.size)) { i ->
                    stv.getOrNull(i)?.let { yield(it) }
                    bttv.getOrNull(i)?.let { yield(it) }
                }
            }
            return ordered.mapNotNull { item ->
                val url = when (quality) {
                    "4" -> item.url4x ?: item.url3x ?: item.url2x ?: item.url1x
                    "3" -> item.url3x ?: item.url2x ?: item.url1x
                    "2" -> item.url2x ?: item.url1x
                    else -> item.url1x
                } ?: return@mapNotNull null
                val parsed = url.toHttpUrlOrNull() ?: return@mapNotNull null
                if (!EmoteProxy.supports(parsed) || !parsed.host.startsWith("cdn.")) return@mapNotNull null
                url to item.format.equals("webp", true)
            }.distinctBy { it.first }.take(LIMIT).toList()
        }
    }
}
