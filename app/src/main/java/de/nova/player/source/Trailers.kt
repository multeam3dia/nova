package de.nova.player.source

import de.nova.player.core.Net
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URLDecoder

/**
 * Reads the trailer video from a title page and resolves the embedded video
 * of a trailer page. YouTube, Vimeo, Dailymotion and direct video files are
 * used, so the trailer button never opens an unrelated page when a video is
 * available.
 */
internal object Trailers {
    // Short limit, so a slow trailer page leaves room for an external trailer.
    private const val PAGE_TIMEOUT_SECONDS = 10L

    private val YOUTUBE = listOf(
        Regex(
            """(?:youtube\.com|youtube-nocookie\.com)/(?:watch\?(?:[^#]*?&)?v=|embed/|shorts/|v/|live/)([A-Za-z0-9_-]{6,})"""
        ),
        Regex("""youtu\.be/([A-Za-z0-9_-]{6,})""")
    )
    private val VIMEO = Regex(
        """(?i)(?:player\.)?vimeo\.com/(?:[^\s"'<>]*/)?(\d+)(?:[?#\s"'<>]|$)"""
    )
    private val DAILYMOTION = Regex(
        """(?i)(?:dailymotion\.com/(?:embed/)?video/|dai\.ly/)([A-Za-z0-9]+)"""
    )
    private val DIRECT_VIDEO = Regex(
        """(?i)^https?://[^\s"'<>\\]+\.(?:mp4|m4v|webm|m3u8|mov)(?:[?#][^\s"'<>\\]*)?$"""
    )
    private val DIRECT_VIDEO_IN_TEXT = Regex(
        """(?i)https?://[^\s"'<>\\]+\.(?:mp4|m4v|webm|m3u8|mov)(?:[?#][^\s"'<>\\]*)?"""
    )
    private val URL_PARAM = Regex("""[?&]url=([^&#]+)""")
    private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{6,}")
    private val DAILYMOTION_ID = Regex("[A-Za-z0-9]+")
    private val SCRIPT_YOUTUBE_ID = Regex(
        """(?i)\b(?:[A-Za-z0-9_]*youtube[A-Za-z0-9_]*id|yt[_-]?id)\b\s*[:=]\s*["']([A-Za-z0-9_-]{11})["']"""
    )

    /** Returns a YouTube watch link for a valid video ID, or null otherwise. */
    fun youtubeWatch(id: String): String? {
        val clean = id.trim()
        if (!YOUTUBE_ID.matches(clean)) return null
        return "https://www.youtube.com/watch?v=$clean"
    }

    fun fromDocument(doc: Element): String? {
        val explicit = explicitCandidates(doc)
        val other = otherCandidates(doc)
        // A video trailer always wins over a plain link to another page.
        for (raw in explicit) normalize(raw)?.let { return it }
        for (raw in other) normalize(raw)?.let { return it }
        // Some pages (mostly anime) name the official site as their trailer.
        for (raw in explicit) webLink(raw)?.let { return it }
        return null
    }

    private fun explicitCandidates(doc: Element): List<String> {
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
        return out
    }

    private fun otherCandidates(doc: Element): List<String> {
        val out = ArrayList<String>()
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

    /** True when [url] is a video link that the app can open as a video. */
    fun isVideo(url: String): Boolean = normalize(url) != null

    /**
     * Returns the playable video link of a trailer page. The source embeds
     * the video there (for example as a YouTube frame or player field), so
     * the page is fetched and its video link is used. When no video is found,
     * the caller can still fall back to the page link.
     */
    suspend fun resolve(raw: String, referer: String? = null): String? {
        normalize(raw)?.let { return it }
        val page = webLink(raw) ?: return null
        val (finalUrl, html) = Net.follow(page, referer, timeoutSeconds = PAGE_TIMEOUT_SECONDS)
        return videoFromPage(html, finalUrl) ?: videoFromPage(html, page)
    }

    /** Reads the first embedded video link from the HTML of a trailer page. */
    fun videoFromPage(html: String, baseUrl: String): String? {
        if (html.isBlank()) return null
        val doc = Jsoup.parse(html, baseUrl)
        // Player meta tags.
        for (el in doc.select(
            "meta[property=og:video], meta[property=og:video:url], " +
                "meta[property=og:video:secure_url], meta[name=twitter:player], " +
                "meta[itemprop=embedUrl]"
        )) {
            candidate(el.attr("content").ifBlank { el.attr("href") }, baseUrl)?.let { return it }
        }
        // Frames and video elements.
        for (el in doc.select("iframe, embed, object, video, source")) {
            val attrs = listOf(
                "src", "data-src", "data-embed-src", "data-video-url", "data-url",
                "data-iframe-src", "data-modal-iframe-src", "data-lazy-src", "data-original"
            )
            for (attr in attrs) {
                val raw = if (attr == "src") el.attr("src").ifBlank { el.absUrl("src") } else el.attr(attr)
                if (raw.isBlank()) continue
                candidate(raw, baseUrl)?.let { return it }
            }
        }
        // Player fields with a bare video ID, common on official anime sites.
        for (el in doc.select(
            "[data-ytid], [data-youtube-id], [data-youtube], [data-video-id], " +
                "[data-videoid], [data-yt]"
        )) {
            val attrs = listOf(
                "data-youtube", "data-youtube-id", "data-ytid", "data-yt",
                "data-video-id", "data-videoid"
            )
            for (attr in attrs) {
                val value = el.attr(attr).trim()
                if (value.isEmpty()) continue
                candidate(value, baseUrl)?.let { return it }
                youtubeWatch(value)?.let { return it }
            }
        }
        // Player containers that name a YouTube video with a plain data ID.
        for (el in doc.select("[data-id]")) {
            val marker = (el.className() + " " + el.id()).lowercase()
            if (!marker.contains("youtube") && !marker.contains("yt-")) continue
            youtubeWatch(el.attr("data-id"))?.let { return it }
        }
        // Plain links to a video page.
        for (el in doc.select("a[href]")) {
            candidate(el.attr("href"), baseUrl)?.let { return it }
        }
        // Players that are built in scripts, for example with escaped URLs.
        val text = html.replace("\\/", "/").replace("&amp;", "&")
        findVideo(text)?.let { return it }
        // Some official pages only name the YouTube ID in a script field.
        SCRIPT_YOUTUBE_ID.find(text)?.groupValues?.get(1)?.let { id ->
            youtubeWatch(id)?.let { return it }
        }
        DIRECT_VIDEO_IN_TEXT.find(text)?.value?.let { directVideo(it) }?.let { return it }
        return null
    }

    private fun candidate(raw: String, baseUrl: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        normalize(text)?.let { return it }
        val abs = Net.absolute(baseUrl, text) ?: return null
        return normalize(abs)
    }

    /** Keeps an http(s) link from a trailer button, also when it is not a video. */
    fun webLink(raw: String): String? {
        var text = raw.trim().replace("&amp;", "&")
        if (text.isEmpty()) return null
        if (isHttp(text)) return text
        // Some pages send the trailer through a redirect with a url parameter.
        if (text.contains("url=")) {
            val target = URL_PARAM.find(text)?.groupValues?.get(1) ?: return null
            val decoded = runCatching { URLDecoder.decode(target, "UTF-8") }.getOrDefault(target)
            if (isHttp(decoded)) return decoded
        }
        return null
    }

    private fun isHttp(text: String): Boolean =
        (text.startsWith("http://", ignoreCase = true) ||
            text.startsWith("https://", ignoreCase = true)) &&
            text.none { it.isWhitespace() }

    /** Returns a playable video link, or null for every other link. */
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
        directVideo(text)?.let { return it }
        return null
    }

    private fun directVideo(text: String): String? =
        if (DIRECT_VIDEO.matches(text)) text else null

    /** Embed player link for the in-app TV player, or null for a direct video or page. */
    fun embedLink(link: String): String? {
        val video = normalize(link) ?: return null
        val youtube = YOUTUBE_WATCH.find(video)
        if (youtube != null) {
            return "https://www.youtube-nocookie.com/embed/" +
                "${youtube.groupValues[1]}?autoplay=1&playsinline=1&rel=0"
        }
        val vimeo = VIMEO_PAGE.find(video)
        if (vimeo != null) return "https://player.vimeo.com/video/${vimeo.groupValues[1]}?autoplay=1"
        val dailymotion = DAILYMOTION_PAGE.find(video)
        if (dailymotion != null) {
            return "https://www.dailymotion.com/embed/video/${dailymotion.groupValues[1]}?autoplay=1"
        }
        return null
    }

    /** Direct video file link (mp4, webm and so on), or null for every other link. */
    fun directVideoLink(link: String): String? {
        val video = normalize(link) ?: return null
        return directVideo(video)
    }

    private val YOUTUBE_WATCH = Regex("""^https://www\.youtube\.com/watch\?v=([A-Za-z0-9_-]+)$""")
    private val VIMEO_PAGE = Regex("""^https://vimeo\.com/(\d+)$""")
    private val DAILYMOTION_PAGE = Regex("""^https://www\.dailymotion\.com/video/([A-Za-z0-9]+)$""")

    private fun find(text: String): String? {
        val youtubeId = YOUTUBE.firstNotNullOfOrNull { regex ->
            regex.find(text)?.groupValues?.get(1)
        }
        youtubeWatch(youtubeId.orEmpty())?.let { return it }
        VIMEO.find(text)?.groupValues?.get(1)?.let { id ->
            if (id.length >= 6) return "https://vimeo.com/$id"
        }
        DAILYMOTION.find(text)?.groupValues?.get(1)?.let { id ->
            if (DAILYMOTION_ID.matches(id)) return "https://www.dailymotion.com/video/$id"
        }
        return null
    }

    private fun findVideo(text: String): String? = find(text)
}
