package com.github.andreyasadchy.xtra.util.chat

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PreviewLoadTest {
    @Test fun slowGifsDoNotBlockStillImages() = runBlocking {
        val started = CountDownLatch(2)
        val release = CountDownLatch(1)
        val gifs = AtomicInteger()
        val photos = AtomicInteger()
        val store = PreviewDownloads(previewClient().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.host == "files.catbox.moe") {
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(503).message("Unavailable").body("".toResponseBody()).build()
            }
            if (request.url.encodedPath.endsWith(".gif", ignoreCase = true)) {
                gifs.incrementAndGet()
                started.countDown()
                release.await(10, TimeUnit.SECONDS)
            } else photos.incrementAndGet()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(PreviewFixtures.samples[1].toResponseBody()).build()
        }.build())
        val jobs = List(3) { i ->
            async(Dispatchers.IO) { store.get("https://i.imgur.com/slow$i.GIF?width=240") }
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val scrolledAway = async(Dispatchers.IO) { store.get("https://tubbo.lol/gone.gif") }
            delay(180)
            scrolledAway.cancelAndJoin()
            val photo = "https://i.imgur.com/photo.jpg?name=other.gif"
            val start = System.nanoTime()
            val result = withTimeoutOrNull(1500) { store.get(photo) }
            println("Photo with GIF backlog in ${(System.nanoTime() - start) / 1_000_000} ms")
            assertNotNull(result)
            assertSame(result, store.get(photo))
            assertEquals(1, photos.get())
            withTimeout(1500) { assertNull(store.get("https://files.catbox.moe/missing.png")) }
            assertEquals(2, gifs.get())
        } finally {
            release.countDown()
            jobs.awaitAll()
        }
        assertEquals(3, gifs.get())
    }

    @Test fun busyChatSharesDownloadsAndDropsRecycledRows() = runBlocking {
        val sources = listOf(
            "media.giphy.com", "media2.tenor.com", "tubbo.lol", "iili.io",
            "i.imgur.com", "i.ibb.co", "i.postimg.cc", "files.catbox.moe", "litter.catbox.moe",
            "static-cdn.jtvnw.net", "cdn.7tv.app", "cdn.betterttv.net",
            "cdn.frankerfacez.com"
        ).mapIndexed { i, host -> "https://$host/$i" } +
            PreviewFixtures.kappaHosts.map { "https://$it/dir/file.png" } +
            PreviewFixtures.discordHosts.map { "https://$it/attachments/123/456/sample.png?ex=ab&is=cd&hm=ef" } +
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
                    .code(200).message("OK").apply {
                        if (request.url.host in PreviewFixtures.kappaHosts) {
                            header("Content-Type", "image/png")
                            body(PreviewFixtures.samples[1].toResponseBody())
                        } else body(request.url.encodedPath.toResponseBody())
                    }.build()
            } finally {
                active.decrementAndGet()
            }
        }.build()
        // Use the same event loop for the 100 ms debounce and immediate recycle.
        // An unrelated GC pause on the test thread must not advance the IO worker alone.
        val store = PreviewDownloads(client, worker = coroutineContext)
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
                    if (java.net.URI(url).host in PreviewFixtures.kappaHosts) {
                        assertArrayEquals(PreviewFixtures.samples[1], data.bytes)
                    } else assertEquals(java.net.URI(url).path, data.bytes.decodeToString())
                }
            }.awaitAll()
        }
        assertEquals(sources.size, requests.size)
        assertTrue(requests.values.all { it.get() == 1 })
        assertTrue(peak.get() in 1..3)
        assertEquals(0, active.get())
    }

    @Test fun everyServiceHandlesMixedTrafficErrorsAndRecovery() = runBlocking {
        // Intercept every request locally. Never generate traffic on the public CDNs.
        val hosts = PreviewFixtures.hosts
        val samples = PreviewFixtures.samples
        assertEquals(6, samples.size)
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val requests = AtomicInteger()
        val waveNumber = AtomicInteger()
        val client = previewClient().addInterceptor { chain ->
            val request = chain.request()
            requests.incrementAndGet()
            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            try {
                Thread.sleep(6)
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(if ("faded" in request.url.encodedPath) 503 else 200)
                    .message("test").apply {
                        val index = PreviewFixtures.format(request.url.host, waveNumber.get())
                        if (request.url.host in PreviewFixtures.kappaHosts) header("Content-Type", PreviewFixtures.types[index])
                        body(samples[index].toResponseBody())
                    }.build()
            } finally {
                active.decrementAndGet()
            }
        }.build()
        val store = PreviewDownloads(client)
        withTimeout(20_000) {
            repeat(12) { wave ->
                waveNumber.set(wave)
                val failed = wave == 6
                val urls = hosts.mapIndexed { i, host ->
                    val id = (if (failed) "faded" else "face") + (wave * hosts.size + i).toString(16)
                    val path = when {
                        host in PreviewFixtures.kappaHosts -> "t/$id"
                        host in PreviewFixtures.discordHosts -> "attachments/1/2/$id.gif?ex=a&is=b&hm=c"
                        host.endsWith(".giphy.com") -> "media/v1.test/$id/giphy.gif"
                        host.startsWith("cdn.") -> "emote/$id/3x.webp"
                        "gifyu." in host -> "images/$id.gif"
                        "7tv." in host -> "emotes/" + id.padStart(24, 'a')
                        else -> "$id.gif"
                    }
                    PreviewLink.parse("https://$host/$path")!!.sources.first()
                }
                List(hosts.size * 5) { i ->
                    async {
                        val url = urls[i % hosts.size]
                        val data = store.get(url)
                        if (failed) assertNull(data)
                        else assertArrayEquals(samples[PreviewFixtures.format(hosts[i % hosts.size], wave)], (data as PreviewData.Small).bytes)
                    }
                }.awaitAll()
            }
        }
        assertEquals(hosts.size * 12, requests.get())
        assertTrue(peak.get() in 1..3)
        assertEquals(0, active.get())
    }
}

internal object PreviewFixtures {
    val kappaHosts = listOf("kappalol.fun", "www.kappalol.fun", "kappalol.com", "www.kappalol.com",
        "kappa.lol", "www.kappa.lol", "i.kappa.lol")
    val types = listOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/webp")
    fun format(host: String, wave: Int) = wave % if (host in kappaHosts) types.size else samples.size
    val discordHosts = listOf("discordapp.com", "media.discordapp.net", "cdn.discordapp.com")
    val hosts = listOf("media.giphy.com", "media2.giphy.com", "media.tenor.com", "media1.tenor.com",
            "tubbo.lol", "kappalol.fun", "iili.io", "i.imgur.com", "i.ibb.co", "i.postimg.cc",
            "files.catbox.moe", "litter.catbox.moe", "cdn.discordapp.com", "static-cdn.jtvnw.net",
            "cdn.7tv.app", "cdn.betterttv.net", "cdn.frankerfacez.com",
            "7tv.app", "www.7tv.app", "7tv.io", "www.7tv.io", "s13.gifyu.com", "i.gifyu.com", "discordapp.com", "media.discordapp.net") +
            kappaHosts.drop(1)
    // Tiny local FFmpeg test patterns, including two-frame GIF and WebP.
    val samples = PreviewFixtures::class.java.getResourceAsStream("/preview-fixtures.txt")!!.bufferedReader().useLines { lines ->
            lines.map { java.util.Base64.getDecoder().decode(it.substringAfter(' ')) }.toList()
        }
}
