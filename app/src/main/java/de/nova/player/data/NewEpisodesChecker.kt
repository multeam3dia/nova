package de.nova.player.data

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Result of one check run. [failed] counts titles whose lists failed to load. */
data class NewEpisodesCheckResult(
    val changed: Int = 0,
    val failed: Int = 0,
    val skipped: Boolean = false
) {
    /** True only when the check ran and every title could be read. */
    val ok: Boolean get() = !skipped && failed == 0
}

/**
 * Compares the fresh details and episode lists of every watchlist title with
 * the lists in the cache. The network calls are passed in, so a unit test can
 * check the comparison without Android.
 */
object NewEpisodesChecker {

    /** Older seasons are read again after this time, not on every run. */
    const val OLD_SEASON_RECHECK_MS = 24L * 60 * 60 * 1000L

    /** At most this many titles are checked at the same time. */
    const val MAX_PARALLEL_TITLES = 3

    private data class TitleResult(val changed: Boolean = false, val failed: Int = 0)

    /**
     * Checks all watchlist titles of [profile]. [NewEpisodesCheckResult.changed]
     * is the number of titles with new episodes found in this run. A title
     * that failed to load counts in [NewEpisodesCheckResult.failed].
     */
    suspend fun check(
        profile: String,
        watchlist: Collection<WatchEntry>,
        cache: ContentCache,
        store: NewEpisodesStore,
        fetchDetails: suspend (Kind, SourceId, String) -> Details,
        fetchEpisodes: suspend (Kind, SourceId, String) -> List<Episode>
    ): NewEpisodesCheckResult {
        store.prune(profile, watchlist.mapTo(HashSet()) { it.url })
        val gate = Semaphore(MAX_PARALLEL_TITLES)
        // A few titles at once keep the check short without loading the
        // network and the sources too heavily.
        val results = coroutineScope {
            watchlist.map { entry ->
                async {
                    gate.withPermit {
                        checkTitle(profile, entry, cache, store, fetchDetails, fetchEpisodes)
                    }
                }
            }.awaitAll()
        }
        return NewEpisodesCheckResult(
            changed = results.count { it.changed },
            failed = results.sumOf { it.failed }
        )
    }

    /** Checks one title and returns whether it found new episodes. */
    private suspend fun checkTitle(
        profile: String,
        entry: WatchEntry,
        cache: ContentCache,
        store: NewEpisodesStore,
        fetchDetails: suspend (Kind, SourceId, String) -> Details,
        fetchEpisodes: suspend (Kind, SourceId, String) -> List<Episode>
    ): TitleResult {
        val kind = LibraryStore.kindOf(entry.kind)
        // Films have no episodes, so there is nothing to check.
        if (kind == Kind.MOVIE) return TitleResult()
        val source = LibraryStore.sourceOf(entry.source)
        val savedDetails = cache.savedDetails(entry.url)
        val freshDetails = try {
            fetchDetails(kind, source, entry.url).let { fetched ->
                if (fetched.kind == kind) fetched else fetched.copy(kind = kind)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return TitleResult(failed = 1)
        }
        if (freshDetails.single) {
            cache.putDetails(entry.url, freshDetails)
            return TitleResult()
        }
        val seasons = freshDetails.seasons.filter { it.number != null }

        if (savedDetails == null) {
            // First sight of this title: only save the lists as a base.
            var listFailed = false
            for (season in seasons) {
                val episodes = try {
                    fetchEpisodes(kind, source, season.url)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    listFailed = true
                    continue
                }
                cache.putEpisodes(season.url, episodes)
            }
            cache.putDetails(entry.url, freshDetails)
            return TitleResult(failed = if (listFailed) 1 else 0)
        }

        // Check the newest season and every new season on each run. An
        // older season only when its list is missing or a day old, so a
        // check does not load every season again.
        val knownSeasons = savedDetails.seasons.mapTo(HashSet()) { it.url }
        val latest = seasons.maxByOrNull { it.number ?: 0 }
        val toFetch = seasons.filter { season ->
            season.url == latest?.url ||
                season.url !in knownSeasons ||
                cache.savedEpisodesOlderThan(season.url, OLD_SEASON_RECHECK_MS)
        }
        val fetched = fetchAll(kind, source, toFetch, fetchEpisodes)
        if (fetched == null) return TitleResult(failed = 1)
        var newCount = 0
        var newSeasonNo: Int? = null
        val updates = ArrayList<Pair<Season, List<Episode>>>()
        for ((season, episodes) in fetched) {
            val saved = cache.savedEpisodes(season.url)
            val added = NewEpisodesLogic.added(
                saved = saved,
                fresh = episodes,
                newSeason = season.url !in knownSeasons
            )
            if (added.isNotEmpty()) {
                newCount += added.size
                val number = NewEpisodesLogic.seasonOf(added, season.number)
                val highest = newSeasonNo
                if (number != null && (highest == null || number > highest)) {
                    newSeasonNo = number
                }
            }
            updates.add(season to episodes)
        }
        // Only change the cache when every season could be read. On a
        // network error the next check sees the same lists again.
        for ((season, episodes) in updates) cache.putEpisodes(season.url, episodes)
        cache.putDetails(entry.url, freshDetails)
        if (newCount > 0) {
            store.add(profile, entry.url, newCount, newSeasonNo)
            return TitleResult(changed = true)
        }
        return TitleResult()
    }

    /** Reads every season, or null when one of them fails. */
    private suspend fun fetchAll(
        kind: Kind,
        source: SourceId,
        seasons: List<Season>,
        fetchEpisodes: suspend (Kind, SourceId, String) -> List<Episode>
    ): List<Pair<Season, List<Episode>>>? {
        val out = ArrayList<Pair<Season, List<Episode>>>()
        for (season in seasons) {
            val episodes = try {
                fetchEpisodes(kind, source, season.url)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                return null
            }
            out.add(season to episodes)
        }
        return out
    }
}
