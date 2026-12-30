package de.nova.player.tracking

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MappedMalEpisode
import de.nova.player.metadata.MappedSkipEpisodes
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.metadata.TitleMetadata

interface TrackingMediaLookup {
    suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId): TitleMetadata?
    suspend fun malEpisode(
        titleUrl: String,
        source: SourceId,
        malId: Int,
        season: Int,
        number: Int
    ): MappedMalEpisode?
    suspend fun absoluteEpisode(titleUrl: String, source: SourceId, season: Int, number: Int): Int?
    suspend fun skipEpisodes(absolute: Int, tmdbId: Int?, tvdbId: Int?): MappedSkipEpisodes?
}

data class TrackingTitle(
    val titleKey: String,
    val title: String,
    val kind: Kind,
    val source: SourceId,
    val year: Int?,
    val ids: TrackingIds,
    val malId: Int?
)

data class TrackingTarget(
    val service: TrackingService,
    val ref: RemoteRef,
    val key: MediaKey
)

fun ExternalIds.toTrackingIds(): TrackingIds = TrackingIds(
    imdb = imdb,
    tmdb = tmdb,
    tvdb = tvdb,
    mal = mal,
    kitsu = kitsu,
    mdblist = mdblist
)

class TrackingResolver(private val lookup: TrackingMediaLookup) {

    @Suppress("UNUSED_PARAMETER")
    suspend fun resolveTitle(
        profile: String,
        kind: Kind,
        titleUrl: String,
        title: String,
        source: SourceId
    ): TrackingTitle? {
        val meta = lookup.metadata(kind, titleUrl, title, source) ?: return null
        val ids = meta.ids.toTrackingIds()
        return TrackingTitle(
            titleKey = titleUrl,
            title = meta.title.ifBlank { title },
            kind = kind,
            source = source,
            year = meta.year,
            ids = ids,
            malId = ids.mal
        )
    }

    suspend fun absoluteEpisode(
        title: TrackingTitle,
        season: Int,
        number: Int
    ): Int? = lookup.absoluteEpisode(title.titleKey, title.source, season, number)

    suspend fun tvdbEpisode(
        absolute: Int,
        tmdbId: Int?,
        tvdbId: Int?
    ): ServiceEpisode? {
        if (absolute <= 0) return null
        if (tmdbId == null && tvdbId == null) return null
        return lookup.skipEpisodes(absolute, tmdbId, tvdbId)?.tvdb
    }

    suspend fun target(
        title: TrackingTitle,
        service: TrackingService,
        season: Int,
        number: Int
    ): TrackingTarget? {
        val isMovie = title.kind == Kind.MOVIE ||
            (title.kind == Kind.ANIME && (number <= 0 ||
                (season <= 0 && TrackingKeys.isFilmKey(title.titleKey))))
        if (isMovie) {
            // Anime films live in the anime catalog on Simkl when a MAL ID is known.
            if (service == TrackingService.MAL ||
                (service == TrackingService.SIMKL && title.kind == Kind.ANIME && title.ids.mal != null)
            ) {
                if (title.kind != Kind.ANIME) return null
                val malId = title.ids.mal ?: return null
                return TrackingTarget(
                    service = service,
                    ref = RemoteRef(
                        kind = TrackKind.ANIME,
                        ids = TrackingIds(mal = malId),
                        bucket = "mal:$malId",
                        title = title.title,
                        year = title.year
                    ),
                    key = MediaKey(null, 1)
                )
            }
            val hasId = when (service) {
                TrackingService.SIMKL -> title.ids.imdb != null || title.ids.tmdb != null ||
                    title.ids.tvdb != null || title.ids.kitsu != null
                TrackingService.MDBLIST -> title.ids.imdb != null || title.ids.tmdb != null ||
                    title.ids.tvdb != null || title.ids.kitsu != null || title.ids.mdblist != null
                TrackingService.MAL -> false
            }
            if (!hasId) return null
            return TrackingTarget(
                service = service,
                ref = RemoteRef(
                    kind = TrackKind.MOVIE,
                    ids = title.ids,
                    bucket = "title",
                    title = title.title,
                    year = title.year
                ),
                key = MediaKey.MOVIE
            )
        }

        if (title.kind == Kind.ANIME) {
            if (season <= 0) return null
            return when (service) {
                TrackingService.MAL, TrackingService.SIMKL -> {
                    val malId = title.malId ?: return null
                    val mapped = lookup.malEpisode(
                        title.titleKey, title.source, malId, season, number
                    ) ?: return null
                    TrackingTarget(
                        service = service,
                        ref = RemoteRef(
                            kind = TrackKind.ANIME,
                            ids = TrackingIds(mal = mapped.malId),
                            bucket = "mal:${mapped.malId}",
                            title = title.title,
                            year = title.year
                        ),
                        key = MediaKey(null, mapped.episode)
                    )
                }
                TrackingService.MDBLIST -> {
                    val absolute = lookup.absoluteEpisode(
                        title.titleKey, title.source, season, number
                    ) ?: return null
                    val mapped = lookup.skipEpisodes(
                        absolute, title.ids.tmdb, title.ids.tvdb
                    ) ?: return null
                    val tvdbId = title.ids.tvdb
                    val tmdbId = title.ids.tmdb
                    val ids: TrackingIds
                    val episode: ServiceEpisode
                    if (tvdbId != null && mapped.tvdb != null) {
                        ids = TrackingIds(tvdb = tvdbId, mdblist = title.ids.mdblist)
                        episode = mapped.tvdb
                    } else if (tmdbId != null && mapped.tmdb != null) {
                        ids = TrackingIds(tmdb = tmdbId, mdblist = title.ids.mdblist)
                        episode = mapped.tmdb
                    } else {
                        return null
                    }
                    TrackingTarget(
                        service = service,
                        ref = RemoteRef(
                            kind = TrackKind.SHOW,
                            ids = ids,
                            bucket = "title",
                            title = title.title,
                            year = title.year
                        ),
                        key = MediaKey(episode.season, episode.episode)
                    )
                }
            }
        }

        if (title.kind == Kind.SERIES) {
            if (service == TrackingService.MAL || season <= 0) return null
            if (title.ids.tvdb == null && title.ids.tmdb == null && title.ids.imdb == null) {
                return null
            }
            return TrackingTarget(
                service = service,
                ref = RemoteRef(
                    kind = TrackKind.SHOW,
                    ids = title.ids,
                    bucket = "title",
                    title = title.title,
                    year = title.year
                ),
                key = MediaKey(season, number)
            )
        }

        return null
    }
}
