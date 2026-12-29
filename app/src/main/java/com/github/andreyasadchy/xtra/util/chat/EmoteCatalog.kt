package com.github.andreyasadchy.xtra.util.chat

import com.github.andreyasadchy.xtra.model.chat.Emote
import com.github.andreyasadchy.xtra.model.chat.RecentEmote
import com.github.andreyasadchy.xtra.model.chat.TwitchEmote
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** One snapshot per chat. Never filter the lists used by incoming messages or autocomplete. */
internal class EmoteCatalog(
    channel: List<Emote>,
    standard: List<Emote>,
    personal: List<Emote> = emptyList(),
) {
    enum class Section { RECENT, SEVEN_TV, BETTER_TTV, TWITCH }
    sealed interface Row {
        data class Header(val section: Section) : Row
        data class Cell(val emote: Emote) : Row
        data class Empty(val section: Section?) : Row
    }

    // ChatAdapterUtils resolves an exact token in channel priority order before Twitch.
    private val byName = buildMap {
        for (source in listOf(Emote.CHANNEL_STV, Emote.CHANNEL_BTTV)) {
            channel.forEach { if (it.source == source && !it.name.isNullOrBlank()) putIfAbsent(it.name, it) }
        }
        // An excluded global or personal emote can still win in the incoming renderer.
        // Never offer a thumbnail whose text would display a different image.
        val occupied = channel.mapNotNullTo(hashSetOf()) { it.name }
        standard.forEach { if (!it.name.isNullOrBlank() && it.name !in occupied) putIfAbsent(it.name, it) }
        personal.forEach { remove(it.name) }
    }
    private val groups = byName.values.groupBy {
        when (it.source) {
            Emote.CHANNEL_STV -> Section.SEVEN_TV
            Emote.CHANNEL_BTTV -> Section.BETTER_TTV
            else -> Section.TWITCH
        }
    }

    fun rows(recent: List<RecentEmote>, query: String): List<Row> = buildList {
        val term = query.trim().removePrefix(":").trim()
        for (section in Section.entries) {
            val items = when {
                section == Section.RECENT && term.isNotEmpty() -> continue
                section == Section.RECENT -> recent.distinctBy { it.name }.mapNotNull { byName[it.name] }
                term.isEmpty() -> groups[section].orEmpty()
                else -> groups[section].orEmpty().filter { it.name.orEmpty().contains(term, ignoreCase = true) }
            }
            if (term.isNotEmpty() && items.isEmpty()) continue
            add(Row.Header(section))
            if (items.isEmpty()) add(Row.Empty(section))
            else items.forEach { add(Row.Cell(it)) }
        }
        if (isEmpty()) add(Row.Empty(null))
    }

    operator fun get(name: String): Emote? = byName[name]

    fun hasAlternative7tv(current: Emote?): Boolean {
        val choices = groups[Section.SEVEN_TV].orEmpty()
        return choices.size > 1 || (choices.isNotEmpty() && choices.first() != current)
    }

    fun randomChannel7tv(previous: Emote?): Emote? {
        val choices = groups[Section.SEVEN_TV].orEmpty()
        if (choices.size <= 1) return choices.firstOrNull()
        val index = choices.indexOf(previous)
        if (index < 0) return choices.random()
        val draw = kotlin.random.Random.nextInt(choices.size - 1)
        return choices[if (draw >= index) draw + 1 else draw]
    }

    fun used(text: String): List<String> = text.split(whitespace).filter { it in byName }.distinct()

    companion object {
        private val whitespace = Regex("\\s+")
        fun standardTwitch(sets: List<TwitchEmote>) = sets.filter { it.setId == "0" }.map {
            Emote(name = it.name, url1x = it.url1x, url2x = it.url2x, url3x = it.url3x,
                url4x = it.url4x, format = it.format, isAnimated = it.isAnimated)
        }
    }
}

/** Register before writing so that an echo arriving before the HTTP response is not lost. */
internal class PendingChatMessage(val channel: String?, val text: String) {
    private val echo = CompletableDeferred<Unit>()
    fun confirm(channelId: String?, body: String?): Boolean =
        channel == channelId && text == body?.trim() && echo.complete(Unit)

    private suspend fun confirmed(timeout: Long) = withTimeoutOrNull(timeout) { echo.await() } != null
    suspend fun recordable(result: ChatDelivery, trackedLink: Boolean, timeout: Long = 8_000L): Boolean =
        when (result) {
            ChatDelivery.ACCEPTED -> !trackedLink || confirmed(timeout)
            ChatDelivery.WRITTEN, ChatDelivery.UNCONFIRMED -> confirmed(timeout)
            else -> false
        }
}
