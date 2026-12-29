package com.github.andreyasadchy.xtra.util.chat

import java.net.URI
import java.net.URISyntaxException

internal data class PreviewLink(val sources: List<String>, val emote: Boolean) {
    val sevenTV: Boolean get() = emote && URI(sources.first()).host.equals("cdn.7tv.app", true)

    companion object {
        private val hosts = setOf(
            "tubbo.lol", "kappalol.fun", "iili.io", "i.imgur.com", "i.ibb.co",
            "i.postimg.cc", "files.catbox.moe", "litter.catbox.moe", "cdn.discordapp.com",
            "static-cdn.jtvnw.net", "cdn.7tv.app", "cdn.betterttv.net", "cdn.frankerfacez.com"
        )
        private val media = Regex("""media[0-9]*\.(giphy|tenor)\.com""")
        private val giphyFile = Regex("/media/(?:v1[.][A-Za-z0-9_=-]+/)?([A-Za-z0-9]{5,64})/giphy[.]gif")
        private val pages = setOf("7tv.app", "www.7tv.app", "7tv.io", "www.7tv.io")
        private val path = Regex("/emotes?/([a-fA-F0-9]{24}|[a-zA-Z0-9]{26})/?")

        fun trackSend(message: String, replyId: String?): Boolean =
            (replyId != null || !message.startsWith("/")) && message.contains("https://", ignoreCase = true) &&
                message.split(' ').any { parse(it) != null }

        fun giphyPaste(value: String): String? {
            // The editor and outgoing message must keep exactly the URL the user chose.
            // Short CDN variants are for preview downloads only.
            val link = parse(value) ?: return null
            return value.takeIf { link.sources.first().startsWith("https://media.giphy.com/media/") &&
                    link.sources.first().endsWith("/giphy.gif") }
        }

        // Only direct file URLs can be fetched. A 7TV page must resolve to its CDN first.
        fun direct(value: String): String? {
            val url = value.substringBefore('#')
            return parse(value)?.sources?.firstOrNull { it == url }
        }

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
            if (host !in hosts && !media.matches(host) && !Gifyu.accepts(host, uri.rawPath)) return null
            if (host.endsWith(".giphy.com")) {
                giphyFile.matchEntire(uri.rawPath)?.let {
                    val short = "https://media.giphy.com/media/${it.groupValues[1]}/giphy.gif"
                    return PreviewLink(listOf(short, value.substringBefore('#')).distinct(), false)
                }
            }
            val isEmote = when (host) {
                "cdn.7tv.app", "cdn.betterttv.net", "cdn.frankerfacez.com" -> uri.rawPath.startsWith("/emote/")
                "static-cdn.jtvnw.net" -> uri.rawPath.startsWith("/emoticons/")
                else -> false
            }
            return PreviewLink(listOf(value.substringBefore('#')), isEmote)
        }
    }
}
