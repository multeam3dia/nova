package de.nova.player.ui

import de.nova.player.core.Card
import de.nova.player.core.Genre
import de.nova.player.core.Kind

/**
 * Groups small genres into "Sonstige" for the genre bar only. The source
 * genres and all internal data stay unchanged.
 */
internal object GenreGrouping {
    const val MIN_TITLES = 10
    const val OTHER_NAME = "Sonstige"
    const val OTHER_SLUG = "sonstige"

    /** Slugs of genres with fewer than [MIN_TITLES] titles on their first page. */
    fun smallSlugs(genres: List<Genre>, counts: Map<String, Int?>): List<String> =
        genres.filter { genre ->
            counts[genre.slug]?.let { it < MIN_TITLES } == true
        }.map { it.slug }

    /**
     * The genre list for the UI. Small genres are replaced by one "Sonstige"
     * entry. An existing "Sonstige" genre from the source is merged into it.
     */
    fun uiGenres(genres: List<Genre>, counts: Map<String, Int?>): List<Genre> {
        val small = smallSlugs(genres, counts)
        if (small.isEmpty()) return genres
        val smallSet = small.toSet()
        val rest = genres.filterNot { it.slug in smallSet || it.slug == OTHER_SLUG }
        return rest + Genre(OTHER_NAME, OTHER_SLUG)
    }

    /** All slugs whose cards belong to the "Sonstige" bucket. */
    fun otherSlugs(genres: List<Genre>, counts: Map<String, Int?>): List<String> {
        val small = smallSlugs(genres, counts)
        if (small.isEmpty()) return emptyList()
        val existing = genres.filter { it.slug == OTHER_SLUG }.map { it.slug }
        return (small + existing).distinct()
    }

    /** Cards of the small genres, without duplicates. */
    fun combinedCards(slugs: List<String>, cards: Map<String, List<Card>>): List<Card> {
        val seen = HashSet<String>()
        val out = ArrayList<Card>()
        for (slug in slugs) {
            for (card in cards[slug].orEmpty()) {
                if (seen.add(card.url)) out.add(card)
            }
        }
        return out
    }
}

/** Grouped genre list and the first pages needed to open it. */
internal data class GenreUiData(
    val genres: List<Genre>,
    val pages: Map<String, List<Card>>,
    val otherSlugs: List<String>,
    val otherCards: List<Card>
)

/** Keeps the grouped genre view for a short time across tab switches. */
internal object GenreUiCache {
    private data class Entry(val at: Long, val data: GenreUiData)

    private const val TTL_MS = 10 * 60 * 1000L
    private val entries = mutableMapOf<Kind, Entry>()

    fun get(kind: Kind, now: Long = System.currentTimeMillis()): GenreUiData? {
        val entry = entries[kind] ?: return null
        if (now - entry.at > TTL_MS) {
            entries.remove(kind)
            return null
        }
        return entry.data
    }

    fun put(kind: Kind, data: GenreUiData, now: Long = System.currentTimeMillis()) {
        entries[kind] = Entry(now, data)
    }

    fun clear() {
        entries.clear()
    }
}
