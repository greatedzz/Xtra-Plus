package com.github.andreyasadchy.xtra.util.chat

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dns
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/** Preserve the real request until the last interceptor, then send only to the loopback test server. */
internal class KappaServer : AutoCloseable {
    private val server = MockWebServer().apply { start() }
    private val local = server.url("/")
    val urls = ConcurrentLinkedQueue<String>()
    private val client = previewClient().dns(Dns.SYSTEM).addInterceptor { chain ->
        val request = chain.request()
        urls.add(request.url.toString())
        val target = request.url.newBuilder().scheme("http").host(local.host).port(local.port).build()
        chain.proceed(request.newBuilder().url(target).build())
    }.build()
    val store = PreviewDownloads(client)
    val requests get() = server.requestCount

    fun image(index: Int) = enqueue(PreviewFixtures.types[index], PreviewFixtures.samples[index])
    fun html(value: String) = enqueue("text/html; charset=UTF-8", value.toByteArray())
    fun enqueue(type: String, data: ByteArray, code: Int = 200) {
        server.enqueue(MockResponse.Builder().code(code).addHeader("Content-Type", type).body(Buffer().write(data)).build())
    }
    fun redirect(location: String) {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", location).build())
    }
    override fun close() {
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
        server.close()
    }
}

class KappaTest {
    @Test fun allAliasesAndDirectFormatsExcludeNavigationAndInvalidHosts() {
        for (host in PreviewFixtures.kappaHosts) {
            for (file in listOf("NwfXg0", "t/NwfXg0", "path/pic.PnG", "x.JPEG", "x.jpg", "x.GIF", "x.WebP")) {
                val url = "https://$host/$file?size=120&v=a%2Bb"
                assertEquals(url, PreviewLink.direct(url))
            }
            for (route in listOf("", "login", "register", "board", "terms", "privacy", "faq", "about", "extension",
                "board/", "LOGIN", "%6Cogin", "x.mp4", "x.webm", "x.wav", "x.svg", "t/../login")) {
                assertNull(PreviewLink.parse("https://$host/$route?file=x.gif"))
            }
        }
        assertNotNull(PreviewLink.parse("https://www.kappalol.fun/storage/user/media/123?download=1"))
        assertNull(PreviewLink.parse("https://kappa.lolNwfXg0"))
        assertNull(PreviewLink.parse("https://kappalol.fun.example.org/f.png"))
        assertNull(PreviewLink.parse("https://user@kappalol.com/a.gif"))
        assertNull(PreviewLink.parse("https://kappa.lol:8080/t/XYZ"))
    }

    @Test fun funFallsBackToViewerMetadataWhenApiReturnsNoSupportedImage() = runBlocking {
        KappaServer().use { mock ->
            mock.enqueue("image/avif", PreviewFixtures.samples[5])
            mock.html("""<meta name="twitter:image" content="/wrong.jpg">
                <META content='/og/H88l9b.jpg?x=a%2Bb&amp;y=c' property='og:image'>""")
            mock.image(0)
            val input = "https://kappalol.fun/H88l9b"
            val data = mock.store.get(input) as PreviewData.Small
            assertArrayEquals(PreviewFixtures.samples[0], data.bytes)
            assertEquals(listOf("https://kappalol.fun/api/v1/files/H88l9b/download", input,
                "https://kappalol.fun/og/H88l9b.jpg?x=a%2Bb&y=c"), mock.urls.toList())
            assertSame(data, mock.store.get(input))
            assertEquals(3, mock.requests)
        }
    }

    @Test fun funAlsoAcceptsExtensionlessDirectFilesAndApiRedirectBackToViewer() = runBlocking {
        KappaServer().use { mock ->
            val direct = "https://www.kappalol.fun/api/assets/AA/file?size=120"
            mock.image(1)
            assertNotNull(mock.store.get(direct))
            mock.redirect("/H88l9b")
            mock.html("""<meta property="og:image" content="/storage/CC/original">""")
            mock.image(2)
            assertNotNull(mock.store.get("https://kappalol.fun/H88l9b"))
            assertEquals(listOf(direct, "https://kappalol.fun/api/v1/files/H88l9b/download",
                "https://kappalol.fun/H88l9b", "https://kappalol.fun/storage/CC/original"), mock.urls.toList())
        }
    }

    @Test fun twitterFallbackUsesFinalPageBaseAndOnlyFirst32KiB() = runBlocking {
        KappaServer().use { mock ->
            mock.redirect("https://www.kappa.lol/viewer")
            mock.html("""<meta content="photo.png" name="twitter:image">""")
            mock.enqueue("Image/PNG; charset=binary", PreviewFixtures.samples[1])
            val image = mock.store.get("https://kappa.lol/abc") as PreviewData.Small
            assertArrayEquals(PreviewFixtures.samples[1], image.bytes)
            assertEquals("https://www.kappa.lol/photo.png", mock.urls.last())
            mock.html("a".repeat(32 * 1024) + """<meta property="og:image" content="/late.gif">""")
            assertNull(mock.store.get("https://kappalol.com/late"))
            assertEquals(4, mock.requests)
        }
    }

    @Test fun unsafeDestinationsAndNonMediaNeverReachAnotherRequest() = runBlocking {
        KappaServer().use { mock ->
            for (target in listOf("https://kappalol.fun/other.jpg", "http://kappa.lol/x.gif", "https://127.0.0.1/x.png",
                "https://i.imgur.com/media.png", "/board", "//kappa.lol.example.net/a.gif")) {
                mock.redirect(target)
                assertNull(mock.store.get("https://kappalol.com/NwfXg0"))
            }
            mock.html("""<meta property='og:image' content='https://kappalol.fun/og/x.jpg'>""")
            assertNull(mock.store.get("https://kappalol.com/NwfXg0"))
            for (type in listOf("video/mp4", "audio/mpeg", "image/avif", "image/webp", "application/octet-stream", "image/jpeg")) {
                mock.enqueue(type, PreviewFixtures.samples[1])
                assertNull(mock.store.get("https://kappalol.com/t/NwfXg0"))
            }
            assertNull(mock.store.get("https://kappalol.fun/login"))
            assertNull(mock.store.get("https://kappalol.com/board"))
            assertEquals(13, mock.requests)
        }
    }

    @Test fun webpChecksBothRiffContainerAndWebpChunkBeforeCaching() = runBlocking {
        KappaServer().use { mock ->
            val url = "https://i.kappa.lol/photo.webp"
            for (fake in listOf("RIFF1234WAVEfmt ", "RIFF1234AVI LIST", "RIFF1234WEBPVP8?", "RIFF1234WEBPVP8")) {
                mock.enqueue("image/webp", fake.toByteArray())
                assertNull(mock.store.get(url))
            }
            mock.image(4)
            assertArrayEquals(PreviewFixtures.samples[4], (mock.store.get(url) as PreviewData.Small).bytes)
            assertEquals(5, mock.requests)
        }
    }

    @Test fun resolvedUrlsSurviveByteEvictionAndDropLeastRecentlyUsedAt200() = runBlocking {
        val pages = AtomicInteger()
        val store = PreviewDownloads(previewClient().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_2).message("OK")
            if (!path.startsWith("/t/")) {
                pages.incrementAndGet()
                response.code(302).header("Location", "/t$path").body("".toResponseBody())
            } else {
                response.code(200).header("Content-Type", "image/png").body(PreviewFixtures.samples[1].toResponseBody())
            }
            response.build()
        }.build())
        suspend fun fetch(i: Int) = assertNotNull(store.get("https://kappa.lol/id$i"))
        fetch(0)
        fetch(1)
        (2..199).map { async { fetch(it) } }.awaitAll()
        fetch(0) // Encoded file evicted, but its resolved URL is still warm.
        assertEquals(200, pages.get())
        fetch(200)
        fetch(1) // Oldest mapping was evicted after adding number 201.
        assertEquals(202, pages.get())
    }
}
