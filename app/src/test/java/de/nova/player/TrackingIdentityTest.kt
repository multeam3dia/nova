package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.MappedMalEpisode
import de.nova.player.metadata.MappedSkipEpisodes
import de.nova.player.metadata.MdbListAuth
import de.nova.player.metadata.MdbListClient
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.metadata.TitleMetadata
import de.nova.player.tracking.MediaKey
import de.nova.player.tracking.TrackKind
import de.nova.player.tracking.TrackingMediaLookup
import de.nova.player.tracking.TrackingResolver
import de.nova.player.tracking.TrackingService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingIdentityTest {
    private class FakeLookup(
        var meta: TitleMetadata?,
        var mal: MappedMalEpisode? = null,
        var absolute: Int? = 16,
        var skip: MappedSkipEpisodes? = MappedSkipEpisodes(
            tmdb = ServiceEpisode(1, 3), tvdb = ServiceEpisode(2, 4)
        )
    ) : TrackingMediaLookup {
        var metadataCalls = 0
        override suspend fun metadata(kind: Kind, titleUrl: String, title: String, source: SourceId): TitleMetadata? {
            metadataCalls++; return meta
        }
        override suspend fun malEpisode(titleUrl: String, source: SourceId, malId: Int, season: Int, number: Int) = mal
        override suspend fun absoluteEpisode(titleUrl: String, source: SourceId, season: Int, number: Int) = absolute
        override suspend fun skipEpisodes(absolute: Int, tmdbId: Int?, tvdbId: Int?) = skip
    }

    @After
    fun tearDown() {
        Net.apiTransport = null
    }

    private fun meta(kind: Kind, mal: Int? = 16498, tvdb: Int? = 267440, tmdb: Int? = 1429, imdb: String? = "tt2560140") =
        TitleMetadata("title", "Anime", 2013, kind, SourceId.ANIWORLD, imdb,
            ExternalIds(imdb = imdb, tmdb = tmdb, tvdb = tvdb, mal = mal), MetadataStatus.FILLED,
            MetadataOrigin.MDBLIST, 1L, null, null)

    @Test fun splitSeasonUsesMappedMalEntryAndEpisode() = runBlocking {
        val lookup = FakeLookup(meta(Kind.ANIME), mal = MappedMalEpisode(25777, 4, 28, 2, 4, true))
        val resolver = TrackingResolver(lookup)
        val title = resolver.resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        val target = resolver.target(title, TrackingService.SIMKL, 2, 4)!!
        assertEquals("mal:25777", target.ref.bucket)
        assertEquals(MediaKey(null, 4), target.key)
        assertEquals(25777, target.ref.ids.mal)
        assertEquals(TrackKind.ANIME, target.ref.kind)
        assertEquals(1, lookup.metadataCalls)
    }

    @Test fun otherSeasonCanUseDifferentMalEntry() = runBlocking {
        val lookup = FakeLookup(meta(Kind.ANIME), mal = MappedMalEpisode(35760, 2, 26, 3, 2, true))
        val resolver = TrackingResolver(lookup)
        val title = resolver.resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        val target = resolver.target(title, TrackingService.MAL, 3, 2)!!
        assertEquals("mal:35760", target.ref.bucket)
        assertEquals(MediaKey(null, 2), target.key)
    }

    @Test fun mdbListAnimeKeepsIdAndCoordinateFromSameProviderAndNeverSendsMal() = runBlocking {
        val lookup = FakeLookup(meta(Kind.ANIME), mal = MappedMalEpisode(16498, 1, 1, 1, 1, false))
        val resolver = TrackingResolver(lookup)
        val title = resolver.resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        val tvdb = resolver.target(title, TrackingService.MDBLIST, 1, 3)!!
        assertEquals(MediaKey(2, 4), tvdb.key)
        assertEquals(267440, tvdb.ref.ids.tvdb)
        assertNull(tvdb.ref.ids.mal)
        assertNull(tvdb.ref.ids.tmdb)
        assertEquals(TrackKind.SHOW, tvdb.ref.kind)
        assertEquals("title", tvdb.ref.bucket)
    }

    @Test fun mdbListAnimeUsesTmdbOnlyWhenTvdbMappingIsMissing() = runBlocking {
        val lookup = FakeLookup(
            meta(Kind.ANIME, tvdb = null),
            skip = MappedSkipEpisodes(tmdb = ServiceEpisode(1, 3), tvdb = ServiceEpisode(2, 4))
        )
        val title = TrackingResolver(lookup).resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        val target = TrackingResolver(lookup).target(title, TrackingService.MDBLIST, 1, 3)!!
        assertEquals(MediaKey(1, 3), target.key)
        assertEquals(1429, target.ref.ids.tmdb)
        assertNull(target.ref.ids.tvdb)
    }

    @Test fun missingMappingSpecialAndWrongTypeStayUnbound() = runBlocking {
        val resolver = TrackingResolver(FakeLookup(meta(Kind.ANIME), mal = null, skip = null))
        val title = resolver.resolveTitle("p", Kind.ANIME, "/aot", "AoT", SourceId.ANIWORLD)!!
        assertNull(resolver.target(title, TrackingService.MAL, 1, 1))
        assertNull(resolver.target(title, TrackingService.MDBLIST, 1, 1))
        assertNull(resolver.target(title, TrackingService.MAL, 0, 1))
    }

    @Test fun malRejectsSeriesAndMovieMapsToMovieKey() = runBlocking {
        val seriesResolver = TrackingResolver(FakeLookup(meta(Kind.SERIES, mal = null)))
        val series = seriesResolver.resolveTitle("p", Kind.SERIES, "/dark", "Dark", SourceId.SERIENSTREAM)!!
        assertNull(seriesResolver.target(series, TrackingService.MAL, 1, 2))
        assertEquals(MediaKey(1, 2), seriesResolver.target(series, TrackingService.MDBLIST, 1, 2)!!.key)
        val movie = TrackingResolver(FakeLookup(meta(Kind.MOVIE, mal = null)))
            .resolveTitle("p", Kind.MOVIE, "/film", "Film", SourceId.SERIENSTREAM)!!
        assertEquals(MediaKey.MOVIE, TrackingResolver(FakeLookup(meta(Kind.MOVIE, mal = null))).target(movie, TrackingService.SIMKL, 0, 0)!!.key)
    }

    @Test fun animeFilmCanUseMalAsOneEpisodeAnime() = runBlocking {
        val resolver = TrackingResolver(FakeLookup(meta(Kind.ANIME)))
        val title = resolver.resolveTitle("p", Kind.ANIME, "/film", "Film", SourceId.ANIWORLD)!!
        val target = resolver.target(title, TrackingService.MAL, 1, 0)!!
        assertEquals(MediaKey(null, 1), target.key)
        assertEquals(16498, target.ref.ids.mal)
    }

    @Test fun animeFilmInsideMoviesListUsesItsOwnMetadata() = runBlocking {
        val resolver = TrackingResolver(FakeLookup(meta(Kind.ANIME, mal = 61967)))
        val title = resolver.resolveTitle(
            "p", Kind.ANIME, "/anime/show#film=5", "Film", SourceId.ANIWORLD
        )!!
        val mal = resolver.target(title, TrackingService.MAL, 0, 5)!!
        assertEquals("mal:61967", mal.ref.bucket)
        assertEquals(MediaKey(null, 1), mal.key)
        val simkl = resolver.target(title, TrackingService.SIMKL, 0, 5)!!
        assertEquals(TrackKind.ANIME, simkl.ref.kind)
        assertEquals("mal:61967", simkl.ref.bucket)
        assertEquals(MediaKey(null, 1), simkl.key)
        val mdb = resolver.target(title, TrackingService.MDBLIST, 0, 5)!!
        assertEquals(TrackKind.MOVIE, mdb.ref.kind)
        assertEquals(MediaKey.MOVIE, mdb.key)
    }

    @Test fun mdbListClientReadsKitsuId() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.contains("/imdb/show/tt2560140"))
            """{"title":"Attack on Titan","type":"show","ids":{"imdb":"tt2560140","tmdb":1429,"tvdb":267440,"mal":16498,"kitsu":7442}}"""
        }
        val candidate = MdbListClient(MdbListAuth.ApiKey("k")).byImdb("tt2560140", Kind.ANIME)!!
        assertEquals(7442, candidate.ids.kitsu)
    }
}
