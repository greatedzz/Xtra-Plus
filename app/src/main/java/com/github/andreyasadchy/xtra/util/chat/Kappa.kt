package com.github.andreyasadchy.xtra.util.chat

import okhttp3.ResponseBody
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import java.net.URI

/** The two services do not share IDs, credentials or redirect destinations. */
internal enum class Kappa {
    FUN, LOL;

    fun accepts(uri: URI): Boolean {
        val path = uri.path
        if (path.isBlank() || path == "/" || path.startsWith("//") || '\\' in path ||
            path.split('/').any { it == "." || it == ".." } ||
            path.drop(1).substringBefore('/').lowercase() in excluded) return false
        if (imageFile.matches(path)) return true
        if (viewerId(uri) != null) return true
        if (this == LOL) return thumbnail.matches(uri.rawPath)
        // FUN has multiple extensionless file routes, including API downloads.
        return path.substringAfterLast('.').lowercase() !in unsupported
    }

    fun viewerId(uri: URI) = viewer.matchEntire(uri.rawPath)?.groupValues?.get(1)

    fun destination(base: String, reference: String): String? {
        val resolved = try {
            URI(base).resolve(URI(reference)).toString()
        } catch (_: java.net.URISyntaxException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        val checked = PreviewLink.direct(resolved) ?: return null
        return checked.takeIf { forHost(URI(it).host.lowercase()) == this }
    }

    fun metadata(base: String, html: String): String? {
        var twitter: String? = null
        for (tag in meta.findAll(html)) {
            val attributes = attribute.findAll(tag.value).associate {
                it.groupValues[1].lowercase() to it.groupValues.drop(2).first { value -> value.isNotEmpty() }
            }
            val key = (attributes["property"] ?: attributes["name"])?.lowercase()
            if (key != "og:image" && key != "twitter:image") continue
            val reference = attributes["content"]?.trim()?.replace("&amp;", "&", true) ?: continue
            if (reference.isEmpty()) continue
            val url = destination(base, reference)?.takeIf { it != base } ?: continue
            if (key == "og:image") return url
            if (twitter == null) twitter = url
        }
        return twitter
    }

    companion object {
        const val HTML_LIMIT = 32L * 1024
        const val ACCEPT = "image/png, image/jpeg, image/gif, image/webp"
        private val viewer = Regex("/([A-Za-z0-9_-]+)/?")
        private val thumbnail = Regex("/t/[A-Za-z0-9_-]+/?")
        private val imageFile = Regex("""/.+\.(png|jpe?g|gif|webp)""", RegexOption.IGNORE_CASE)
        private val excluded = setOf("login", "register", "board", "terms", "privacy", "faq", "about", "extension")
        private val unsupported = setOf("mp4", "webm", "mov", "mp3", "m4a", "wav", "ogg", "avi", "avif", "svg", "pdf")
        private val meta = Regex("""<meta\s+[^>]{1,8192}>""", RegexOption.IGNORE_CASE)
        private val attribute = Regex("""\s(property|name|content)\s*=\s*(?:"([^"]+)"|'([^']+)'|([^\s"'>]+))""", RegexOption.IGNORE_CASE)

        fun forHost(host: String) = when (host) {
            "kappalol.fun", "www.kappalol.fun" -> FUN
            "kappalol.com", "www.kappalol.com", "kappa.lol", "www.kappa.lol", "i.kappa.lol" -> LOL
            else -> null
        }

        private val png = "89504e470d0a1a0a".decodeHex()
        private val jpeg = "ffd8ff".decodeHex()
        private val gif87 = "GIF87a".encodeUtf8()
        private val gif89 = "GIF89a".encodeUtf8()
        private val riff = "RIFF".encodeUtf8()
        private val webp = "WEBPVP8".encodeUtf8()

        // Inspect only the signature without consuming the stream or loading video into memory.
        fun matchesImage(type: String?, body: ResponseBody): Boolean = when (type) {
            "image/png" -> body.source().rangeEquals(0, png)
            "image/jpeg" -> body.source().rangeEquals(0, jpeg)
            // RIFF alone can also mean WAV or AVI. WebP starts with a VP8, VP8L or VP8X chunk.
            "image/webp" -> body.source().run {
                rangeEquals(0, riff) && rangeEquals(8, webp) && request(16) &&
                    when (buffer[15].toInt().toChar()) {
                        ' ', 'L', 'X' -> true
                        else -> false
                    }
            }
            "image/gif" -> body.source().rangeEquals(0, gif87) || body.source().rangeEquals(0, gif89)
            else -> false
        }
    }
}
