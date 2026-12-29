package com.github.andreyasadchy.xtra.util.chat

import com.github.andreyasadchy.xtra.model.chat.Emote
import com.github.andreyasadchy.xtra.model.chat.RecentEmote
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EmoteCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun offlineCorruptAndSuccessfulRefreshAreIsolatedByChannelAndService() = runBlocking {
        val store = EmoteSetCache(folder.root)
        store.write("42.stv", "old")
        store.write("42.bttv", "other")
        val changes = mutableListOf<String>()
        suspend fun refresh(loaded: Boolean, response: String?) {
            refreshEmoteSet(store, "42.stv", loaded, {
                check(it != "malformed")
                EmoteSet(listOf(Emote(it)))
            }, { response ?: error("offline") }) { changes += it.items.single().name!! }
        }
        refresh(false, null)
        refresh(true, "malformed")
        assertEquals(listOf("old"), changes)
        assertEquals("old", store.read("42.stv"))
        refresh(true, "new")
        assertEquals(listOf("old", "new"), changes)
        assertEquals("new", store.read("42.stv"))
        assertEquals("other", store.read("42.bttv"))
        assertNull(store.read("43.stv"))
        assertNull(store.read("../42.stv"))
        folder.root.resolve("42.stv").writeText("incomplete")
        refresh(false, "recovered")
        assertEquals("recovered", store.read("42.stv"))
    }

    @Test fun largeQueuesPrioritizeHistoryAndAlternateProvidersWithoutDuplicates() {
        val items = List(3000) { i ->
            val stv = i % 2 == 0
            val host = if (stv) "cdn.7tv.app" else "cdn.betterttv.net"
            Emote("em$i", url1x = "https://$host/emote/$i/1x.webp", url4x = "https://$host/emote/$i/4x.webp",
                source = if (stv) Emote.CHANNEL_STV else Emote.CHANNEL_BTTV, format = "webp")
        }
        val invalid = Emote("bad", url1x = "https://cdn.7tv.app.invalid/emote/id", source = Emote.CHANNEL_STV)
        val catalog = EmoteCatalog(listOf(invalid) + items, emptyList())
        val queue = EmotePrefetch.plan(catalog, listOf(RecentEmote("em2998", 1)), "4")
        assertEquals(80, queue.size)
        assertEquals(80, queue.distinct().size)
        assertEquals(items[2998].url4x, queue.first().first)
        assertTrue(queue.take(6).any { "betterttv" in it.first })
        assertTrue(queue.all { it.first.endsWith("/4x.webp") && it.second })
    }
}
