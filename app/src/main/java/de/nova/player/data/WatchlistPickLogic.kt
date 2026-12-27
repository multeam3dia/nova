package de.nova.player.data

import de.nova.player.core.Kind
import java.util.Locale
import kotlin.random.Random

/** Picks a random title from the saved list for the "Was schaue ich?" button. */
object WatchlistPickLogic {

    /**
     * True when the title has no finished or hand-marked progress entry. A
     * converted title keeps its hidden unfinished progress and still counts as
     * not watched.
     */
    fun isUnwatched(entry: WatchEntry, progress: Map<String, ProgressEntry>): Boolean {
        val kind = LibraryStore.kindOf(entry.kind)
        val title = entry.url.trimEnd('/').lowercase(Locale.ROOT)
        val prefix = "$title/"
        return progress.values.none { item ->
            if (LibraryStore.kindOf(item.kind) != kind) return@none false
            if (!item.finished && !WatchLogic.isManualWatch(item)) return@none false
            val url = item.url.lowercase(Locale.ROOT)
            val show = item.showTitle.trim().lowercase(Locale.ROOT)
            url == title || url.startsWith(prefix) ||
                (show.isNotEmpty() && show == entry.title.trim().lowercase(Locale.ROOT))
        }
    }

    /**
     * Unwatched titles of [watchlist], optionally narrowed to [kind] and to
     * [genre]. [genresOf] supplies the genres of a title, usually from cache.
     */
    fun candidates(
        watchlist: Collection<WatchEntry>,
        progress: Map<String, ProgressEntry>,
        kind: Kind? = null,
        genre: String? = null,
        genresOf: (WatchEntry) -> List<String> = { emptyList() }
    ): List<WatchEntry> {
        val wantedGenre = genre?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        return watchlist.filter { entry ->
            (kind == null || LibraryStore.kindOf(entry.kind) == kind) &&
                isUnwatched(entry, progress) &&
                (wantedGenre == null || genresOf(entry).any {
                    it.trim().lowercase(Locale.ROOT) == wantedGenre
                })
        }
    }

    /** One random candidate, or null when none fits. */
    fun pick(
        candidates: List<WatchEntry>,
        random: Random = Random.Default
    ): WatchEntry? = if (candidates.isEmpty()) null else candidates[random.nextInt(candidates.size)]

    /** All genres of the given titles, each once, sorted by name. */
    fun genres(
        watchlist: Collection<WatchEntry>,
        genresOf: (WatchEntry) -> List<String>
    ): List<String> = watchlist
        .flatMap { genresOf(it) }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase(Locale.ROOT) }
        .sortedBy { it.lowercase(Locale.ROOT) }
}
