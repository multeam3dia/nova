package de.nova.player.tracking

import de.nova.player.core.Kind
import de.nova.player.metadata.ServiceEpisode

enum class TrackingService { SIMKL, MDBLIST, MAL }

enum class MediaScope { VIDEO, ANIME }

enum class AnimeTrackingMode { SIMKL_MDBLIST, MAL }

enum class TrackKind { MOVIE, SHOW, ANIME }

enum class WatchStatus { UNKNOWN, PLAN_TO_WATCH, WATCHING, ON_HOLD, DROPPED, COMPLETED }

data class MediaKey(val season: Int?, val number: Int) {
    val isMovie: Boolean
        get() = this == MOVIE

    fun wire(): String = when {
        isMovie -> "movie"
        season == null -> "a:$number"
        else -> "s:$season:e:$number"
    }

    companion object {
        val MOVIE = MediaKey(null, 0)

        fun parse(raw: String): MediaKey {
            if (raw == "movie") return MOVIE
            if (raw.startsWith("a:")) {
                val number = raw.removePrefix("a:").toIntOrNull()
                require(number != null && number >= 0) { "Ungültiger MediaKey: $raw" }
                return MediaKey(null, number)
            }
            val match = Regex("""^s:(\d+):e:(\d+)$""").matchEntire(raw)
            requireNotNull(match) { "Ungültiger MediaKey: $raw" }
            return MediaKey(match.groupValues[1].toInt(), match.groupValues[2].toInt())
        }
    }
}

data class TrackingIds(
    val imdb: String? = null,
    val tmdb: Int? = null,
    val tvdb: Int? = null,
    val mal: Int? = null,
    val kitsu: Int? = null,
    val mdblist: String? = null,
    val simkl: Int? = null
)

data class RemoteResume(
    val key: MediaKey,
    val percent: Int,
    val pausedAt: Long
)

data class RemoteItem(
    val remoteId: String,
    val kind: TrackKind,
    val ids: TrackingIds,
    val title: String,
    val year: Int? = null,
    val bucket: String = "title",
    val status: WatchStatus? = null,
    val watched: Set<MediaKey> = emptySet(),
    val watchedAt: Map<MediaKey, Long> = emptyMap(),
    val resume: List<RemoteResume> = emptyList(),
    val tvdbEpisodes: Map<MediaKey, ServiceEpisode> = emptyMap(),
    val mappedTvdbSeasons: List<Int> = emptyList(),
    /** Seasons this remote entry lists. Helps split entries cover parts of a local title. */
    val coveredSeasons: Set<Int> = emptySet(),
    /** Total regular episodes of this Simkl entry, when known. Bounds split parts. */
    val episodeCount: Int? = null
)

/** Keys for films that live inside the "Filme" list of a series or anime. */
object TrackingKeys {
    private const val FILM_MARKER = "#film="

    fun titleKey(seriesTitleKey: String, kind: Kind, season: Int, number: Int): String =
        if (kind != Kind.MOVIE && season <= 0 && number > 0) filmKey(seriesTitleKey, number)
        else seriesTitleKey

    fun filmKey(seriesTitleKey: String, number: Int): String =
        "$seriesTitleKey$FILM_MARKER$number"

    fun isFilmKey(key: String): Boolean = key.contains(FILM_MARKER)

    fun isFilmOf(key: String, seriesTitleKey: String): Boolean =
        key.startsWith("$seriesTitleKey$FILM_MARKER")

    /** Series films are resolved as movies; anime films keep their anime metadata. */
    fun filmKind(kind: Kind): Kind = if (kind == Kind.SERIES) Kind.MOVIE else kind
}

data class RemoteRef(
    val kind: TrackKind,
    val ids: TrackingIds,
    val bucket: String,
    val title: String,
    val year: Int? = null
)

data class RemoteSnapshot(
    val service: TrackingService,
    val items: List<RemoteItem>,
    val fetchedAt: Long
)

data class TrackingState(
    val watched: Set<MediaKey> = emptySet(),
    val resume: Map<MediaKey, Int> = emptyMap(),
    val status: WatchStatus = WatchStatus.UNKNOWN
)

data class ServiceReport(
    val service: String,
    val at: Long,
    val ok: Boolean,
    val imported: Int = 0,
    val pushed: Int = 0,
    val failed: Int = 0,
    val error: String? = null,
    val unassigned: Int = 0
)

data class TrackingReport(
    val at: Long,
    val services: List<ServiceReport> = emptyList(),
    val unassigned: Int = 0
)

/** Short feedback after a manual assignment started the automatic sync. */
data class BindingSyncState(
    val id: Long,
    val profile: String,
    val service: TrackingService,
    val titleKey: String,
    val running: Boolean,
    val openBefore: Int,
    val openAfter: Int? = null,
    val report: TrackingReport? = null,
    val error: String? = null
)

data class TrackingConfig(
    val enabled: Boolean = false,
    val connected: Set<TrackingService> = emptySet(),
    val importService: TrackingService? = null,
    val animeMode: AnimeTrackingMode = AnimeTrackingMode.SIMKL_MDBLIST,
    val parallelEnabled: Boolean = false,
    val parallelTargets: Set<TrackingService> = emptySet(),
    val autoSync: Boolean = true
)

data class TrackingPlan(
    val active: Boolean = false,
    val importSource: Map<MediaScope, TrackingService?> = emptyMap(),
    val pushTargets: Map<MediaScope, Set<TrackingService>> = emptyMap()
) {
    fun imports(scope: MediaScope): TrackingService? = importSource[scope]

    fun targets(scope: MediaScope): Set<TrackingService> = pushTargets[scope].orEmpty()
}

sealed interface TrackerAuth {
    data class Bearer(val accessToken: String) : TrackerAuth
    data class MdbListKey(val key: String) : TrackerAuth
}

data class StoredTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long
)
