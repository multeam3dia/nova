package de.nova.player.skip

import de.nova.player.core.Kind
import kotlinx.serialization.Serializable

@Serializable
enum class SkipType {
    INTRO, RECAP, OPENING, ENDING, CREDITS, PREVIEW, MIXED_OPENING, MIXED_ENDING
}

@Serializable
data class SkipStamp(
    val type: SkipType,
    val startMs: Long,
    val endMs: Long
)

@Serializable
data class SkipQuery(
    val titleKey: String,
    val title: String,
    val year: Int?,
    val kind: Kind,
    val season: Int?,
    val episode: Int,
    val absoluteEpisode: Int?,
    val durationMs: Long,
    val imdbId: String?,
    val tmdbId: Int?,
    val malId: Int?,
    /** Episode number in the resolved MAL entry, when it differs from the source episode. */
    val malEpisode: Int? = null,
    /** Season and episode in TMDB order, used by TheIntroDB. */
    val tmdbSeason: Int? = null,
    val tmdbEpisode: Int? = null,
    /** Season and episode in TVDB aired order, used by IntroDB. */
    val tvdbSeason: Int? = null,
    val tvdbEpisode: Int? = null
)

interface SkipProvider {
    val name: String
    val supportedKinds: Set<Kind>
    suspend fun fetch(query: SkipQuery): List<SkipStamp>
}

data class SkipAttempt(
    val provider: String,
    val count: Int? = null,
    val error: String? = null
)

data class SkipResult(
    val stamps: List<SkipStamp>,
    val source: String?,
    val cached: Boolean,
    val attempts: List<SkipAttempt> = emptyList()
)
