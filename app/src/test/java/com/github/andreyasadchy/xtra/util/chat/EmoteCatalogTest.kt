package com.github.andreyasadchy.xtra.util.chat

import com.github.andreyasadchy.xtra.model.chat.Emote
import com.github.andreyasadchy.xtra.model.chat.RecentEmote
import com.github.andreyasadchy.xtra.model.chat.TwitchEmote
import com.github.andreyasadchy.xtra.util.chat.EmoteCatalog.Row
import com.github.andreyasadchy.xtra.util.chat.EmoteCatalog.Section
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EmoteCatalogTest {
    private val channel = listOf(
        Emote("Wow", source = Emote.CHANNEL_BTTV), Emote("Wow", source = Emote.CHANNEL_STV),
        Emote("WowTwo", source = Emote.CHANNEL_BTTV), Emote("Global", source = Emote.GLOBAL_STV),
        Emote("Mine", source = Emote.PERSONAL_STV), Emote("Other", source = Emote.CHANNEL_FFZ),
        Emote("All", source = Emote.GLOBAL_BTTV)
    )
    private val twitch = EmoteCatalog.standardTwitch(listOf(
        TwitchEmote("1", "Kappa", setId = "0"), TwitchEmote("2", "Wow", setId = "0"),
        TwitchEmote("3", "Sub", setId = "123"), TwitchEmote("4", "Unknown")
    ))
    private val menu = EmoteCatalog(channel, twitch)
    private val history = listOf("WowTwo", "Gone", "Kappa", "WowTwo").map { RecentEmote(it, 1) }

    @Test fun onlyAllowedSourcesAreListedInRenderOrder() {
        val rows = menu.rows(emptyList(), "")
        assertEquals(Section.entries, rows.filterIsInstance<Row.Header>().map { it.section })
        assertEquals(Row.Empty(Section.RECENT), rows[1])
        val cells = rows.filterIsInstance<Row.Cell>().map { it.emote }
        assertEquals(listOf("Wow", "WowTwo", "Kappa"), cells.map { it.name })
        assertEquals(Emote.CHANNEL_STV, cells.first().source)
        assertEquals(Emote.CHANNEL_BTTV, cells[1].source)
        assertEquals(7, channel.size)
    }

    @Test fun hiddenSetsNeverOfferAConflictingThumbnail() {
        val global = Emote("Kappa", source = Emote.GLOBAL_FFZ)
        val personal = Emote("Wow", source = Emote.PERSONAL_STV)
        val masked = EmoteCatalog(channel + global, twitch, listOf(personal))
        assertEquals(listOf("WowTwo"), masked.used("Wow Kappa WowTwo"))
        assertEquals(listOf("Wow", "Kappa"), menu.used("Wow Kappa"))
    }

    @Test fun searchExcludesHistorySupportsColonAndSubstring() {
        val results = menu.rows(history, " :Ow ")
        assertEquals(listOf("Wow", "WowTwo"), results.filterIsInstance<Row.Cell>().map { it.emote.name })
        assertEquals(results, menu.rows(history, "ow"))
        assertEquals(listOf(Row.Empty(null)), menu.rows(history, "Global"))
        assertEquals(Section.TWITCH, (menu.rows(history, "aPp").first() as Row.Header).section)
    }

    @Test fun historyFiltersUnavailableTokensOnChannelChangeAndReappearsOnReturn() {
        fun recent(catalog: EmoteCatalog) = catalog.rows(history, "").drop(1)
            .takeWhile { it !is Row.Header }.filterIsInstance<Row.Cell>().map { it.emote.name }
        assertEquals(listOf("WowTwo", "Kappa"), recent(menu))
        assertEquals(listOf("Kappa"), recent(EmoteCatalog(emptyList(), twitch)))
        assertTrue(recent(EmoteCatalog(emptyList(), emptyList())).isEmpty())
        assertEquals(listOf("WowTwo", "Kappa"), recent(menu))
        assertEquals(listOf("Kappa", "Wow"), menu.used("Kappa  Wow Kappa wow wow! Sub Global"))
    }

    @Test fun writesNeedAnOwnEchoAndRejectionsNeverEnterHistory() = runBlocking {
        val ticket = PendingChatMessage("first", "Wow")
        assertFalse(ticket.confirm("second", "Wow"))
        assertFalse(ticket.confirm("first", "WowTwo"))
        assertFalse(ticket.recordable(ChatDelivery.WRITTEN, false, 5))
        assertFalse(ticket.recordable(ChatDelivery.UNCONFIRMED, false, 5))
        assertTrue(ticket.recordable(ChatDelivery.ACCEPTED, false))
        assertFalse(ticket.recordable(ChatDelivery.ACCEPTED, true, 5))
        assertTrue(ticket.confirm("first", "Wow "))
        assertFalse(ticket.confirm("first", "Wow"))
        for (result in ChatDelivery.entries) {
            assertEquals(result.submitted || result == ChatDelivery.UNCONFIRMED, ticket.recordable(result, true))
        }
    }
}
