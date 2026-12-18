package de.nova.player.data

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId

/**
 * Compares the fresh details and episode lists of every watchlist title with
 * the lists in the cache. The network calls are passed in, so a unit test can
 * check the comparison without Android.
 */
object NewEpisodesChecker {

    /** Older seasons are read again after this time, not on every run. */
    const val OLD_SEASON_RECHECK_MS = 24L * 60 * 60 * 1000L

    /**
     * Checks all watchlist titles of [profile]. Returns the number of titles
     * with new episodes found in this run.
     */
    suspend fun check(
        profile: String,
        watchlist: Collection<WatchEntry>,
        cache: ContentCache,
        store: NewEpisodesStore,
        fetchDetails: suspend (Kind, SourceId, String) -> Details,
        fetchEpisodes: suspend (Kind, SourceId, String) -> List<Episode>
    ): Int {
        store.prune(profile, watchlist.mapTo(HashSet()) { it.url })
        var changed = 0
        for (entry in watchlist) {
            val kind = LibraryStore.kindOf(entry.kind)
            // Films have no episodes, so there is nothing to check.
            if (kind == Kind.MOVIE) continue
            val source = LibraryStore.sourceOf(entry.source)
            val savedDetails = cache.savedDetails(entry.url)
            val freshDetails = try {
                fetchDetails(kind, source, entry.url).let { fetched ->
                    if (fetched.kind == kind) fetched else fetched.copy(kind = kind)
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                continue
            }
            if (freshDetails.single) {
                cache.putDetails(entry.url, freshDetails)
                continue
            }
            val seasons = freshDetails.seasons.filter { it.number != null }

            if (savedDetails == null) {
                // First sight of this title: only save the lists as a base.
                for (season in seasons) {
                    val episodes = try {
                        fetchEpisodes(kind, source, season.url)
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        continue
                    }
                    cache.putEpisodes(season.url, episodes)
                }
                cache.putDetails(entry.url, freshDetails)
                continue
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
            val fetched = fetchAll(kind, source, toFetch, fetchEpisodes) ?: continue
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
                changed += 1
            }
        }
        return changed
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
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                return null
            }
            out.add(season to episodes)
        }
        return out
    }
}
