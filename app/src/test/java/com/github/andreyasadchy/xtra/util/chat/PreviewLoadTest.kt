package com.github.andreyasadchy.xtra.util.chat

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class PreviewLoadTest {
    @Test fun busyChatSharesDownloadsAndDropsRecycledRows() = runBlocking {
        val sources = listOf(
            "media.giphy.com", "media2.tenor.com", "tubbo.lol", "kappalol.fun", "iili.io",
            "i.imgur.com", "i.ibb.co", "i.postimg.cc", "files.catbox.moe", "litter.catbox.moe",
            "cdn.discordapp.com", "static-cdn.jtvnw.net", "cdn.7tv.app", "cdn.betterttv.net",
            "cdn.frankerfacez.com"
        ).mapIndexed { i, host -> "https://$host/$i" } +
            "https://7tv.app/emotes/01FHPDFPMG000DWASEV07BSCYM"

        val requests = ConcurrentHashMap<String, AtomicInteger>()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val client = previewClient().addInterceptor { chain ->
            val request = chain.request()
            requests.computeIfAbsent(request.url.toString()) { AtomicInteger() }.incrementAndGet()
            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            try {
                Thread.sleep(8)
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(request.url.encodedPath.toResponseBody()).build()
            } finally {
                active.decrementAndGet()
            }
        }.build()
        val store = PreviewDownloads(client)
        withTimeout(15_000) {
            repeat(500) { i ->
                val row = async(start = CoroutineStart.UNDISPATCHED) { store.get("https://i.ibb.co/skip-$i") }
                row.cancelAndJoin()
            }
            List(3000) { i ->
                async {
                    val link = PreviewLink.parse(sources[i % sources.size])!!
                    val url = link.sources.first()
                    val data = store.get(url) as PreviewData.Small
                    assertEquals(java.net.URI(url).path, data.bytes.decodeToString())
                }
            }.awaitAll()
        }
        assertEquals(sources.size, requests.size)
        assertTrue(requests.values.all { it.get() == 1 })
        assertTrue(peak.get() in 1..3)
        assertEquals(0, active.get())
    }
}
