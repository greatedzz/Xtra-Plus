package com.github.andreyasadchy.xtra.util.chat

import java.net.URI
import java.net.URISyntaxException

internal data class PreviewLink(val sources: List<String>, val emote: Boolean) {
    companion object {
        private val hosts = setOf(
            "tubbo.lol", "kappalol.fun", "iili.io", "i.imgur.com", "i.ibb.co",
            "i.postimg.cc", "files.catbox.moe", "litter.catbox.moe", "cdn.discordapp.com",
            "static-cdn.jtvnw.net", "cdn.7tv.app", "cdn.betterttv.net", "cdn.frankerfacez.com"
        )
        private val media = Regex("""media[0-9]*\.(giphy|tenor)\.com""")
        private val pages = setOf("7tv.app", "www.7tv.app", "7tv.io", "www.7tv.io")
        private val path = Regex("/emotes?/([a-fA-F0-9]{24}|[a-zA-Z0-9]{26})/?")

        fun parse(value: String): PreviewLink? {
            if (value.length > 4096 || !value.startsWith("https://", ignoreCase = true)) return null
            val uri = try {
                URI(value)
            } catch (_: URISyntaxException) {
                return null
            }
            val host = uri.host?.lowercase() ?: return null
            val authority = uri.rawAuthority.lowercase()
            if (authority != host && authority != "$host:443") return null
            if (host in pages) {
                val id = path.matchEntire(uri.rawPath)?.groupValues?.get(1) ?: return null
                val normalized = if (id.length == 26) id.uppercase() else id.lowercase()
                return PreviewLink((3 downTo 1).map { "https://cdn.7tv.app/emote/$normalized/${it}x.webp" }, true)
            }
            if (host !in hosts && !media.matches(host)) return null
            val isEmote = when (host) {
                "cdn.7tv.app", "cdn.betterttv.net", "cdn.frankerfacez.com" -> uri.rawPath.startsWith("/emote/")
                "static-cdn.jtvnw.net" -> uri.rawPath.startsWith("/emoticons/")
                else -> false
            }
            return PreviewLink(listOf(value.substringBefore('#')), isEmote)
        }
    }
}
