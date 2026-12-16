package de.nova.player.data

import de.nova.player.core.Episode
import de.nova.player.core.Kind
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Pure list helpers for the library screen. A unit test can check them. */
object LibraryLogic {

    /** One threshold for saving and resuming progress: 10 seconds. */
    const val MIN_PROGRESS_MS = 10_000L

    /** The "Weiterschauen" section shows 30 titles, then "Alle anzeigen". */
    const val CONTINUE_LIMIT = 30

    /** The home screen row shows the same number as the section in "Meine Liste". */
    const val HOME_CONTINUE_LIMIT = 30

    /** Every started episode or film, newest first. */
    fun started(progress: Map<String, ProgressEntry>): List<ProgressEntry> =
        progress.values
            .filter { it.positionMs >= MIN_PROGRESS_MS && !it.finished }
            .sortedByDescending { it.updatedAt }

    /**
     * The started titles for the "Weiterschauen" section. [kind] and [letter]
     * narrow the list, [byTitle] sorts A–Z, else newest first.
     */
    fun visible(
        progress: Map<String, ProgressEntry>,
        showAll: Boolean,
        kind: Kind? = null,
        letter: String? = null,
        byTitle: Boolean = false
    ): List<ProgressEntry> {
        val filtered = started(progress)
            .filter { kind == null || LibraryStore.kindOf(it.kind) == kind }
            .filter { letter == null || letterOf(it.displayTitle()) == letter }
        val sorted = if (byTitle) {
            val order = Collator.getInstance(Locale.GERMAN).apply {
                strength = Collator.SECONDARY
            }
            filtered.sortedWith(
                compareBy<ProgressEntry, String>(order) { it.displayTitle() }
                    .thenByDescending { it.updatedAt }
            )
        } else {
            filtered
        }
        return if (showAll) sorted else sorted.take(CONTINUE_LIMIT)
    }

    /** Started titles per category, for the category chips of "Weiterschauen". */
    fun continueCounts(progress: Map<String, ProgressEntry>): Map<Kind, Int> =
        started(progress)
            .groupingBy { LibraryStore.kindOf(it.kind) }
            .eachCount()

    /**
     * The short "Weiterschauen" row on the start screen, newest first.
     * With [kind] set, only titles of that category are shown.
     */
    fun homeRow(progress: Map<String, ProgressEntry>, kind: Kind? = null): List<ProgressEntry> =
        started(progress)
            .filter { kind == null || LibraryStore.kindOf(it.kind) == kind }
            .take(HOME_CONTINUE_LIMIT)

    /**
     * Watchlist entries of one category, or all when [kind] is null.
     * [query] filters by title, [byTitle] sorts A–Z, else newest first.
     */
    fun watchlist(
        list: Map<String, WatchEntry>,
        kind: Kind?,
        query: String = "",
        byTitle: Boolean = false,
        letter: String? = null
    ): List<WatchEntry> {
        val needle = fold(query.trim())
        val filtered = list.values
            .filter { kind == null || LibraryStore.kindOf(it.kind) == kind }
            .filter { letter == null || letterOf(it.title) == letter }
            .filter { needle.isEmpty() || fold(it.title).contains(needle) }
        return if (byTitle) {
            // A German collator ignores case and puts umlauts next to A, O, U.
            val order = Collator.getInstance(Locale.GERMAN).apply {
                strength = Collator.SECONDARY
            }
            filtered.sortedWith(
                compareBy<WatchEntry, String>(order) { it.title }
                    .thenByDescending { it.addedAt }
            )
        } else {
            filtered.sortedByDescending { it.addedAt }
        }
    }

    /** Watchlist entries per category. [query] narrows the count like the search does. */
    fun watchCounts(list: Map<String, WatchEntry>, query: String = ""): Map<Kind, Int> {
        val needle = fold(query.trim())
        return list.values
            .filter { needle.isEmpty() || fold(it.title).contains(needle) }
            .groupingBy { LibraryStore.kindOf(it.kind) }
            .eachCount()
    }

    /** Episodes of a season that are not finished, in the order of the source. */
    fun unwatched(episodes: List<Episode>, progress: Map<String, ProgressEntry>): List<Episode> =
        episodes.filter { progress[it.url]?.finished != true }

    /** How many episodes of a season are fully watched. */
    fun watchedCount(episodes: List<Episode>, progress: Map<String, ProgressEntry>): Int =
        episodes.count { progress[it.url]?.finished == true }

    /** The first episode of a season that is not finished, or null when all are done. */
    fun nextUnwatched(episodes: List<Episode>, progress: Map<String, ProgressEntry>): Episode? =
        episodes.firstOrNull { progress[it.url]?.finished != true }

    /**
     * First letter of a title for the A–Z bar. "0-9" covers digits and symbols.
     * Accents and umlauts count as their plain letter, so "Über" is under U.
     */
    fun letterOf(title: String): String {
        val first = title.trim().firstOrNull() ?: return "0-9"
        val upper = first.uppercaseChar().toString()
        val plain = Normalizer.normalize(upper, Normalizer.Form.NFD).firstOrNull()
        return if (plain != null && plain in 'A'..'Z') plain.toString() else "0-9"
    }

    private fun ProgressEntry.displayTitle(): String = showTitle.ifBlank { title }

    /** Lower case and plain vowels, so "uber" finds "Über" and "strasse" finds "Straße". */
    private fun fold(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace("ä", "a")
            .replace("ö", "o")
            .replace("ü", "u")
            .replace("ß", "ss")
}
