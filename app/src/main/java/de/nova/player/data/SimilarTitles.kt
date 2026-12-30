package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Details
import de.nova.player.core.Genre
import de.nova.player.core.SourceId
import de.nova.player.source.ContentSource
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Finds titles from the same catalog that share a genre with the open title. */
object SimilarTitles {
    const val LIMIT = 12
    private const val MAX_GENRES = 3

    suspend fun load(
        source: ContentSource,
        details: Details,
        limit: Int = LIMIT
    ): List<Card> = coroutineScope {
        if (limit <= 0 || details.genres.isEmpty()) return@coroutineScope emptyList()
        // The second film source has no genre pages. Use the main film catalog then.
        val catalog = if (source.id == SourceId.HD_FILME) Sources.of(details.kind) else source
        val all = try {
            catalog.genres()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            return@coroutineScope emptyList()
        }
        val slugs = matchingSlugs(all, details.genres)
        if (slugs.isEmpty()) return@coroutineScope emptyList()
        val pages = slugs.map { slug ->
            async {
                try {
                    catalog.byGenre(slug, 1)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    emptyList()
                }
            }
        }.awaitAll()
        pick(pages, details.url, details.title, limit)
    }

    /** Slugs of catalog genres that the title names in its genres. */
    fun matchingSlugs(
        catalogGenres: List<Genre>,
        wanted: List<String>,
        max: Int = MAX_GENRES
    ): List<String> {
        val keys = wanted.map { TitleText.key(it) }.filter { it.length >= 3 }
        if (keys.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        for (genre in catalogGenres) {
            val slug = genre.slug.trim()
            if (slug.isEmpty() || slug in out) continue
            val name = TitleText.key(genre.name)
            val slugKey = TitleText.key(slug)
            val match = keys.any { key ->
                (name.length >= 3 && key.contains(name)) ||
                    (slugKey.length >= 3 && key.contains(slugKey))
            }
            if (match) out.add(slug)
            if (out.size >= max) break
        }
        return out
    }

    /** Takes the titles in turns from every genre, so no genre fills the whole row. */
    fun pick(
        pages: List<List<Card>>,
        ownUrl: String,
        ownTitle: String,
        limit: Int = LIMIT
    ): List<Card> {
        val seenUrls = HashSet<String>()
        val seenTitles = HashSet<String>()
        val own = ownUrl.trim().trimEnd('/')
        seenUrls.add(own)
        val ownKey = TitleText.key(ownTitle)
        if (ownKey.isNotEmpty()) seenTitles.add(ownKey)
        val out = ArrayList<Card>()
        // One cursor per genre: each turn takes the next usable title of a genre.
        val cursors = IntArray(pages.size)
        while (out.size < limit) {
            var progressed = false
            for (p in pages.indices) {
                val page = pages[p]
                while (cursors[p] < page.size) {
                    progressed = true
                    val card = page[cursors[p]]
                    cursors[p] += 1
                    val url = card.url.trim().trimEnd('/')
                    val titleKey = TitleText.key(card.title)
                    if (url.isEmpty() || !seenUrls.add(url)) continue
                    if (titleKey.isNotEmpty() && !seenTitles.add(titleKey)) continue
                    out.add(card)
                    break
                }
                if (out.size >= limit) break
            }
            if (!progressed) break
        }
        return out
    }
}
