package com.github.andreyasadchy.xtra.util.chat

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.github.andreyasadchy.xtra.model.chat.Emote
import com.github.andreyasadchy.xtra.model.chat.RecentEmote
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** Owned by one live channel. Nothing here creates a bitmap or holds an Activity. */
internal class EmotePrefetch(private val context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val prefs = context.prefs()
    private val completed = ConcurrentHashMap.newKeySet<String>()

    private fun allowed(caps: NetworkCapabilities?): Boolean =
        prefs.getBoolean(C.CHAT_PREFETCH_EMOTES, true) && caps != null &&
            eligible(caps, prefs.getBoolean(C.EMOTE_WIFI_ONLY, false))

    private fun allowedNow() = manager?.let { allowed(it.getNetworkCapabilities(it.activeNetwork)) } == true

    private fun connectivity(cm: ConnectivityManager) = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) { trySend(false) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(allowed(caps))
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
        } catch (_: RuntimeException) {
            // Callback quota exhausted. Foreground loads must still work.
            close()
            return@callbackFlow
        }
        // The network itself need not change when the user turns on Wi-Fi only.
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == C.CHAT_PREFETCH_EMOTES || key == C.EMOTE_WIFI_ONLY) {
                trySend(allowedNow())
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(allowedNow())
        awaitClose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
            cm.unregisterNetworkCallback(callback)
        }
    }.distinctUntilChanged()

    // Keep catalog diffing and URL deduplication off the view lifecycle's main dispatcher too.
    suspend fun observe(catalog: Flow<EmoteCatalog>, recent: Flow<List<RecentEmote>>) = withContext(Dispatchers.Default) {
        val cm = manager ?: return@withContext
        delay(START_DELAY_MS)
        val assets = context.emoteAssets
        var epoch = assets.epoch
        connectivity(cm).collectLatest { online ->
            if (!online) return@collectLatest
            val quality = prefs.getString(C.CHAT_IMAGE_QUALITY, "4")
            var previous: Set<String>? = null
            catalog.combine(recent) { set, history -> plan(set, history, quality, Int.MAX_VALUE).map { it.first } }
                .distinctUntilChanged()
                .collectLatest { urls ->
                    if (assets.epoch !== epoch) {
                        completed.clear()
                        epoch = assets.epoch
                        previous = null
                    }
                    val old = previous
                    val current = urls.toHashSet()
                    previous = current
                    completed.retainAll(current)
                    // New versions can be outside the first page of a large channel.
                    val queue = prioritize(urls, old).filterNot { it in completed }
                    download(queue) { url ->
                        if (assets.epoch === epoch && allowedNow() && assets.warm(url, epoch)) completed += url
                    }
                }
        }
    }

    companion object {
        const val LIMIT = 80
        const val START_DELAY_MS = 2500L
        private const val WORKERS = 3
        private val permits = Semaphore(WORKERS)

        internal fun eligible(caps: NetworkCapabilities, wifiOnly: Boolean) =
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                (!wifiOnly || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))

        internal fun prioritize(urls: List<String>, previous: Set<String>?): List<String> {
            if (previous.isNullOrEmpty()) return urls.take(LIMIT)
            val added = urls.filterNot { it in previous }
            return (added + urls.take(LIMIT)).distinct().take(LIMIT)
        }

        internal suspend fun download(queue: List<String>, fetch: suspend (String) -> Unit) = coroutineScope {
            repeat(minOf(WORKERS, queue.size)) { worker ->
                launch(Dispatchers.IO) {
                    for (i in worker until queue.size step WORKERS) {
                        permits.withPermit { withTimeoutOrNull(12_000) { fetch(queue[i]) } }
                        delay(120)
                    }
                }
            }
        }

        fun plan(catalog: EmoteCatalog, recent: List<RecentEmote>, quality: String?, limit: Int = LIMIT): List<Pair<String, Boolean>> {
            val items = catalog.rows(emptyList(), "").filterIsInstance<EmoteCatalog.Row.Cell>().map { it.emote }
            val stv = items.filter { it.source == Emote.CHANNEL_STV }
            val bttv = items.filter { it.source == Emote.CHANNEL_BTTV }
            val ordered = sequence {
                recent.forEach { entry ->
                    catalog[entry.name]?.takeIf { it.source == Emote.CHANNEL_STV || it.source == Emote.CHANNEL_BTTV }?.let { yield(it) }
                }
                repeat(maxOf(stv.size, bttv.size)) { i ->
                    stv.getOrNull(i)?.let { yield(it) }
                    bttv.getOrNull(i)?.let { yield(it) }
                }
            }
            return ordered.mapNotNull { item ->
                val url = item.assetUrl(quality)?.takeIf(::isEmoteAsset) ?: return@mapNotNull null
                url to item.format.equals("webp", true)
            }.distinctBy { it.first }.take(limit).toList()
        }
    }
}
