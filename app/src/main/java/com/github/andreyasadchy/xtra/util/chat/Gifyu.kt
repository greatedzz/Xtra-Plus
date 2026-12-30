package com.github.andreyasadchy.xtra.util.chat

import java.net.URI

/** Only the named Gifyu file servers and public image pages. Never run page code. */
internal object Gifyu {
    private val hosts = (1..15).map { "s$it.gifyu.com" }.toSet() + setOf("gifyu.com", "www.gifyu.com", "i.gifyu.com")
    private val image = Regex("/images/[A-Za-z0-9._%/-]{1,1024}", RegexOption.IGNORE_CASE)
    private val page = Regex("/image/[A-Za-z0-9._%-]{1,240}/?")
    private val meta = Regex("""<meta\s+[^>]{1,4096}>""", RegexOption.IGNORE_CASE)
    private val attr = Regex("""\s(property|name|content)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    fun accepts(host: String, path: String): Boolean {
        if (host !in hosts || ".." in path || "%2e" in path.lowercase()) return false
        return image.matches(path) || ((host == "gifyu.com" || host == "www.gifyu.com") && page.matches(path))
    }

    fun isPage(url: String): Boolean {
        val uri = URI(url)
        return (uri.host.equals("gifyu.com", true) || uri.host.equals("www.gifyu.com", true)) && page.matches(uri.rawPath)
    }

    // Only the canonical short file IDs have this sibling on the same Gifyu CDN.
    // Never forward signed queries, guess a different server or recurse on .md files.
    private val canonical = Regex("""/images/([A-Za-z0-9]{5,12})[.](gif|jpg|jpeg|png|webp)""")

    fun medium(url: String): String? {
        val uri = URI(url)
        if (uri.host?.lowercase() !in hosts || uri.rawQuery != null || PreviewLink.direct(url) == null) return null
        val (id, ext) = canonical.matchEntire(uri.rawPath)?.destructured ?: return null
        return uri.resolve("/images/$id.md.$ext").toString()
    }

    fun original(html: String): String? {
        for (tag in meta.findAll(html)) {
            val attributes = attr.findAll(tag.value).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val key = attributes["property"] ?: attributes["name"]
            if (key != "og:image" && key != "og:image:secure_url" && key != "twitter:image") continue
            val url = attributes["content"]?.replace("&amp;", "&") ?: continue
            val checked = PreviewLink.direct(url) ?: continue
            val uri = URI(checked)
            if (uri.host.lowercase() in hosts && image.matches(uri.rawPath)) return checked
        }
        return null
    }
}
