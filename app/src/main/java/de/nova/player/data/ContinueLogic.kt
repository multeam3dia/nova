package de.nova.player.data

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Season

/** What a press on a "Weiterschauen" entry should do. */
sealed interface ContinueTarget {
    /** Starts this episode or film directly. */
    data class Play(val episode: Episode) : ContinueTarget

    /** Nothing is left to continue; the title page is the fallback. */
    data object OpenTitle : ContinueTarget
}

object ContinueLogic {

    /**
     * Works like the "Weiterspielen" button on the title page. First the newest
     * unfinished episode with progress is resumed. When the newest played
     * episode is finished, the next unwatched episode in the current or a later
     * season is played. Only when every episode is finished does the title page
     * open.
     */
    suspend fun resolve(
        details: Details,
        progress: Map<String, ProgressEntry>,
        startSeason: Int? = null,
        loadEpisodes: suspend (Season) -> List<Episode>
    ): ContinueTarget {
        val resume = WatchLogic.resumeEntry(details, progress)
        if (resume != null) {
            return ContinueTarget.Play(
                Episode(
                    title = resume.title,
                    url = resume.url,
                    number = resume.number,
                    season = resume.season,
                    isMovie = details.single
                )
            )
        }
        for (season in seasonsToTry(details, progress, startSeason)) {
            val episodes = loadEpisodes(season)
            val next = LibraryLogic.nextUnwatched(episodes, progress)
            if (next != null) return ContinueTarget.Play(next)
        }
        return ContinueTarget.OpenTitle
    }

    /**
     * Numbered seasons from the clicked season onward, films skipped. Without
     * a clicked season (or when the season is unknown), the title page's start
     * season is used.
     */
    fun seasonsToTry(
        details: Details,
        progress: Map<String, ProgressEntry>,
        startSeason: Int? = null
    ): List<Season> {
        if (details.seasons.isEmpty()) return emptyList()
        val clicked = startSeason?.takeIf { it > 0 }
            ?.let { number -> details.seasons.indexOfFirst { it.number == number } }
            ?.takeIf { it >= 0 }
        val start = clicked ?: WatchLogic.startSeasonIndex(details, progress)
        return details.seasons.drop(start).filter { it.number != null }
    }
}
