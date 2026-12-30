package de.nova.player.source

import org.jsoup.nodes.Element
import java.net.URLDecoder

/**
 * Reads the trailer video from a title page. Only YouTube links are used, so
 * the trailer button never opens an unrelated page.
 */
internal object Trailers {
    private val YOUTUBE = listOf(
        Regex(
            """(?:youtube\.com|youtube-nocookie\.com)/(?:watch\?(?:[^#]*?&)?v=|embed/|shorts/|v/)([A-Za-z0-9_-]{6,})"""
        ),
        Regex("""youtu\.be/([A-Za-z0-9_-]{6,})""")
    )
    private val URL_PARAM = Regex("""[?&]url=([^&#]+)""")
    private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{6,}")

    /** Returns a YouTube watch link for a valid video ID, or null otherwise. */
    fun youtubeWatch(id: String): String? {
        val clean = id.trim()
        if (!YOUTUBE_ID.matches(clean)) return null
        return "https://www.youtube.com/watch?v=$clean"
    }

    fun fromDocument(doc: Element): String? {
        for (raw in candidates(doc)) {
            val url = normalize(raw)
            if (url != null) return url
        }
        return null
    }

    private fun candidates(doc: Element): List<String> {
        val out = ArrayList<String>()
        // Trailer button with the link in data-trailer-url (series and anime pages).
        for (el in doc.select("[data-trailer-url]")) out.add(el.attr("data-trailer-url"))
        // Trailer dialog with an embed frame or an external link.
        for (el in doc.select(
            "#trailerModal iframe, #trailerModal a[href], " +
                ".movie-trailer-modal iframe, .movie-trailer-modal a[href]"
        )) {
            for (attr in listOf("data-embed-src", "data-src", "src", "href")) {
                val value = el.attr(attr)
                if (value.isNotBlank()) out.add(value)
            }
        }
        // Other pages name the trailer in the link text or use an embed frame.
        for (el in doc.select("a[href]")) {
            val name = (el.text() + " " + el.attr("title") + " " + el.attr("aria-label")).trim()
            if (name.contains("trailer", ignoreCase = true)) out.add(el.attr("href"))
        }
        for (el in doc.select("iframe")) {
            for (attr in listOf("data-embed-src", "data-src", "src")) {
                val value = el.attr(attr)
                if (value.isNotBlank()) out.add(value)
            }
        }
        return out
    }

    /** Returns a YouTube watch link, or null for every other link. */
    fun normalize(raw: String): String? {
        var text = raw.trim().replace("&amp;", "&")
        if (text.isEmpty()) return null
        find(text)?.let { return it }
        // Some pages send the trailer through a redirect with a url parameter.
        if (text.contains("url=")) {
            val target = URL_PARAM.find(text)?.groupValues?.get(1) ?: return null
            text = runCatching { URLDecoder.decode(target, "UTF-8") }.getOrDefault(target)
            find(text)?.let { return it }
        }
        return null
    }

    private fun find(text: String): String? {
        val id = YOUTUBE.firstNotNullOfOrNull { regex ->
            regex.find(text)?.groupValues?.get(1)
        } ?: return null
        return youtubeWatch(id)
    }
}
