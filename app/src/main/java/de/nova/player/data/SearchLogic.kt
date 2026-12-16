package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Kind
import de.nova.player.source.Sources
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.Locale

/** Search across all three catalogs at once. */
object SearchLogic {

    /** Searches movies, series and anime together and joins the results in that order. */
    suspend fun all(query: String): List<Card> = coroutineScope {
        val jobs = Kind.entries.map { kind ->
            async { runCatching { Sources.of(kind).search(query) } }
        }
        val done = jobs.awaitAll()
        if (done.all { it.isFailure }) {
            throw done.first().exceptionOrNull() ?: IllegalStateException("Suche fehlgeschlagen")
        }
        merge(done.mapNotNull { it.getOrNull() })
    }

    /**
     * Joins the lists in the given order. The same link stays once. The same
     * title stays once per kind. A movie and a movie-like title of another
     * kind are different works, so the movie stays. Between anime and series
     * the anime wins: a series with the same title as an anime is dropped.
     */
    fun merge(lists: List<List<Card>>): List<Card> {
        val animeTitles = HashSet<String>()
        for (list in lists) {
            for (card in list) {
                if (card.kind != Kind.ANIME) continue
                val key = titleKey(card.title)
                if (key.isNotEmpty()) animeTitles.add(key)
            }
        }
        val seenUrls = HashSet<String>()
        val seenTitles = HashSet<String>()
        val out = ArrayList<Card>()
        for (list in lists) {
            for (card in list) {
                if (card.url.isBlank()) continue
                if (!seenUrls.add(card.url)) continue
                val key = titleKey(card.title)
                if (key.isNotEmpty()) {
                    if (card.kind == Kind.SERIES && key in animeTitles) continue
                    if (!seenTitles.add(card.kind.name + "|" + key)) continue
                }
                out.add(card)
            }
        }
        return out
    }

    /** Lower case letters and digits only: "One Piece" and "one-piece!" give the same key. */
    fun titleKey(title: String): String {
        val lower = title.lowercase(Locale.ROOT)
        val out = StringBuilder(lower.length)
        for (ch in lower) {
            if (ch.isLetterOrDigit()) out.append(ch)
        }
        return out.toString()
    }
}
