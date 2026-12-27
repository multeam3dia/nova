package de.nova.player.data

import de.nova.player.core.Episode
import de.nova.player.core.Kind
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** One block of an episode list, [start] inclusive and [end] exclusive. */
data class EpisodeBlock(val start: Int, val end: Int, val label: String)

/** Pure list helpers for the library screen. A unit test can check them. */
object LibraryLogic {

    /** One threshold for saving and resuming progress: 10 seconds. */
    const val MIN_PROGRESS_MS = 10_000L

    /** The home screen row shows at most this many titles by default. */
    const val HOME_CONTINUE_LIMIT = ContinueLimit.DEFAULT_POPULAR

    /** Episodes per block in a long season list. */
    const val EPISODE_BLOCK_SIZE = 20

    /** A season with more episodes than this is split into blocks. */
    const val EPISODE_BLOCK_THRESHOLD = 30

    /**
     * Every started title, newest first. A series or anime stays in the list
     * when its newest episode is finished or when the next episode was only
     * started briefly: the user will likely continue it soon. Finished films
     * leave the list. A manual "watched" mark and an entry hidden in
     * "Weiterschauen" do not count. A title appears only once, with its newest
     * played episode.
     */
    fun started(progress: Map<String, ProgressEntry>): List<ProgressEntry> =
        progress.values
            .filter { !WatchLogic.isManualWatch(it) && !it.hidden }
            .groupBy { showKey(it) }
            .values
            .mapNotNull { entries -> continueEntry(entries) }
            .sortedByDescending { it.updatedAt }

    private fun continueEntry(entries: List<ProgressEntry>): ProgressEntry? {
        val newest = entries.maxByOrNull { it.updatedAt } ?: return null
        if (newest.positionMs <= 0) return null
        val enoughProgress = entries.any { it.positionMs >= MIN_PROGRESS_MS || it.finished }
        if (!enoughProgress) return null
        if (newest.finished && LibraryStore.kindOf(newest.kind) == Kind.MOVIE) return null
        return newest
    }

    /**
     * Unfinished progress keys of the same title as [entry]. Removing them
     * clears the title from "Weiterschauen" without deleting watched history.
     */
    fun sameShowKeys(progress: Map<String, ProgressEntry>, entry: ProgressEntry): List<String> {
        val key = showKey(entry)
        return progress.values
            .filter { !it.finished && showKey(it) == key }
            .map { it.key }
    }

    /**
     * Finished progress keys of the same title as [entry]. They are hidden when
     * the user removes the title from "Weiterschauen", so the watched history
     * stays.
     */
    fun sameShowFinishedKeys(
        progress: Map<String, ProgressEntry>,
        entry: ProgressEntry
    ): List<String> {
        val key = showKey(entry)
        return progress.values
            .filter { it.finished && !WatchLogic.isManualWatch(it) && showKey(it) == key }
            .map { it.key }
    }

    private fun showKey(entry: ProgressEntry): String {
        val title = entry.showTitle.ifBlank { entry.title }
            .trim()
            .replace(Regex("\\s+"), " ")
            .lowercase(Locale.ROOT)
        return "${LibraryStore.kindOf(entry.kind).name}|$title"
    }

    /**
     * The started titles for the "Weiterschauen" section. [kind] and [letter]
     * narrow the list, [byTitle] sorts A–Z, else newest first.
     */
    fun visible(
        progress: Map<String, ProgressEntry>,
        kind: Kind? = null,
        letter: String? = null,
        byTitle: Boolean = false
    ): List<ProgressEntry> {
        val filtered = started(progress)
            .filter { kind == null || LibraryStore.kindOf(it.kind) == kind }
            .filter { letter == null || letterOf(it.displayTitle()) == letter }
        return if (byTitle) {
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
    fun homeRow(
        progress: Map<String, ProgressEntry>,
        kind: Kind? = null,
        limit: Int = HOME_CONTINUE_LIMIT
    ): List<ProgressEntry> =
        started(progress)
            .filter { kind == null || LibraryStore.kindOf(it.kind) == kind }
            .take(limit.coerceAtLeast(0))

    /**
     * Started titles beyond [limit], newest list order. These leave
     * "Weiterschauen" in "Meine Liste" and become saved-list titles.
     */
    fun continueOverflow(progress: Map<String, ProgressEntry>, limit: Int): List<ProgressEntry> =
        if (limit <= 0) emptyList() else started(progress).drop(limit)

    /** A saved-list entry for a title that fell out of "Weiterschauen". */
    fun watchEntryFromContinue(
        entry: ProgressEntry,
        titleUrl: String,
        now: Long
    ): WatchEntry = WatchEntry(
        url = titleUrl,
        title = entry.showTitle.ifBlank { entry.title },
        poster = entry.poster,
        source = entry.source,
        kind = entry.kind,
        addedAt = now
    )

    /** Progress keys to hide and saved-list entries to add for one limit run. */
    data class ContinueConversion(
        val hideKeys: Set<String>,
        val add: List<WatchEntry>
    )

    /**
     * Plan for the limit of "Weiterschauen" in "Meine Liste": titles beyond
     * [limit] leave the list, every visible progress key of theirs is hidden and
     * each title becomes a saved-list entry unless it is already there.
     */
    fun convertContinueOverflow(
        progress: Map<String, ProgressEntry>,
        limit: Int,
        inWatchlist: Set<String>,
        titleUrlOf: (ProgressEntry) -> String,
        now: Long
    ): ContinueConversion {
        val overflow = continueOverflow(progress, limit)
        if (overflow.isEmpty()) return ContinueConversion(emptySet(), emptyList())
        val hide = LinkedHashSet<String>()
        val add = LinkedHashMap<String, WatchEntry>()
        for (entry in overflow) {
            hide += entry.key
            hide += sameShowKeys(progress, entry)
            hide += sameShowFinishedKeys(progress, entry)
            val titleUrl = titleUrlOf(entry)
            if (titleUrl !in inWatchlist && !add.containsKey(titleUrl)) {
                add[titleUrl] = watchEntryFromContinue(entry, titleUrl, now)
            }
        }
        val visible = hide.filter { progress[it]?.hidden == false }.toSet()
        return ContinueConversion(visible, add.values.toList())
    }

    /**
     * Watchlist entries of one category, or all when [kind] is null.
     * [byTitle] sorts A–Z, else newest first.
     */
    fun watchlist(
        list: Map<String, WatchEntry>,
        kind: Kind?,
        byTitle: Boolean = false,
        letter: String? = null
    ): List<WatchEntry> {
        val filtered = list.values
            .filter { kind == null || LibraryStore.kindOf(it.kind) == kind }
            .filter { letter == null || letterOf(it.title) == letter }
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

    /** Watchlist entries per category. */
    fun watchCounts(list: Map<String, WatchEntry>): Map<Kind, Int> =
        list.values
            .groupingBy { LibraryStore.kindOf(it.kind) }
            .eachCount()

    /** Episodes of a season that are not finished, in the order of the source. */
    fun unwatched(episodes: List<Episode>, progress: Map<String, ProgressEntry>): List<Episode> =
        episodes.filter { progress[it.url]?.finished != true }

    /** How many episodes of a season are fully watched. */
    fun watchedCount(episodes: List<Episode>, progress: Map<String, ProgressEntry>): Int =
        episodes.count { progress[it.url]?.finished == true }

    /** The first episode of a season that is not finished, or null when all are done. */
    fun nextUnwatched(episodes: List<Episode>, progress: Map<String, ProgressEntry>): Episode? =
        episodes.firstOrNull { progress[it.url]?.finished != true }

    /** True when every episode of the list is marked or played as watched. */
    fun allWatched(episodes: List<Episode>, progress: Map<String, ProgressEntry>): Boolean =
        episodes.isNotEmpty() && episodes.all { progress[it.url]?.finished == true }

    /**
     * Blocks for a long season list, e.g. "1–20", "21–40". A short list stays
     * one single block.
     */
    fun episodeBlocks(episodes: List<Episode>): List<EpisodeBlock> {
        if (episodes.isEmpty()) return emptyList()
        if (episodes.size <= EPISODE_BLOCK_THRESHOLD) {
            return listOf(EpisodeBlock(0, episodes.size, blockLabel(episodes, 0, episodes.size)))
        }
        return (episodes.indices step EPISODE_BLOCK_SIZE).map { start ->
            val end = (start + EPISODE_BLOCK_SIZE).coerceAtMost(episodes.size)
            EpisodeBlock(start, end, blockLabel(episodes, start, end))
        }
    }

    /** The block with the newest progress entry, else the first block. */
    fun blockIndexFor(episodes: List<Episode>, progress: Map<String, ProgressEntry>): Int {
        if (episodes.isEmpty()) return 0
        val newest = episodes.indices
            .filter { progress[episodes[it].url] != null }
            .maxByOrNull { progress[episodes[it].url]?.updatedAt ?: 0L }
            ?: return 0
        // A short season is one block, so its start index is not the raw
        // index divided by the block size.
        val blocks = episodeBlocks(episodes)
        val index = blocks.indexOfFirst { newest in it.start until it.end }
        return index.coerceAtLeast(0)
    }

    /**
     * Second line of a continue card. Episodes show "S1 · E2 · Titel",
     * films and specials only their title.
     */
    fun episodeLine(entry: ProgressEntry): String {
        if (LibraryStore.kindOf(entry.kind) == Kind.MOVIE ||
            entry.season <= 0 || entry.number <= 0
        ) {
            return entry.title
        }
        return "S${entry.season} · E${entry.number} · ${entry.title}"
    }

    /** Every episode from the start of the list up to and including [target]. */
    fun episodesUpTo(episodes: List<Episode>, target: Episode): List<Episode> {
        val index = episodes.indexOfFirst { it.url == target.url }
        if (index >= 0) return episodes.take(index + 1)
        return episodes.filter { it.number <= target.number }
    }

    private fun blockLabel(episodes: List<Episode>, start: Int, end: Int): String {
        val first = episodes.getOrNull(start)?.number?.takeIf { it > 0 } ?: (start + 1)
        val last = episodes.getOrNull(end - 1)?.number?.takeIf { it > 0 } ?: end
        return if (first == last) "$first" else "$first–$last"
    }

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
}
