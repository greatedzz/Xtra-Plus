package com.github.andreyasadchy.xtra.util.chat

import com.github.andreyasadchy.xtra.util.Diagnostics
import com.github.andreyasadchy.xtra.util.EmoteProxy
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.net.Proxy

class PreviewOptionsTest {
    @After fun reset() {
        Diagnostics.configure(false)
        EmoteProxy.select(null)
    }

    @Test fun giphyUsesCanonicalFileAndKeepsOriginalFallback() {
        val token = "v1." + "aZ9".repeat(55)
        val original = "https://media2.giphy.com/media/$token/Abcdef12345/giphy.gif?x=1"
        val short = "https://media.giphy.com/media/Abcdef12345/giphy.gif"
        assertEquals(listOf(short, original), PreviewLink.parse(original)?.sources)
        assertEquals(listOf(short), PreviewLink.parse(short)?.sources)
        assertEquals(original, PreviewLink.direct(original))
        assertEquals(original, PreviewLink.giphyPaste(original))
        assertNull(PreviewLink.giphyPaste("content://example/foo.gif"))
        assertNull(PreviewLink.giphyPaste("hello $original"))
        assertNull(PreviewLink.giphyPaste("https://i.imgur.com/media/Abcdef12345/giphy.gif"))
        assertNull(PreviewLink.direct("https://7tv.app/emotes/01FHPDFPMG000DWASEV07BSCYM"))
        assertNull(PreviewLink.parse(original.replace("giphy.com","giphy.com.evil.example")))
        val other = original.replace("giphy.gif", "200w.gif")
        assertEquals(listOf(other), PreviewLink.parse(other)?.sources)
    }

    @Test fun onlyEmotesUseConfiguredProxy() {
        val base = OkHttpClient()
        val image = "https://cdn.7tv.app/emote/ABC/3x.webp"
        assertNull(EmoteProxy.forUrl(image, base))
        EmoteProxy.select(EmoteProxy.parse("proxy.example", "8090", "", ""))
        listOf(image, "https://cdn.betterttv.net/emote/123/1x", "https://7tv.io/v3/emote-sets/global",
            "https://7tv.io/v3/users/twitch/12","https://api.betterttv.net/3/cached/emotes/global",
            "https://api.betterttv.net/3/cached/users/twitch/12").forEach {
            val client = EmoteProxy.forUrl(it, base)!!
            assertEquals(Proxy.Type.HTTP, client.proxy?.type())
            assertSame(base.dispatcher, client.dispatcher)
            assertFalse(client.followRedirects)
        }
        listOf("https://usher.ttvnw.net/api/channel/hls/live.m3u8", "https://gql.twitch.tv/gql",
            "https://i.imgur.com/im.gif","https://cdn.7tv.app/badge/xyz","https://cdn.7tv.app.evil.com/emote/12",
            "https://cdn.7tv.app/emote/../avatar", "https://7tv.io/v3/users/12/presences",
            "https://api.betterttv.net:444/3/cached/emotes/global","http://cdn.7tv.app/emote/id",
            "https://events.7tv.io/v3","https://cdn.frankerfacez.com/emote/example").forEach {
            assertFalse(it, EmoteProxy.supports(it.toHttpUrl()))
        }
        EmoteProxy.select(null)
        assertNull(EmoteProxy.forUrl(image, base))
    }

    @Test fun rejectAmbiguousProxyAddresses() {
        for (host in listOf("", "http://host", "host:80", "proxy.example/a", "user@host", "a b")) {
            assertNull(host, EmoteProxy.parse(host, "8080", "", ""))
        }
        for (port in listOf("", "0", "-1", "65536")) assertNull(EmoteProxy.parse("example.org", port, "", ""))
        assertNull(EmoteProxy.parse("example.org","8080","","secret"))
        assertNotNull(EmoteProxy.parse("127.0.0.1","8080","user","pass"))
    }

    @Test fun loggingIsOptInBoundedAndClearedOnDisable() {
        Diagnostics.record(Diagnostics.Event.CHAT_MESSAGE)
        assertTrue(Diagnostics.snapshot().isEmpty())
        Diagnostics.configure(true)
        repeat(2100) { Diagnostics.record(Diagnostics.Event.HTTP, it.toLong()) }
        val text = Diagnostics.snapshot()
        assertTrue(text.endsWith("HTTP 2099"))
        assertEquals(1500, text.lines().size)
        Diagnostics.configure(false)
        assertTrue(Diagnostics.snapshot().isEmpty())
    }
}
