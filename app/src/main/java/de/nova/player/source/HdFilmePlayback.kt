package de.nova.player.source

import de.nova.player.core.Hoster
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.core.Stream
import de.nova.player.stream.Extractors
import kotlinx.coroutines.CancellationException
import org.jsoup.Jsoup

/** Resolves HD-Filme playback: play link, devideosrc embed and hoster sources. */
internal object HdFilmePlayback {

    const val DEVIDEOSRC = "https://devideosrc.co"

    suspend fun hosters(pageUrl: String): List<Hoster> {
        try {
            val base = SourceDomains.base(SourceId.HD_FILME)
            val links = SourceDomains.html(SourceId.HD_FILME, pageUrl) { doc ->
                HdFilmeParser.playLinks(doc, base)
            }
            var embed = links.embedUrl
            if (embed == null) {
                val playUrl = links.playUrl ?: return emptyList()
                val (finalUrl, body) = Net.follow(
                    SourceDomains.rewrite(SourceId.HD_FILME, playUrl),
                    pageUrl
                )
                if (HdFilmeParser.blockedPage(body)) return emptyList()
                val iframe = Jsoup.parse(body, finalUrl)
                    .selectFirst("iframe[src]")
                    ?.attr("src")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { Net.absolute(finalUrl, it) }
                embed = when {
                    iframe != null -> iframe
                    finalUrl.contains("devideosrc.co") &&
                        HdFilmeParser.resolvePayload(finalUrl, body) != null -> finalUrl
                    else -> return emptyList()
                }
            }
            val (finalEmbed, embedHtml) = Net.follow(embed, pageUrl)
            val payload = HdFilmeParser.resolvePayload(finalEmbed, embedHtml)
                ?: return emptyList()
            val raw = Net.apiPostJson(
                "$DEVIDEOSRC/api/resolve",
                payload,
                mapOf("Referer" to finalEmbed, "Origin" to DEVIDEOSRC)
            )
            return HdFilmeParser.resolveSources(raw)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return emptyList()
        }
    }

    suspend fun resolve(hoster: Hoster, pageUrl: String): Stream =
        if (HdFilmeParser.isDirectMedia(hoster.url)) {
            Stream(hoster.url, pageUrl)
        } else {
            Extractors.resolve(hoster.name, hoster.url, pageUrl)
        }
}
