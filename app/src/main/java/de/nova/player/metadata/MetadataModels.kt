package de.nova.player.metadata

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import kotlinx.serialization.Serializable

@Serializable
enum class MediaType { MOVIE, SHOW }

@Serializable
data class ExternalIds(
    val imdb: String? = null,
    val tmdb: Int? = null,
    val trakt: Int? = null,
    val tvdb: Int? = null,
    val mal: Int? = null,
    val mdblist: String? = null,
    val kitsu: Int? = null
)

@Serializable
data class MetadataQuery(
    val key: String,
    val title: String,
    val year: Int?,
    val kind: Kind,
    val source: SourceId,
    val sourceImdb: String?,
    val genres: List<String> = emptyList(),
    val runtimeMinutes: Int? = null,
    val description: String? = null,
    val directors: List<String> = emptyList(),
    val actors: List<String> = emptyList(),
    val countries: List<String> = emptyList(),
    val sourceTmdb: Int? = null
)

@Serializable
data class MetadataCandidate(
    val title: String,
    val year: Int?,
    val type: MediaType,
    val ids: ExternalIds,
    val episodeCount: Int? = null,
    val alternativeTitles: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val runtimeMinutes: Int? = null,
    val description: String? = null,
    val directors: List<String> = emptyList(),
    val actors: List<String> = emptyList(),
    val countries: List<String> = emptyList()
)

@Serializable
enum class MetadataStatus { CONFIRMED, CORRECTED, FILLED, KEPT, UNRESOLVED, FAILED, CURATED }

@Serializable
enum class MetadataOrigin { SOURCE, IMDB, MDBLIST, TMDB, KITSU, CORRECTION }

@Serializable
enum class ConfidenceBand { HIGH, MEDIUM, LOW }

data class CoverageDecision(val band: ConfidenceBand, val assign: Boolean)

@Serializable
data class TitleMetadata(
    val key: String,
    val title: String,
    val year: Int?,
    val kind: Kind,
    val source: SourceId,
    val sourceImdb: String?,
    val ids: ExternalIds,
    val status: MetadataStatus,
    val origin: MetadataOrigin,
    val checkedAt: Long,
    val note: String?,
    val band: ConfidenceBand? = null,
    val margin: Double? = null,
    val evidence: List<String> = emptyList(),
    val collisionIds: ExternalIds? = null
)

@Serializable
data class RatingValue(
    val value: Double,
    val count: Int? = null
)

@Serializable
data class TitleRatings(
    val key: String,
    val imdb: RatingValue? = null,
    val tmdb: RatingValue? = null,
    val anilist: Int? = null,
    val source: Double? = null,
    val updatedAt: Long = 0,
    val sourceAge: String? = null,
    val imdbAge: String? = null,
    val tmdbAge: String? = null,
    val ageCheckedAt: Long = 0
)

/** Rating and age rating from one provider request. */
data class RatingAndAge(
    val rating: RatingValue? = null,
    val age: String? = null
)

@Serializable
data class MetadataReport(
    val record: TitleMetadata,
    val candidates: List<MetadataCandidate> = emptyList()
)

@Serializable
data class MetadataCorrection(
    val key: String,
    val ids: ExternalIds,
    val note: String? = null
)

data class MatchResult(
    val status: MetadataStatus,
    val ids: ExternalIds,
    val candidate: MetadataCandidate? = null,
    val note: String? = null,
    val band: ConfidenceBand? = null,
    val margin: Double? = null,
    val evidence: List<String> = emptyList(),
    val assign: Boolean = false
)
