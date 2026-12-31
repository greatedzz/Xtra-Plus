package com.github.andreyasadchy.xtra.util.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.source
import okio.buffer
import java.io.File
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PreviewLinkTest {
    private val url = "https://i.imgur.com/file?size=2"
    private val id = "01FHPDFPMG000DWASEV07BSCYM"

    @Test fun exactHostsAndOptionalExtension() {
        for (host in listOf("tubbo.lol", "kappalol.fun", "iili.io", "i.imgur.com", "i.ibb.co",
            "i.postimg.cc", "files.catbox.moe", "litter.catbox.moe",
            "static-cdn.jtvnw.net", "cdn.7tv.app", "cdn.betterttv.net", "cdn.frankerfacez.com",
            "media.giphy.com", "media12.giphy.com", "media.tenor.com", "media2.tenor.com")) {
            val value = "https://$host/test?x=a%20b"
            assertEquals(listOf(value), PreviewLink.parse("$value#fragment")?.sources)
        }
        assertNotNull(PreviewLink.parse("HTTPS://I.IMGUR.COM:443/x.jpg"))
        assertTrue(PreviewLink.parse("https://cdn.7tv.app/emote/$id/3x.webp")!!.emote)
    }

    @Test fun discordAttachmentUsesOnlyPathAndPreservesSignedQuery() {
        val query = "?ex=1234abcd&is=abc12345&hm=a%2Bb%2Fc%3D&format=webp&width=800&height=600&x=a+b&x="
        for (host in PreviewFixtures.discordHosts) {
            for (ext in listOf("png", "jpg", "jpeg", "gif", "PnG", "JPG", "JpEg", "GIF")) {
                val url = "https://$host/attachments/123/456/a%20file.v2.$ext$query"
                assertEquals(listOf(url), PreviewLink.parse(url)?.sources)
                assertEquals(url, PreviewLink.direct(url))
                assertTrue(PreviewLink.trackSend("viewer $url", null))
            }
        }
        assertNotNull(PreviewLink.parse("https://cdn.discordapp.com/embed/avatars/0.png"))
        assertNotNull(PreviewLink.parse("https://MEDIA.DISCORDAPP.NET:443/attachments/1/2/photo.jpg"))
    }

    @Test fun discordRejectsNonImagesAndMisleadingQueryBeforeNetwork() = runBlocking {
        val (store, calls) = downloads { _, _ -> }
        for (host in PreviewFixtures.discordHosts) {
            for (file in listOf("clip.mp4", "clip.MOV", "clip.webm", "text.pdf", "img.webp", "img.avif",
                "a.gif.exe", "file", ".png", "img.jpg/", "img.png;v=2", "file%2egif", "dir.jpg/file")) {
                val url = "https://$host/attachments/1/2/$file?format=png&name=b.gif#test.jpg"
                assertNull(PreviewLink.parse(url))
                assertNull(store.get(url))
            }
        }
        for (base in listOf("http://discordapp.com", "https://discordapp.com.evil.example",
            "https://u@media.discordapp.net", "https://discordapp.com:444", "https://evil.discordapp.net")) {
            assertNull(store.get("$base/attachments/123/456/photo.png"))
        }
        for (path in listOf("channels/1", "attachments/../admin", "attachments/%2e%2E/admin", "attachments-other")) {
            assertNull(store.get("https://media.discordapp.net/$path/file.jpg"))
        }
        assertEquals(0, calls.get())
    }

    @Test fun normalizePagesAndKeepFallbackOrder() {
        for (page in listOf("7tv.app", "7tv.io", "www.7tv.io", "www.7tv.app")) {
            val link = PreviewLink.parse("https://$page/emotes/${id.lowercase()}/?a=1#test")!!
            assertTrue(link.emote)
            assertEquals(listOf(3, 2, 1).map { "https://cdn.7tv.app/emote/$id/${it}x.webp" }, link.sources)
        }
        assertEquals("https://cdn.7tv.app/emote/abcdef012345abcdef012345/3x.webp",
            PreviewLink.parse("https://7tv.io/emote/ABCDEF012345abcdef012345")?.sources?.first())
    }

    @Test fun denyBeforeRequest() = runBlocking {
        val downloads = PreviewDownloads(previewClient().addInterceptor { error("Unexpected request") }.build())
        for (input in listOf("http://i.imgur.com/a", "https://127.0.0.1/a", "https://[::1]/a", "https://i.imgur.com:444/x",
            "https://@i.imgur.com/x", "https://user:pass@i.imgur.com/x", "https://i.imgur.com@evil.org/a",
            "https://i.imgur.com.example.org/a", "https://eblo.id/a", "https://kappa.lol/board", "https://imgur.com/x",
            "https://giphy.com/x", "https://media3x.tenor.com/x", "https://a.tubbo.lol/x", "https://tubbo.lol/%zz",
            "https://7tv.app/users/$id", "https://7tv.io/emote/${id}x", "https://7tv.io/emote/$id/test",
            "https://7tv.io/emotes/ZZZZZZZZZZZZZZZZZZZZZZZZ", "https://7tv.io/emotes/%2e%2e/$id")) {
            assertNull(input, PreviewLink.parse(input))
            assertNull(downloads.get(input))
        }
    }

    @Test fun localAddressesBlockedAfterLookup() {
        for (ip in listOf("0.0.0.0", "127.0.0.1", "10.1.1.1", "172.20.0.5", "192.168.0.1", "169.254.169.254",
            "100.64.0.1", "::1", "fe80::1", "fc00::1", "fd01::1", "::ffff:192.168.0.1", "ff01::1")) {
            assertFalse(ip, publicAddress(InetAddress.getByName(ip)))
        }
        assertTrue(publicAddress(InetAddress.getByName("1.1.1.1")))
        assertTrue(publicAddress(InetAddress.getByName("2606:4700:4700::1111")))
    }

    private fun downloads(respond: (Int, Response.Builder) -> Unit): Pair<PreviewDownloads, AtomicInteger> {
        val calls = AtomicInteger()
        val client = previewClient().addInterceptor {
            val request = it.request()
            check(request.header("Cookie") == null && request.header("Authorization") == null)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("test")
                .body("image".toResponseBody()).apply { respond(calls.incrementAndGet(), this) }.build()
        }.build()
        return PreviewDownloads(client) to calls
    }

    @Test fun checkEveryHopAndLimitLoops() = runBlocking {
        for (destination in listOf("//eblo.id/file", "http://tubbo.lol/a", "https://user@i.ibb.co/x", "https://10.0.0.1/x", "/loop")) {
            val (store, count) = downloads { n, response ->
                response.code(302).header("Location", if (n == 1) "https://i.ibb.co/first" else destination)
            }
            assertNull(store.get(url))
            assertEquals(if (destination == "/loop") 4 else 2, count.get())
        }
    }

    @Test fun shareBytesAndCacheOriginal() = runBlocking {
        val (store, count) = downloads { n, response ->
            if (n == 1) response.code(302).header("Location", "/next")
        }
        val results = List(12) { async { store.get(url) } }.awaitAll()
        results.forEach { assertArrayEquals("image".toByteArray(), (it as PreviewData.Small).bytes) }
        assertSame(results.first(), store.get(url))
        assertEquals(2, count.get())
    }

    @Test fun cancelOnlyWhenLastRowLeaves() = runBlocking {
        val started = CompletableDeferred<Call>()
        val finish = CountDownLatch(1)
        val store = PreviewDownloads(previewClient().addInterceptor {
            started.complete(it.call())
            finish.await(5, TimeUnit.SECONDS)
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("test").body("image".toResponseBody()).build()
        }.build())
        try {
            val first = async(start = CoroutineStart.UNDISPATCHED) { store.get(url) }
            val second = async(start = CoroutineStart.UNDISPATCHED) { store.get(url) }
            val call = withTimeout(4000) { started.await() }
            first.cancelAndJoin()
            assertFalse(call.isCanceled())
            second.cancelAndJoin()
            assertTrue(call.isCanceled())
        } finally {
            finish.countDown()
        }
    }

    @Test fun cancelWhileReadingBodyStopsBeforeNextChunk() = runBlocking {
        for (length in listOf(-1L, DEFAULT_PREVIEW_BYTES)) {
            val reading = CompletableDeferred<Call>()
            val resumeRead = CountDownLatch(1)
            val closed = CompletableDeferred<Unit>()
            val reads = AtomicInteger()
            val store = PreviewDownloads(previewClient().addInterceptor { chain ->
                val body = object : InputStream() {
                    override fun read(): Int = error("Expected buffered read")
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (reads.incrementAndGet() > 1) return -1
                        reading.complete(chain.call())
                        resumeRead.await(5, TimeUnit.SECONDS)
                        return len
                    }
                    override fun close() { closed.complete(Unit) }
                }.source().buffer().asResponseBody(contentLength = length)
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(body).build()
            }.build())
            val row = async { store.get(url) }
            try {
                val call = withTimeout(4000) { reading.await() }
                row.cancelAndJoin()
                assertTrue(call.isCanceled())
            } finally {
                resumeRead.countDown()
            }
            withTimeout(4000) { closed.await() }
            assertEquals(1, reads.get())
        }
    }

    private fun body(size: Long, declared: Long = size) = object : InputStream() {
        var remaining = size
        override fun read(): Int = if (remaining-- > 0) 42 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val count = minOf(len.toLong(), remaining).toInt()
            b.fill(42, off, off + count)
            remaining -= count
            return count
        }
    }.source().buffer().asResponseBody(contentLength = declared)

    @Test fun acceptLargeFilesUpToFiftyMiB() = runBlocking {
        assertEquals(50L * 1024 * 1024, DEFAULT_PREVIEW_BYTES)
        val (store, count) = downloads { _, response -> response.body(body(DEFAULT_PREVIEW_BYTES)) }
        val mapped = store.get(url) as PreviewData.Mapped
        assertTrue(mapped.buffer.isReadOnly)
        assertTrue(mapped.buffer.isDirect)
        assertEquals(DEFAULT_PREVIEW_BYTES.toInt(), mapped.buffer.remaining())
        assertEquals(42, mapped.buffer.get(mapped.buffer.limit() - 1).toInt())
        assertSame(mapped, store.get(url))
        assertEquals(1, count.get())
    }

    @Test fun streamWithoutContentLength() {
        body(10, 20).use { assertNull(readPreview(it)) }
        body(MEMORY_THRESHOLD, -1).use { assertTrue(readPreview(it) is PreviewData.Small) }
        body(MEMORY_THRESHOLD + 1, -1).use { assertTrue(readPreview(it) is PreviewData.Mapped) }
        body(DEFAULT_PREVIEW_BYTES + 1, -1).use { assertNull(readPreview(it)) }
    }

    @Test fun unlimitedModeIsOptInAndRecheckedOnCacheHit() = runBlocking {
        var enabled = false
        val calls = AtomicInteger()
        val client = previewClient().addInterceptor {
            calls.incrementAndGet()
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body(DEFAULT_PREVIEW_BYTES + 1)).build()
        }.build()
        val store = PreviewDownloads(client) { enabled }
        assertNull(store.get(url))
        enabled = true
        val large = store.get(url) as PreviewData.Mapped
        assertEquals(DEFAULT_PREVIEW_BYTES + 1, large.buffer.capacity().toLong())
        assertSame(large, store.get(url))
        enabled = false
        assertNull(store.get(url))
        assertEquals(2, calls.get())
    }

    @Test fun unlimitedModeHandlesChunkedFilesAndCanBeSwitchedOff() {
        body(DEFAULT_PREVIEW_BYTES + 1, -1).use {
            assertTrue(readPreview(it, unlimited = { true }) is PreviewData.Mapped)
        }
        var checks = 0
        body(DEFAULT_PREVIEW_BYTES + 65536).use {
            assertNull(readPreview(it, unlimited = { ++checks == 1 }))
        }
        assertEquals(2, checks)
    }

    @Test fun unlimitedModeStillProtectsStorage() {
        val lowSpace = object : File(System.getProperty("java.io.tmpdir")) {
            override fun getUsableSpace() = 128L * 1024 * 1024
        }
        for (length in listOf(-1L, DEFAULT_PREVIEW_BYTES + 1)) {
            body(DEFAULT_PREVIEW_BYTES + 1, length).use {
                assertNull(readPreview(it, lowSpace) { true })
            }
        }
        body(Int.MAX_VALUE + 1L).use { assertNull(readPreview(it) { true }) }
    }

    @Test fun rejectOversizeAndErrors() = runBlocking {
        assertNull(downloads { _, response -> response.code(404) }.first.get(url))
        assertNull(downloads { _, response -> response.body(body(DEFAULT_PREVIEW_BYTES + 1)) }.first.get(url))
        assertNull(downloads { _, response -> response.body(body(MEMORY_THRESHOLD + 1, DEFAULT_PREVIEW_BYTES)) }.first.get(url))
    }
}
