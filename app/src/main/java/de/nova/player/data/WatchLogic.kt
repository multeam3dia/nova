package de.nova.player.data

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Season
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Pure helpers for marking episodes as watched and for resuming a title. */
object WatchLogic {

    /**
     * Duration of a progress entry that was only marked as watched, not played.
     * No real video is 1 ms long, so such an entry is easy to tell apart. An
     * old app version also sees it as finished (position > 94 % of duration).
     */
    const val MANUAL_DURATION_MS = 1L

    /** True when the entry was only marked as watched, not played. */
    fun isManualWatch(entry: ProgressEntry): Boolean =
        entry.durationMs == MANUAL_DURATION_MS && entry.positionMs == MANUAL_DURATION_MS

    /** A complete progress entry for an episode or film the user marked as watched. */
    fun watchedEntry(
        details: Details,
        episode: Episode,
        existing: ProgressEntry?,
        now: Long
    ): ProgressEntry = ProgressEntry(
        key = episode.url,
        title = episode.title,
        showTitle = details.title,
        url = episode.url,
        source = details.source.name,
        kind = details.kind.name,
        poster = details.poster ?: existing?.poster,
        season = episode.season,
        number = episode.number,
        positionMs = MANUAL_DURATION_MS,
        durationMs = MANUAL_DURATION_MS,
        updatedAt = now
    )

    /** The entries to save when [episodes] become watched. Finished ones stay as they are. */
    fun watchedEntries(
        details: Details,
        episodes: List<Episode>,
        progress: Map<String, ProgressEntry>,
        now: Long
    ): List<ProgressEntry> = episodes.mapNotNull { episode ->
        val old = progress[episode.url]
        if (old?.finished == true) null else watchedEntry(details, episode, old, now)
    }

    /** Every progress entry that belongs to this title. */
    fun entriesFor(details: Details, progress: Map<String, ProgressEntry>): List<ProgressEntry> {
        val prefix = details.url.trimEnd('/') + "/"
        return progress.values
            .filter { it.kind == details.kind.name && it.source == details.source.name }
            .filter {
                it.showTitle == details.title || it.url == details.url ||
                    it.url.startsWith(prefix)
            }
    }

    /**
     * The episode to continue: the newest unfinished entry. A fresh next
     * episode counts when the title has enough progress somewhere, so a short
     * start after a finished episode still offers "Weiterspielen". An episode
     * marked watched by hand never hides a real resume.
     */
    fun resumeEntry(details: Details, progress: Map<String, ProgressEntry>): ProgressEntry? {
        val entries = entriesFor(details, progress).filter { !isManualWatch(it) }
        val enoughProgress = entries.any {
            it.positionMs >= LibraryLogic.MIN_PROGRESS_MS || it.finished
        }
        if (!enoughProgress) return null
        return entries
            .filter { it.positionMs > 0 && !it.finished }
            .maxByOrNull { it.updatedAt }
    }

    /**
     * The season of the last played episode. A hand-marked episode counts only
     * when nothing was played yet, so marking an old episode does not move the
     * detail screen back to that season.
     */
    fun lastPlayedSeason(details: Details, progress: Map<String, ProgressEntry>): Int? {
        val entries = entriesFor(details, progress)
        val played = entries.filter { !isManualWatch(it) }
        return (played.maxByOrNull { it.updatedAt } ?: entries.maxByOrNull { it.updatedAt })?.season
    }

    /**
     * The season to show when a title opens: the season of the episode the
     * "Weiterspielen" button continues. Without a resume, the largest season
     * with an episode already watched to the end wins, else the last played
     * season, else "Staffel 1". "Filme" and specials (number 0) never win:
     * the user picks them by hand. Falls back to the first numbered season,
     * then to the first entry.
     */
    fun startSeasonIndex(details: Details, progress: Map<String, ProgressEntry>): Int {
        if (details.seasons.isEmpty()) return 0
        val finished = entriesFor(details, progress)
            .filter { it.finished && it.season > 0 }
            .map { it.season }
            .filter { season -> details.seasons.any { it.number == season } }
            .maxOrNull()
        val wanted = listOfNotNull(
            resumeEntry(details, progress)?.season?.takeIf { it > 0 },
            finished,
            lastPlayedSeason(details, progress)?.takeIf { it > 0 }
        ).distinct()
        for (season in wanted) {
            val index = details.seasons.indexOfFirst { it.number == season }
            if (index >= 0) return index
        }
        val first = details.seasons.indexOfFirst { it.number == 1 }
        if (first >= 0) return first
        return details.seasons.indexOfFirst { it.number != null }.takeIf { it >= 0 } ?: 0
    }

    /**
     * Episodes of all seasons before [seasonIndex], for "Bis hierher gesehen".
     * Uses the cache first and loads a missing season with [fetch]. Returns
     * null when a season cannot be read, so nothing is marked by half.
     */
    suspend fun earlierEpisodes(
        seasons: List<Season>,
        seasonIndex: Int,
        cache: ContentCache,
        fetch: suspend (String) -> List<Episode>
    ): List<Episode>? {
        // A film or a special list has no earlier seasons. "Bis hierher"
        // on it marks only the episodes of that list, not the whole series.
        val current = seasons.getOrNull(seasonIndex.coerceAtLeast(0))
        if (current != null && !SeasonOrder.isNumbered(current)) return emptyList()
        val out = ArrayList<Episode>()
        for (season in seasons.take(seasonIndex.coerceAtLeast(0))) {
            val cached = withContext(Dispatchers.IO) { cache.episodes(season.url) }
            val episodes = if (cached != null) {
                cached
            } else {
                val fetched = try {
                    fetch(season.url)
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    Diagnose.record("Folgen", "Staffel=${season.label}, Nummer=${season.number}", t)
                    null
                }
                if (fetched != null) {
                    withContext(Dispatchers.IO) { cache.putEpisodes(season.url, fetched) }
                    fetched
                } else {
                    withContext(Dispatchers.IO) { cache.savedEpisodes(season.url) }
                }
            } ?: return null
            out.addAll(episodes)
        }
        return out
    }
}
