package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.ImdbSuggestionClient
import de.nova.player.metadata.MediaType
import de.nova.player.metadata.MetadataCandidate
import de.nova.player.metadata.MdbListAuth
import de.nova.player.metadata.MetadataCorrections
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataProvider
import de.nova.player.metadata.MetadataResolver
import de.nova.player.metadata.MetadataService
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.MetadataStore
import de.nova.player.metadata.TitleMetadata
import de.nova.player.metadata.TmdbClient
import de.nova.player.metadata.completeEpisodeCount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataServiceTest {

    @org.junit.Before
    fun setUp() {
        Net.transport = null
        Net.apiTransport = null
        TmdbClient.clearCache()
    }

    @After
    fun tearDown() {
        Net.transport = null
        Net.apiTransport = null
        TmdbClient.clearCache()
    }

    @Test
    fun ensureRunsOncePerTitleAtATime() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = MetadataStore({ null }, {})
        val service = MetadataService(scope, store, { MetadataCorrections() },
            { _, _, _ -> loads++; gate.await(); null }, { "" }, { null }, { _, _, _ -> error("nicht erreicht") })
        service.ensure(Kind.ANIME, "https://aniworld.to/anime/x/staffel-1/episode-1", "X")
        service.ensure(Kind.ANIME, "https://aniworld.to/anime/x/staffel-1/episode-2", "X")
        assertEquals(1, loads)
        scope.cancel()
        gate.complete(Unit)
        Unit
    }

    @Test
    fun resolveSkipsFreshRecord() = runBlocking {
        val store = MetadataStore({ null }, {})
        val rec = TitleMetadata("https://aniworld.to/anime/x", "X", 2024, Kind.ANIME, SourceId.ANIWORLD,
            "tt21209876", ExternalIds(imdb = "tt21209876", mal = 52299), MetadataStatus.CONFIRMED, MetadataOrigin.MDBLIST, 1000, null)
        store.put(rec)
        var called = 0
        val service = MetadataService(CoroutineScope(SupervisorJob()), store, { MetadataCorrections() },
            { _, _, _ -> error("Details darf nicht laden") }, { "" }, { MdbListAuth.ApiKey("key") },
            { _, _, _ -> called++; error("nicht erreicht") }, now = { 2000L })
        assertEquals(rec, service.resolve(Kind.ANIME, rec.key, "X"))
        assertEquals(0, called)
    }

    @Test
    fun episodeCountNeedsAllNumberedSeasons() {
        val details = Details(
            "Dark", "https://serienstream.to/serie/dark", SourceId.SERIENSTREAM, Kind.SERIES,
            seasons = listOf(
                Season("Staffel 1", "s1", 1),
                Season("Staffel 2", "s2", 2),
                Season("Filme", "filme", null)
            )
        )
        val episodes = listOf(
            Episode("E1", "e1", 1, 1), Episode("E2", "e2", 2, 1)
        )
        assertNull(completeEpisodeCount(details, { if (it == "s1") episodes else null }))
        assertNull(completeEpisodeCount(details, { if (it == "s1") episodes else emptyList() }))
        assertEquals(4, completeEpisodeCount(details, { if (it == "filme") emptyList() else episodes }))
        assertEquals(6, completeEpisodeCount(details) { if (it == "s1") episodes else episodes + episodes })
    }

    @Test
    fun filmoKokuhoPassesMetadataToResolver() = runBlocking {
        val store = MetadataStore({ null }, {})
        val provider = object : MetadataProvider {
            override val origin = MetadataOrigin.TMDB
            override suspend fun search(title: String, year: Int?, kind: Kind?) =
                listOf(
                    MetadataCandidate(
                        "Kokuho", 2025, MediaType.MOVIE, ExternalIds(imdb = "tt1234567"),
                        genres = listOf("Drama", "Musik"), runtimeMinutes = 174
                    )
                )
        }
        val details = Details(
            title = "Kokuho - Meister des Kabuki",
            url = "https://filmo.to/movies/kokuho-meister-des-kabuki",
            source = SourceId.FILMO,
            kind = Kind.MOVIE,
            description = "Nach dem Tod seines Vaters wird der 14-jährige Kikuo Kabuki-Schauspieler.",
            year = "2025",
            genres = listOf("Drama", "Musik"),
            extra = "174 Min."
        )
        val service = MetadataService(CoroutineScope(SupervisorJob()), store, { MetadataCorrections() },
            { _, _, _ -> details }, { "" }, { null },
            { _, _, corrections -> MetadataResolver(provider, null, corrections, store) },
            now = { 1000L })
        val rec = service.resolve(Kind.MOVIE, details.url, details.title)
        assertEquals(MetadataStatus.FILLED, rec?.status)
        assertEquals("tt1234567", rec?.ids?.imdb)
    }

    @Test
    fun servicePassesPeopleAndCountryToQuery() = runBlocking {
        val store = MetadataStore({ null }, {})
        val provider = object : MetadataProvider {
            override val origin = MetadataOrigin.TMDB
            override suspend fun search(title: String, year: Int?, kind: Kind?) =
                listOf(
                    MetadataCandidate(
                        "Kokuho", 2025, MediaType.MOVIE, ExternalIds(imdb = "tt1234567"),
                        directors = listOf("Takashi Yamazaki"),
                        actors = listOf("Ryusei Yokohama"),
                        countries = listOf("Japan")
                    )
                )
        }
        val details = Details(
            title = "Kokuho - Meister des Kabuki",
            url = "https://filmo.to/movies/kokuho-meister-des-kabuki",
            source = SourceId.FILMO,
            kind = Kind.MOVIE,
            year = "2025",
            directors = listOf("Takashi Yamazaki"),
            actors = listOf("Ryusei Yokohama"),
            countries = listOf("Japan")
        )
        val service = MetadataService(CoroutineScope(SupervisorJob()), store, { MetadataCorrections() },
            { _, _, _ -> details }, { "" }, { null },
            { _, _, corrections -> MetadataResolver(provider, null, corrections, store) },
            now = { 1000L })
        val rec = service.resolve(Kind.MOVIE, details.url, details.title)
        assertEquals(MetadataStatus.FILLED, rec?.status)
        assertEquals("tt1234567", rec?.ids?.imdb)
        assertTrue(rec?.evidence?.contains("metadata_directors") == true)
        assertTrue(rec?.evidence?.contains("metadata_country") == true)
    }

    @Test
    fun tmdbOnlyResolvesWithoutMdb() = runBlocking {
        Net.transport = { """{"d":[]}""" }
        Net.apiTransport = { _, _, _ -> """{"results":[]}""" }
        val store = MetadataStore({ null }, {})
        var gotTmdb: MetadataProvider? = null
        var gotMdb: MetadataProvider? = null
        val service = MetadataService(CoroutineScope(SupervisorJob()), store, { MetadataCorrections() },
            { _, _, _ -> null }, { "tmdb-token" }, { null },
            { tmdb, mdb, corrections ->
                gotTmdb = tmdb; gotMdb = mdb
                MetadataResolver(ImdbSuggestionClient(), mdb, corrections, store, tmdb = tmdb)
            }, now = { 1000L })
        service.resolve(Kind.ANIME, "https://aniworld.to/anime/x", "X")
        assertNotNull(gotTmdb)
        assertNull(gotMdb)
    }
}
