package de.nova.player.data

import de.nova.player.core.Episode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Pure helpers for the check against new episodes. A unit test can check them. */
object NewEpisodesLogic {

    /**
     * Runs [block] only after [loaded] reports true, within [timeoutMs].
     * Returns null when the timeout passes first, so the caller skips the check
     * and never works on an empty watchlist.
     */
    suspend fun <T> afterLoaded(loaded: Flow<Boolean>, timeoutMs: Long, block: suspend () -> T): T? {
        val ready = withTimeoutOrNull(timeoutMs) { loaded.first { it } } == true
        return if (ready) block() else null
    }

    /**
     * Episodes of [fresh] that were not in the [saved] list yet.
     * A missing list is a first sight: nothing counts as new, except when the
     * whole season is new ([newSeason]) and the title itself was known.
     */
    fun added(saved: List<Episode>?, fresh: List<Episode>, newSeason: Boolean): List<Episode> {
        val unique = fresh.distinctBy { it.url }
        if (saved == null) return if (newSeason) unique else emptyList()
        val known = saved.mapTo(HashSet()) { it.url }
        return unique.filter { it.url !in known }
    }

    /** The highest season number of the new episodes, or the season of the list. */
    fun seasonOf(episodes: List<Episode>, fallback: Int? = null): Int? {
        val fromEpisodes = episodes.mapNotNull { it.season.takeIf { s -> s > 0 } }.maxOrNull()
        if (fromEpisodes != null) return fromEpisodes
        return fallback?.takeIf { it > 0 }
    }

    /** Label for the list in "Neue Folgen", e.g. "2 neue Folgen (Staffel 3)". */
    fun label(count: Int, season: Int?): String {
        val head = if (count == 1) "1 neue Folge" else "$count neue Folgen"
        return if (season != null && season > 0) "$head (Staffel $season)" else head
    }
}

/** Rules for the time between two checks. */
object CheckInterval {
    const val MIN_HOURS = 1
    const val MAX_HOURS = 48
    const val DEFAULT_HOURS = 12
    const val HOUR_MS = 60 * 60 * 1000L

    fun clamp(hours: Int): Int = hours.coerceIn(MIN_HOURS, MAX_HOURS)

    fun intervalMs(hours: Int): Long = clamp(hours) * HOUR_MS

    /** True when a check is due, also when there was no check yet. */
    fun isDue(lastCheckAt: Long?, now: Long, hours: Int): Boolean =
        lastCheckAt == null || now - lastCheckAt >= intervalMs(hours)
}

/** How often the app checks the watchlist. */
enum class CheckMode(val label: String) {
    BACKGROUND("An"),
    FOREGROUND("Nur im Vordergrund"),
    OFF("Aus");

    companion object {
        fun parse(raw: String?): CheckMode =
            entries.firstOrNull { it.name == raw } ?: BACKGROUND
    }
}
