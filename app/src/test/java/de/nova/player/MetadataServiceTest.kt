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
import de.nova.player.metadata.MetadataPolicy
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
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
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

    private fun fakeProvider(onSearch: () -> Unit = {}): MetadataProvider =
        object : MetadataProvider {
            override val origin = MetadataOrigin.TMDB
            override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
                onSearch()
                val imdb = if (title == "B") "tt2222222" else "tt1234567"
                return listOf(MetadataCandidate(title, 2024, MediaType.MOVIE, ExternalIds(imdb = imdb)))
            }
        }

    private fun sharedService(
        scope: CoroutineScope,
        store: MetadataStore,
        gate: CompletableDeferred<Unit>,
        onLoad: () -> Unit = {},
        onSearch: () -> Unit = {}
    ): MetadataService {
        val provider = fakeProvider(onSearch)
        return MetadataService(
            scope = scope,
            store = store,
            corrections = { MetadataCorrections() },
            loadDetails = { _, _, titleUrl ->
                onLoad()
                gate.await()
                Details(
                    title = titleUrl.substringAfterLast('/').uppercase(),
                    url = titleUrl,
                    source = SourceId.FILMO,
                    kind = Kind.MOVIE,
                    year = "2024"
                )
            },
            tmdbToken = { "" },
            mdbAuth = { null },
            newResolver = { _, _, corrections ->
                MetadataResolver(provider, null, corrections, store, tmdb = provider)
            },
            now = { 1000L }
        )
    }

    @Test
    fun ensureAndResolveShareOneLookup() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        var searches = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = MetadataStore({ null }, {})
        val url = "https://filmo.to/movies/kokuho"
        val service = sharedService(scope, store, gate, { loads++ }, { searches++ })
        service.ensure(Kind.MOVIE, url, "Kokuho", SourceId.FILMO)
        val waiter = async(Dispatchers.Unconfined) {
            service.resolve(Kind.MOVIE, url, "Kokuho", SourceId.FILMO)
        }
        assertEquals(1, loads)
        assertEquals(0, searches)
        gate.complete(Unit)
        val record = waiter.await()
        assertNotNull(record)
        assertEquals(1, loads)
        assertEquals(1, searches)
        scope.cancel()
        Unit
    }

    @Test
    fun twoConcurrentResolvesShareOneLookup() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        var searches = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = MetadataStore({ null }, {})
        val url = "https://filmo.to/movies/kokuho"
        val service = sharedService(scope, store, gate, { loads++ }, { searches++ })
        val first = async(Dispatchers.Unconfined) {
            service.resolve(Kind.MOVIE, url, "Kokuho", SourceId.FILMO)
        }
        val second = async(Dispatchers.Unconfined) {
            service.resolve(Kind.MOVIE, url, "Kokuho", SourceId.FILMO)
        }
        assertEquals(1, loads)
        gate.complete(Unit)
        val a = first.await()
        val b = second.await()
        assertNotNull(a)
        assertEquals(a, b)
        assertEquals(1, loads)
        assertEquals(1, searches)
        scope.cancel()
        Unit
    }

    @Test
    fun differentTitleUrlsRunSeparately() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        var searches = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = MetadataStore({ null }, {})
        val service = sharedService(scope, store, gate, { loads++ }, { searches++ })
        val first = async(Dispatchers.Unconfined) {
            service.resolve(Kind.MOVIE, "https://filmo.to/movies/a", "A", SourceId.FILMO)
        }
        val second = async(Dispatchers.Unconfined) {
            service.resolve(Kind.MOVIE, "https://filmo.to/movies/b", "B", SourceId.FILMO)
        }
        assertEquals(2, loads)
        gate.complete(Unit)
        assertNotNull(first.await())
        assertNotNull(second.await())
        assertEquals(2, loads)
        assertEquals(2, searches)
        scope.cancel()
        Unit
    }

    @Test
    fun cancelledWaitKeepsSharedLookupRunning() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        var searches = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = MetadataStore({ null }, {})
        val url = "https://filmo.to/movies/kokuho"
        val service = sharedService(scope, store, gate, { loads++ }, { searches++ })
        service.ensure(Kind.MOVIE, url, "Kokuho", SourceId.FILMO)
        assertEquals(1, loads)
        val early = withTimeoutOrNull(50) {
            service.resolve(Kind.MOVIE, url, "Kokuho", SourceId.FILMO)
        }
        assertNull(early)
        gate.complete(Unit)
        withTimeout(2_000) {
            while (store.get(url) == null) yield()
        }
        assertEquals(1, loads)
        assertEquals(1, searches)
        assertNotNull(store.get(url))
        scope.cancel()
        Unit
    }

    @Test
    fun newCallAfterCompletionStartsFreshLookup() = runBlocking {
        var loads = 0
        var searches = 0
        var nowMs = 1000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = MetadataStore({ null }, {})
        val url = "https://filmo.to/movies/kokuho"
        val provider = fakeProvider { searches++ }
        val service = MetadataService(
            scope = scope,
            store = store,
            corrections = { MetadataCorrections() },
            loadDetails = { _, _, titleUrl ->
                loads++
                Details(
                    title = titleUrl.substringAfterLast('/').uppercase(),
                    url = titleUrl,
                    source = SourceId.FILMO,
                    kind = Kind.MOVIE,
                    year = "2024"
                )
            },
            tmdbToken = { "" },
            mdbAuth = { null },
            newResolver = { _, _, corrections ->
                MetadataResolver(provider, null, corrections, store, tmdb = provider, now = { nowMs })
            },
            now = { nowMs }
        )
        service.ensure(Kind.MOVIE, url, "Kokuho", SourceId.FILMO)
        assertEquals(1, loads)
        assertEquals(1, searches)
        nowMs += MetadataPolicy.RECHECK_MS
        service.ensure(Kind.MOVIE, url, "Kokuho", SourceId.FILMO)
        assertEquals(2, loads)
        assertEquals(2, searches)
        nowMs += MetadataPolicy.RECHECK_MS
        assertNotNull(service.resolve(Kind.MOVIE, url, "Kokuho", SourceId.FILMO))
        assertEquals(3, loads)
        assertEquals(3, searches)
        scope.cancel()
        Unit
    }

    @Test
    fun resolverErrorCallsOnErrorReturnsNullAndFreesEntry() = runBlocking {
        var loads = 0
        var searches = 0
        var errors = 0
        var fail = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = MetadataStore({ null }, {})
        val url = "https://filmo.to/movies/kokuho"
        val provider = fakeProvider { searches++ }
        val service = MetadataService(
            scope = scope,
            store = store,
            corrections = { MetadataCorrections() },
            loadDetails = { _, _, titleUrl ->
                loads++
                Details(
                    title = titleUrl.substringAfterLast('/').uppercase(),
                    url = titleUrl,
                    source = SourceId.FILMO,
                    kind = Kind.MOVIE,
                    year = "2024"
                )
            },
            tmdbToken = { "" },
            mdbAuth = { null },
            newResolver = { _, _, corrections ->
                if (fail) error("Resolver kaputt")
                MetadataResolver(provider, null, corrections, store, tmdb = provider)
            },
            now = { 1000L },
            onError = { errors++ }
        )
        assertNull(service.resolve(Kind.MOVIE, url, "Kokuho", SourceId.FILMO))
        assertEquals(1, loads)
        assertEquals(0, searches)
        assertEquals(1, errors)
        fail = false
        assertNotNull(service.resolve(Kind.MOVIE, url, "Kokuho", SourceId.FILMO))
        assertEquals(2, loads)
        assertEquals(1, searches)
        assertEquals(1, errors)
        scope.cancel()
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
    fun freshRecordSkipsMdbTokenRefreshAndNetwork() = runBlocking {
        val store = MetadataStore({ null }, {})
        val rec = TitleMetadata("https://aniworld.to/anime/x", "X", 2024, Kind.ANIME, SourceId.ANIWORLD,
            "tt21209876", ExternalIds(imdb = "tt21209876", mal = 52299), MetadataStatus.CONFIRMED, MetadataOrigin.MDBLIST, 1000, null)
        store.put(rec)
        var configured = 0
        var tokenCalls = 0
        var authCalls = 0
        val service = MetadataService(
            scope = CoroutineScope(SupervisorJob()),
            store = store,
            corrections = { MetadataCorrections() },
            loadDetails = { _, _, _ -> error("Details darf nicht laden") },
            tmdbToken = { tokenCalls++; error("Token darf nicht gelesen werden") },
            mdbAuth = { authCalls++; error("Token darf nicht erneuert werden") },
            newResolver = { _, _, _ -> error("Resolver darf nicht laufen") },
            now = { 2000L },
            mdbConfigured = { configured++; true }
        )
        assertEquals(rec, service.resolve(Kind.ANIME, rec.key, "X"))
        assertEquals(1, configured)
        assertEquals(0, tokenCalls)
        assertEquals(0, authCalls)
    }

    @Test
    fun animeWithoutMalIsRetriedWhenMdbListIsConfigured() = runBlocking {
        val store = MetadataStore({ null }, {})
        val checkedAt = 1000L
        val rec = TitleMetadata("https://aniworld.to/anime/x", "X", 2024, Kind.ANIME, SourceId.ANIWORLD,
            "tt21209876", ExternalIds(imdb = "tt21209876", tmdb = 123), MetadataStatus.CONFIRMED, MetadataOrigin.TMDB, checkedAt, null)
        store.put(rec)
        var authCalls = 0
        var searches = 0
        val provider = object : MetadataProvider {
            override val origin = MetadataOrigin.TMDB
            override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
                searches += 1
                return emptyList()
            }
        }
        val service = MetadataService(
            scope = CoroutineScope(SupervisorJob()),
            store = store,
            corrections = { MetadataCorrections() },
            loadDetails = { _, _, _ -> null },
            tmdbToken = { "" },
            mdbAuth = { authCalls++; MdbListAuth.ApiKey("key") },
            newResolver = { _, _, corrections -> MetadataResolver(provider, null, corrections, store) },
            now = { checkedAt + 25L * 60 * 60 * 1000 },
            mdbConfigured = { true }
        )
        service.resolve(Kind.ANIME, rec.key, "X")
        assertTrue(authCalls > 0)
        assertTrue(searches > 0)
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

    @Test
    fun hdFilmeSourceIsPassedToLoadDetailsAndRecord() = runBlocking {
        val store = MetadataStore({ null }, {})
        var searchCalls = 0
        val provider = object : MetadataProvider {
            override val origin = MetadataOrigin.TMDB
            override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
                searchCalls += 1
                return emptyList()
            }
            override suspend fun byTmdb(tmdbId: Int, kind: Kind): MetadataCandidate? {
                assertEquals(949, tmdbId)
                assertEquals(Kind.MOVIE, kind)
                return MetadataCandidate(
                    "Heat", 1995, MediaType.MOVIE, ExternalIds(imdb = "tt0113277", tmdb = 949),
                    genres = listOf("Action", "Drama", "Krimi"), runtimeMinutes = 170
                )
            }
        }
        val url = "https://hdfilme.to/filme1/949-heat-stream"
        var seenSource: SourceId? = null
        val details = Details(
            title = "Heat", url = url, source = SourceId.HD_FILME, kind = Kind.MOVIE, tmdbId = 949,
            year = "1995", genres = listOf("Action", "Drama", "Krimi"), extra = "170 Min.",
            directors = listOf("Michael Mann"), actors = listOf("Al Pacino")
        )
        val service = MetadataService(
            CoroutineScope(SupervisorJob()), store, { MetadataCorrections() },
            { _, source, _ -> seenSource = source; details },
            { "tmdb-token" }, { null },
            { _, _, corrections -> MetadataResolver(provider, null, corrections, store, tmdb = provider) },
            now = { 1000L }
        )
        val rec = service.resolve(Kind.MOVIE, url, "Heat", SourceId.HD_FILME)
        assertEquals(SourceId.HD_FILME, seenSource)
        assertEquals(SourceId.HD_FILME, rec?.source)
        assertEquals(949, rec?.ids?.tmdb)
        assertEquals("tt0113277", rec?.ids?.imdb)
        assertEquals(MetadataStatus.CONFIRMED, rec?.status)
        assertEquals(0, searchCalls)
    }
}
