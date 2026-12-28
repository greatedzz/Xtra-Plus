package com.github.andreyasadchy.xtra.util

import java.util.ArrayDeque

/** Allow only predefined event names and numbers. Never accept URLs, exceptions or chat text. */
internal object Diagnostics {
    const val KEY = "plus_diagnostics"
    enum class Event {
        START, FOREGROUND, BACKGROUND, LOW_MEMORY, PLAYER_STATE, PLAYER_ERROR,
        IRC, WRITE_SOCKET, EVENT_SUB, PUBSUB, STV_SOCKET, CHAT_MESSAGE,
        SEND_GQL, SEND_HELIX, SEND_SOCKET, SEND_ACCEPTED, SEND_WRITTEN, SEND_ECHO, SEND_NO_ECHO,
        SEND_UNCONFIRMED, SEND_REJECTED, SEND_DUPLICATE, SEND_LINKS, SEND_MODERATION, SEND_LIMIT,
        SEND_RULES, SEND_AUTH, SEND_INTEGRITY, SEND_TOO_LONG, SEND_OFFLINE,
        HTTP, NETWORK_ERROR, EMOTE_PROXY, EMOTE_PROXY_HTTP, EMOTE_PROXY_ERROR,
        PREVIEW_HTTP, PREVIEW_ERROR, PREVIEW_REJECTED, PREVIEW_BYTES,
        PREVIEW_CACHE, PREVIEW_CANCEL, PREVIEW_FRAME, PREVIEW_TIMEOUT, PREVIEW_LIMIT, PREVIEW_IO, PREVIEW_DECODE_ERROR, PREVIEW_SHOWN, EMOTE_MATCHES
    }
    private const val LIMIT = 1500
    private val lines = ArrayDeque<String>()
    private var start = 0L
    @Volatile var enabled = false
        private set

    @Synchronized fun configure(value: Boolean) {
        enabled = value
        lines.clear()
        start = System.nanoTime()
        if (value) record(Event.START)
    }

    fun record(event: Event, value: Long? = null) {
        if (!enabled) return
        synchronized(this) {
            if (!enabled) return
            if (lines.size == LIMIT) lines.removeFirst()
            val ms = (System.nanoTime() - start) / 1_000_000
            lines.addLast("+${ms}ms $event" + (value?.let { " $it" } ?: ""))
        }
    }

    @Synchronized fun snapshot(): String = lines.joinToString("\n")
}
