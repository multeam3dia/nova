package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.KitsuClient
import de.nova.player.metadata.MediaType
import de.nova.player.metadata.MetadataCandidate
import de.nova.player.metadata.MetadataCorrections
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataPolicy
import de.nova.player.metadata.MetadataProvider
import de.nova.player.metadata.MetadataQuery
import de.nova.player.metadata.MetadataResolver
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.MetadataStore
import de.nova.player.metadata.TitleMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeProvider(
    override val origin: MetadataOrigin,
    var hits: List<MetadataCandidate> = emptyList(),
    var byId: MetadataCandidate? = null,
    var error: Throwable? = null
) : MetadataProvider {
    var searches = 0
    var lookups = 0
    override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
        searches++; error?.let { throw it }; return hits
    }
    override suspend fun byImdb(imdbId: String, kind: Kind): MetadataCandidate? {
        lookups++; error?.let { throw it }; return byId
    }
}

private fun query(imdb: String? = "tt21209876", year: Int? = 2024) =
    MetadataQuery("https://aniworld.to/anime/solo-leveling", "Solo Leveling", year, Kind.ANIME, SourceId.ANIWORLD, imdb)

class MetadataResolverTest {

    @Before
    fun setUp() {
        KitsuClient.clearCache()
        Net.apiTransport = { url, _, _ ->
            if (url.contains("kitsu.io")) """{"data":[]}""" else error("unerwartet: $url")
        }
    }

    @After
    fun tearDown() {
        Net.apiTransport = null
        KitsuClient.clearCache()
    }

    @Test
    fun curatedCorrectionWinsWithoutNetwork() = runBlocking {
        val imdb = FakeProvider(MetadataOrigin.IMDB)
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, error = IllegalStateException("darf nicht laufen"))
        val tmdb = FakeProvider(MetadataOrigin.TMDB, error = IllegalStateException("darf nicht laufen"))
        val corrections = MetadataCorrections.parse("""{"format":1,"titles":[{"key":"https://aniworld.to/anime/solo-leveling","ids":{"imdb":"tt21209876","mal":52299}}]}""")!!
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(imdb, mdb, corrections, store, tmdb = tmdb).resolve(query())
        assertEquals(MetadataStatus.CURATED, result.status)
        assertEquals(MetadataOrigin.CORRECTION, result.origin)
        assertEquals(52299, result.ids.mal)
        assertEquals(0, imdb.searches + mdb.searches + tmdb.searches)
    }

    @Test
    fun traceShowsProviderAttemptsAndDecision() = runBlocking {
        val messages = ArrayList<String>()
        val imdb = FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen"))
        val mdb = FakeProvider(
            MetadataOrigin.MDBLIST,
            hits = listOf(
                MetadataCandidate(
                    "Solo Leveling", 2024, MediaType.SHOW,
                    ExternalIds(imdb = "tt21209876", mal = 52299)
                )
            )
        )
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        MetadataResolver(
            imdb, mdb, MetadataCorrections(), store, trace = { messages.add(it) }
        ).resolve(query())
        assertTrue(messages.any { it.contains("Anbieter MDBList: 1 Treffer") })
        assertTrue(
            messages.any {
                it.contains("Entscheidung: Status=CONFIRMED") && it.contains("MAL=52299")
            }
        )
    }

    @Test
    fun sourceImdbIsConfirmedByMdbAndGetsMal() = runBlocking {
        val imdb = FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen"))
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876", mal = 52299))))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(imdb, mdb, MetadataCorrections(), store).resolve(query())
        assertEquals(MetadataStatus.CONFIRMED, result.status)
        assertEquals(52299, result.ids.mal)
        assertEquals(MetadataOrigin.MDBLIST, result.origin)
        assertTrue(store.reports().isEmpty())
    }

    @Test
    fun savedAnimeWithoutMalGetsMalByIdLookup() = runBlocking {
        val imdb = FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen"))
        val mdb = FakeProvider(
            MetadataOrigin.MDBLIST,
            byId = MetadataCandidate("Detective Conan", 1996, MediaType.SHOW,
                ExternalIds(imdb = "tt0131179", tmdb = 30983, tvdb = 72454, mal = 235))
        )
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val key = "https://serienstream.to/serie/detektiv-conan"
        store.put(
            TitleMetadata(
                key = key, title = "Detektiv Conan", year = 1996, kind = Kind.ANIME,
                source = SourceId.SERIENSTREAM, sourceImdb = "tt0131179",
                ids = ExternalIds(imdb = "tt0131179"), status = MetadataStatus.CONFIRMED,
                origin = MetadataOrigin.TMDB, checkedAt = 1000L, note = null
            )
        )
        val q = MetadataQuery(
            key, "Detektiv Conan", 1996, Kind.ANIME, SourceId.SERIENSTREAM, "tt0131179"
        )
        val resolver = MetadataResolver(imdb, mdb, MetadataCorrections(), store, now = { 2000L })
        val result = resolver.resolve(q)
        assertEquals(235, result.ids.mal)
        assertEquals(72454, result.ids.tvdb)
        assertEquals(1, mdb.lookups)
        assertEquals(0, mdb.searches)
        assertEquals(235, store.get(key)?.ids?.mal)
        assertEquals(72454, store.get(key)?.ids?.tvdb)
    }

    @Test
    fun savedAnimeWithMalButWithoutTvdbGetsTvdbByIdLookup() = runBlocking {
        val mdb = FakeProvider(
            MetadataOrigin.MDBLIST,
            byId = MetadataCandidate("Detective Conan", 1996, MediaType.SHOW,
                ExternalIds(imdb = "tt0131179", tmdb = 30983, tvdb = 72454, mal = 235))
        )
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val key = "https://serienstream.to/serie/detektiv-conan"
        store.put(
            TitleMetadata(
                key = key, title = "Detektiv Conan", year = 1996, kind = Kind.ANIME,
                source = SourceId.SERIENSTREAM, sourceImdb = "tt0131179",
                ids = ExternalIds(imdb = "tt0131179", tmdb = 30983, mal = 235),
                status = MetadataStatus.CONFIRMED, origin = MetadataOrigin.TMDB,
                checkedAt = 1000L, note = null
            )
        )
        val q = MetadataQuery(
            key, "Detektiv Conan", 1996, Kind.ANIME, SourceId.SERIENSTREAM, "tt0131179"
        )
        val result = MetadataResolver(
            FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store, now = { 2000L }
        ).resolve(q)
        assertEquals(72454, result.ids.tvdb)
        assertEquals(235, result.ids.mal)
        assertEquals(1, mdb.lookups)
    }

    @Test
    fun wrongSourceIsCorrectedAndReported() = runBlocking {
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876", mal = 52299))))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store).resolve(query(imdb = "tt0000001"))
        assertEquals(MetadataStatus.CORRECTED, result.status)
        assertEquals("tt21209876", result.ids.imdb)
        assertEquals(MetadataStatus.CORRECTED, store.reports().single().record.status)
    }

    @Test
    fun missingSourceUsesImdbWithoutKeyAndReportsFilled() = runBlocking {
        val imdb = FakeProvider(MetadataOrigin.IMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876"))))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(imdb, null, MetadataCorrections(), store).resolve(query(imdb = null))
        assertEquals(MetadataStatus.FILLED, result.status)
        assertEquals(MetadataOrigin.IMDB, result.origin)
        assertEquals(MetadataStatus.FILLED, store.reports().single().record.status)
    }

    @Test
    fun tmdbOnlyFillsImdbAndTvdbWithoutMal() = runBlocking {
        val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12)))
        val imdb = FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen"))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(imdb, null, MetadataCorrections(), store, tmdb = tmdb).resolve(query(imdb = null))
        assertEquals(MetadataStatus.FILLED, result.status)
        assertEquals(MetadataOrigin.TMDB, result.origin)
        assertEquals("tt21209876", result.ids.imdb)
        assertEquals(12345, result.ids.tvdb)
        assertNull(result.ids.mal)
    }

    @Test
    fun tmdbAndMdbMergeMalIntoBestCandidate() = runBlocking {
        val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12)))
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", mal = 52299))))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen")), mdb,
            MetadataCorrections(), store, tmdb = tmdb).resolve(query())
        assertEquals(MetadataStatus.CONFIRMED, result.status)
        assertEquals(MetadataOrigin.TMDB, result.origin)
        assertEquals(52299, result.ids.mal)
        assertEquals(12345, result.ids.tvdb)
    }

    @Test
    fun tmdbFindVerifiesSourceImdb() = runBlocking {
        val tmdb = FakeProvider(MetadataOrigin.TMDB, byId = MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12))
        val imdb = FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen"))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(imdb, null, MetadataCorrections(), store, tmdb = tmdb).resolve(query())
        assertEquals(MetadataStatus.CONFIRMED, result.status)
        assertEquals(MetadataOrigin.TMDB, result.origin)
        assertEquals(1, tmdb.lookups)
    }

    @Test
    fun tmdbFailureFallsBackToMdb() = runBlocking {
        val tmdb = FakeProvider(MetadataOrigin.TMDB, error = HttpError(401, "https://api.themoviedb.org"))
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", mal = 52299))))
        var file: String? = null
        val errors = mutableListOf<Throwable>()
        val result = MetadataResolver(FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen")), mdb,
            MetadataCorrections(), MetadataStore({ file }, { file = it }), tmdb = tmdb, onError = { errors += it }).resolve(query())
        assertEquals(MetadataStatus.CONFIRMED, result.status)
        assertEquals(MetadataOrigin.MDBLIST, result.origin)
        assertEquals(1, errors.size)
    }

    @Test
    fun tmdbAndMdbFailureFallsBackToImdb() = runBlocking {
        val tmdb = FakeProvider(MetadataOrigin.TMDB, error = HttpError(401, "https://api.themoviedb.org"))
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, error = HttpError(401, "https://api.mdblist.com"))
        val imdb = FakeProvider(MetadataOrigin.IMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876"))))
        var file: String? = null
        val errors = mutableListOf<Throwable>()
        val result = MetadataResolver(imdb, mdb, MetadataCorrections(), MetadataStore({ file }, { file = it }),
            tmdb = tmdb, onError = { errors += it }).resolve(query())
        assertEquals(MetadataStatus.CONFIRMED, result.status)
        assertEquals(MetadataOrigin.IMDB, result.origin)
        assertEquals(2, errors.size)
    }

    @Test
    fun mdbFailureFallsBackToImdb() = runBlocking {
        val imdb = FakeProvider(MetadataOrigin.IMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876"))))
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, error = HttpError(401, "https://api.mdblist.com/x?apikey=geheim"))
        var file: String? = null
        val errors = mutableListOf<Throwable>()
        val result = MetadataResolver(imdb, mdb, MetadataCorrections(), MetadataStore({ file }, { file = it }), onError = { errors += it }).resolve(query())
        assertEquals(MetadataStatus.CONFIRMED, result.status)
        assertEquals(MetadataOrigin.IMDB, result.origin)
        assertEquals(1, errors.size)
        assertFalse(errors.single().message.orEmpty().contains("geheim"))
    }

    @Test
    fun bothProvidersFailKeepsSourceAndRetries() = runBlocking {
        val imdb = FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("kein Netz"))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val resolver = MetadataResolver(imdb, null, MetadataCorrections(), store, now = { 1000L })
        val result = resolver.resolve(query())
        assertEquals(MetadataStatus.FAILED, result.status)
        assertEquals("tt21209876", result.ids.imdb)
        assertTrue(store.reports().isEmpty())
        assertTrue(MetadataPolicy.isDue(result, 1000 + MetadataPolicy.RETRY_FAILED_MS, false))
    }

    @Test
    fun mergeMatchesMdbCandidateByTmdbWhenMdbLacksImdb() = runBlocking {
        val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12)))
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(tmdb = 127532, mal = 52299))))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store, tmdb = tmdb)
            .resolve(query(imdb = null))
        assertEquals(MetadataStatus.FILLED, result.status)
        assertEquals("tt21209876", result.ids.imdb)
        assertEquals(52299, result.ids.mal)
        assertEquals(12345, result.ids.tvdb)
    }

    @Test
    fun sourceImdbAnimeFetchesMalByIdWhenSearchMissesIt() = runBlocking {
        val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12)))
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = emptyList(), byId = MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532, mal = 52299)))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store, tmdb = tmdb)
            .resolve(query())
        assertEquals(MetadataStatus.CONFIRMED, result.status)
        assertEquals(52299, result.ids.mal)
        assertEquals(1, mdb.lookups)
    }

    @Test
    fun sourceImdbStaysKeptWhenNoCandidateMatches() = runBlocking {
        val imdb = FakeProvider(MetadataOrigin.IMDB, hits = emptyList())
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(imdb, null, MetadataCorrections(), store).resolve(query(imdb = "tt21209876"))
        assertEquals(MetadataStatus.KEPT, result.status)
        assertEquals("tt21209876", result.ids.imdb)
        assertEquals(MetadataStatus.KEPT, store.reports().single().record.status)
    }

    @Test
    fun duplicateTargetOnAnotherPageIsFlaggedForReview() = runBlocking {
        val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532), episodeCount = 12)))
        val imdb = FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen"))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val resolver = MetadataResolver(imdb, null, MetadataCorrections(), store, tmdb = tmdb, now = { 1000L })
        val first = resolver.resolve(query(imdb = null))
        assertEquals(MetadataStatus.FILLED, first.status)

        val second = resolver.resolve(query(imdb = null).copy(
            key = "https://aniworld.to/anime/solo-leveling-2",
            title = "Solo Leveling"
        ))
        assertEquals(MetadataStatus.UNRESOLVED, second.status)
        assertEquals("target_collision", second.note)
        assertNull(second.ids.imdb)
        assertNull(second.ids.tmdb)
        assertTrue(second.evidence.contains("target_collision"))
        val firstAfter = store.get(first.key)
        assertEquals(MetadataStatus.UNRESOLVED, firstAfter?.status)
        assertEquals("target_collision", firstAfter?.note)
        assertTrue(firstAfter?.evidence?.contains("target_collision") == true)
        assertEquals(
            "target_collision",
            store.reports().first { it.record.key == first.key }.record.note
        )

        val third = resolver.resolve(query(imdb = null).copy(
            key = "https://aniworld.to/anime/solo-leveling-3",
            title = "Solo Leveling"
        ))
        assertEquals(MetadataStatus.UNRESOLVED, third.status)
        assertEquals("target_collision", third.note)
        assertEquals(3, store.reports().count { it.record.note == "target_collision" })

        val withSourceImdb = resolver.resolve(query(imdb = "tt21209876").copy(
            key = "https://aniworld.to/anime/solo-leveling-4",
            title = "Solo Leveling"
        ))
        assertEquals(MetadataStatus.KEPT, withSourceImdb.status)
        assertEquals("target_collision", withSourceImdb.note)
        assertEquals("tt21209876", withSourceImdb.ids.imdb)
        assertNull(withSourceImdb.ids.tmdb)
        assertTrue(withSourceImdb.collisionIds?.tmdb == 127532)

        val otherSource = resolver.resolve(query(imdb = null).copy(
            key = "https://serienstream.to/serie/solo-leveling",
            title = "Solo Leveling",
            kind = Kind.SERIES,
            source = SourceId.SERIENSTREAM
        ))
        assertEquals(MetadataStatus.FILLED, otherSource.status)
        assertEquals(127532, otherSource.ids.tmdb)
    }

    @Test
    fun collisionFlagsConfirmedEntryAndCreatesReport() = runBlocking {
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", mal = 52299))))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val resolver = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store, now = { 1000L })
        val first = resolver.resolve(query())
        assertEquals(MetadataStatus.CONFIRMED, first.status)
        assertTrue(store.reports().isEmpty())

        val second = resolver.resolve(query().copy(key = "https://aniworld.to/anime/solo-leveling-2"))
        assertEquals(MetadataStatus.KEPT, second.status)
        assertEquals("target_collision", second.note)
        val firstAfter = store.get(first.key)
        assertEquals(MetadataStatus.KEPT, firstAfter?.status)
        assertEquals("target_collision", firstAfter?.note)
        assertEquals(2, store.reports().count { it.record.note == "target_collision" })
        assertTrue(store.reports().any { it.record.key == first.key })
        assertTrue(store.reports().any { it.record.key == second.key })
    }

    @Test
    fun collisionDoesNotOverwriteCuratedCorrection() = runBlocking {
        val curatedKey = "https://aniworld.to/anime/solo-leveling-curated"
        val corrections = MetadataCorrections.parse("""{"format":1,"titles":[{"key":"$curatedKey","ids":{"imdb":"tt21209876","mal":52299}}]}""")!!
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", mal = 52299))))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val resolver = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, corrections, store, now = { 1000L })
        val curated = resolver.resolve(query(imdb = null).copy(key = curatedKey))
        assertEquals(MetadataStatus.CURATED, curated.status)

        val other = resolver.resolve(query().copy(key = "https://aniworld.to/anime/solo-leveling-other", sourceImdb = null))
        assertEquals(MetadataStatus.UNRESOLVED, other.status)
        assertEquals("target_collision", other.note)
        val kept = store.get(curatedKey)
        assertEquals(MetadataStatus.CURATED, kept?.status)
        assertEquals(52299, kept?.ids?.mal)
        assertEquals("tt21209876", kept?.ids?.imdb)
    }

    @Test
    fun kitsuFallbackFillsMissingMalForMatchedAnime() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/kitsu.io/api/edge/anime?") ->
                    """{"data":[{"id":"999","attributes":{"canonicalTitle":"Solo Leveling","titles":{"en_jp":"Solo Leveling"},"startDate":"2024-01-07","subtype":"TV"}}]}"""
                url.contains("/kitsu.io/api/edge/anime/999/mappings") ->
                    """{"data":[{"attributes":{"externalSite":"myanimelist/anime","externalId":"52299"}},{"attributes":{"externalSite":"thetvdb/series","externalId":"12345"}}]}"""
                else -> error("unerwartet: $url")
            }
        }
        val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12)))
        val messages = ArrayList<String>()
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(
            FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen")),
            null, MetadataCorrections(), store, tmdb = tmdb, trace = { messages.add(it) }
        ).resolve(query(imdb = null))
        assertEquals(MetadataStatus.FILLED, result.status)
        assertEquals(MetadataOrigin.TMDB, result.origin)
        assertEquals(52299, result.ids.mal)
        assertEquals(12345, result.ids.tvdb)
        assertTrue(result.evidence.contains("kitsu_mal"))
        assertFalse(result.evidence.contains("kitsu_tvdb"))
        assertTrue(messages.any { it.contains("Kitsu-Fallback") })
    }

    @Test
    fun kitsuFallbackResolvesUnresolvedAnime() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/kitsu.io/api/edge/anime?") ->
                    """{"data":[{"id":"207","attributes":{"canonicalTitle":"Cardcaptor Sakura","titles":{"en_jp":"Cardcaptor Sakura"},"abbreviatedTitles":["Cardcaptors"],"startDate":"1998-04-07","subtype":"TV"}}]}"""
                url.contains("/kitsu.io/api/edge/anime/207/mappings") ->
                    """{"data":[{"attributes":{"externalSite":"myanimelist/anime","externalId":"232"}},{"attributes":{"externalSite":"thetvdb/series","externalId":"70668"}}]}"""
                else -> error("unerwartet: $url")
            }
        }
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = emptyList())
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val q = MetadataQuery(
            "https://aniworld.to/anime/cardcaptors", "Cardcaptors", 1998,
            Kind.ANIME, SourceId.ANIWORLD, null
        )
        val result = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store)
            .resolve(q)
        assertEquals(MetadataStatus.FILLED, result.status)
        assertEquals(MetadataOrigin.KITSU, result.origin)
        assertEquals("kitsu_mapping", result.note)
        assertEquals(232, result.ids.mal)
        assertEquals(70668, result.ids.tvdb)
        assertTrue(result.evidence.contains("kitsu_mal"))
        assertTrue(result.evidence.contains("kitsu_tvdb"))
        assertEquals(MetadataStatus.FILLED, store.reports().single().record.status)
    }

    @Test
    fun kitsuTvdbConflictDiscardsMapping() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/kitsu.io/api/edge/anime?") ->
                    """{"data":[{"id":"999","attributes":{"canonicalTitle":"Solo Leveling","titles":{"en_jp":"Solo Leveling"},"startDate":"2024-01-07","subtype":"TV"}}]}"""
                url.contains("/kitsu.io/api/edge/anime/999/mappings") ->
                    """{"data":[{"attributes":{"externalSite":"myanimelist/anime","externalId":"52299"}},{"attributes":{"externalSite":"thetvdb/series","externalId":"222"}}]}"""
                else -> error("unerwartet: $url")
            }
        }
        val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 111), episodeCount = 12)))
        val messages = ArrayList<String>()
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(
            FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen")),
            null, MetadataCorrections(), store, tmdb = tmdb, trace = { messages.add(it) }
        ).resolve(query(imdb = null))
        assertEquals(MetadataStatus.FILLED, result.status)
        assertEquals(MetadataOrigin.TMDB, result.origin)
        assertNull(result.ids.mal)
        assertEquals(111, result.ids.tvdb)
        assertFalse(result.evidence.contains("kitsu_mal"))
        assertFalse(result.evidence.contains("kitsu_tvdb"))
        assertTrue(messages.any { it.contains("TVDB-Konflikt") })
    }

    @Test
    fun kitsuAmbiguousOrMovieHitDoesNotFill() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            when {
                url.contains("/kitsu.io/api/edge/anime?") && url.contains("Cardcaptors") ->
                    """{"data":[{"id":"1","attributes":{"canonicalTitle":"Cardcaptors","startDate":"1998-01-01","subtype":"TV"}},{"id":"2","attributes":{"canonicalTitle":"Cardcaptors","startDate":"1998-01-01","subtype":"TV"}}]}"""
                url.contains("/kitsu.io/api/edge/anime?") && url.contains("Detektei") ->
                    """{"data":[{"id":"3","attributes":{"canonicalTitle":"Detektei Layton","startDate":"2018-04-03","subtype":"movie"}}]}"""
                url.contains("/mappings") -> error("Mapping darf nicht geladen werden: $url")
                else -> error("unerwartet: $url")
            }
        }
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = emptyList())
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val resolver = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store)
        val ambiguous = resolver.resolve(
            MetadataQuery(
                "https://aniworld.to/anime/cardcaptors", "Cardcaptors", 1998,
                Kind.ANIME, SourceId.ANIWORLD, null
            )
        )
        assertEquals(MetadataStatus.UNRESOLVED, ambiguous.status)
        assertNull(ambiguous.ids.mal)
        assertFalse(ambiguous.evidence.contains("kitsu_mal"))
        val movie = resolver.resolve(
            MetadataQuery(
                "https://aniworld.to/anime/detektei-layton", "Detektei Layton", 2018,
                Kind.ANIME, SourceId.ANIWORLD, null
            )
        )
        assertEquals(MetadataStatus.UNRESOLVED, movie.status)
        assertNull(movie.ids.mal)
    }

    @Test
    fun kitsuFallbackErrorDoesNotBreakResolution() = runBlocking {
        Net.apiTransport = { url, _, _ -> throw HttpError(500, url) }
        val tmdb = FakeProvider(MetadataOrigin.TMDB, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW,
            ExternalIds(imdb = "tt21209876", tmdb = 127532, tvdb = 12345), episodeCount = 12)))
        var file: String? = null
        val errors = mutableListOf<Throwable>()
        val result = MetadataResolver(
            FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen")),
            null, MetadataCorrections(), MetadataStore({ file }, { file = it }),
            tmdb = tmdb, onError = { errors += it }
        ).resolve(query(imdb = null))
        assertEquals(MetadataStatus.FILLED, result.status)
        assertEquals(12345, result.ids.tvdb)
        assertNull(result.ids.mal)
        assertEquals(1, errors.size)
    }

    @Test
    fun tmdbWithoutImdbGetsImdbFromTitleSearch() = runBlocking {
        val tmdb = FakeProvider(
            MetadataOrigin.TMDB,
            hits = listOf(
                MetadataCandidate(
                    "Die Prinzessin aus Glas", 2026, MediaType.MOVIE,
                    ExternalIds(tmdb = 1571895)
                )
            )
        )
        val imdb = FakeProvider(
            MetadataOrigin.IMDB,
            hits = listOf(
                MetadataCandidate(
                    "Die Prinzessin aus Glas", 2026, MediaType.MOVIE,
                    ExternalIds(imdb = "tt53801143")
                )
            )
        )
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val q = MetadataQuery(
            "https://filmo.to/movies/die-prinzessin-aus-glas", "Die Prinzessin aus Glas", 2026,
            Kind.MOVIE, SourceId.FILMO, null
        )
        val result = MetadataResolver(imdb, null, MetadataCorrections(), store, tmdb = tmdb)
            .resolve(q)
        assertEquals(MetadataStatus.FILLED, result.status)
        assertEquals(1571895, result.ids.tmdb)
        assertEquals("tt53801143", result.ids.imdb)
        assertNull(result.note)
        assertTrue(result.evidence.contains("imdb_title_lookup"))
        assertEquals("tt53801143", store.get(q.key)?.ids?.imdb)
    }

    @Test
    fun imdbTitleSearchRejectsWrongYear() = runBlocking {
        val tmdb = FakeProvider(
            MetadataOrigin.TMDB,
            hits = listOf(
                MetadataCandidate(
                    "Die Prinzessin aus Glas", 2026, MediaType.MOVIE,
                    ExternalIds(tmdb = 1571895)
                )
            )
        )
        val imdb = FakeProvider(
            MetadataOrigin.IMDB,
            hits = listOf(
                MetadataCandidate(
                    "Die Prinzessin aus Glas", 1990, MediaType.MOVIE,
                    ExternalIds(imdb = "tt0000001")
                )
            )
        )
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val q = MetadataQuery(
            "https://filmo.to/movies/die-prinzessin-aus-glas", "Die Prinzessin aus Glas", 2026,
            Kind.MOVIE, SourceId.FILMO, null
        )
        val result = MetadataResolver(imdb, null, MetadataCorrections(), store, tmdb = tmdb)
            .resolve(q)
        assertEquals(1571895, result.ids.tmdb)
        assertNull(result.ids.imdb)
        assertTrue(result.evidence.contains("imdb_title_missing"))
    }

    @Test
    fun cachedTmdbOnlyRecordIsDueForImdbFillOnce() {
        val record = TitleMetadata(
            "https://filmo.to/movies/die-prinzessin-aus-glas", "Die Prinzessin aus Glas", 2026,
            Kind.MOVIE, SourceId.FILMO, null, ExternalIds(tmdb = 1571895),
            MetadataStatus.FILLED, MetadataOrigin.TMDB, 1000L, null
        )
        assertTrue(MetadataPolicy.isDue(record, 2000L, false))
        val checked = record.copy(evidence = listOf("imdb_title_missing"))
        assertFalse(MetadataPolicy.isDue(checked, 2000L, false))
    }

    @Test
    fun freshRecordSkipsNetworkAndForceRepeats() = runBlocking {
        val mdb = FakeProvider(MetadataOrigin.MDBLIST, hits = listOf(MetadataCandidate("Solo Leveling", 2024, MediaType.SHOW, ExternalIds(imdb = "tt21209876", mal = 52299))))
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val resolver = MetadataResolver(FakeProvider(MetadataOrigin.IMDB), mdb, MetadataCorrections(), store, now = { 1000L })
        resolver.resolve(query())
        resolver.resolve(query())
        assertEquals(1, mdb.searches)
        resolver.resolve(query(), force = true)
        assertEquals(2, mdb.searches)
    }

    @Test
    fun tmdbAndMdbSearchStartTogether() = runBlocking {
        val tmdbStarted = CompletableDeferred<Unit>()
        val mdbStarted = CompletableDeferred<Unit>()
        val tmdb = object : MetadataProvider {
            override val origin = MetadataOrigin.TMDB
            override suspend fun search(
                title: String,
                year: Int?,
                kind: Kind?
            ): List<MetadataCandidate> {
                tmdbStarted.complete(Unit)
                if (withTimeoutOrNull(2_000L) { mdbStarted.await() } == null) {
                    error("MDBList nicht gleichzeitig gestartet")
                }
                return listOf(
                    MetadataCandidate(
                        "Solo Leveling", 2024, MediaType.SHOW,
                        ExternalIds(imdb = "tt21209876", tmdb = 127532)
                    )
                )
            }
        }
        val mdb = object : MetadataProvider {
            override val origin = MetadataOrigin.MDBLIST
            override suspend fun search(
                title: String,
                year: Int?,
                kind: Kind?
            ): List<MetadataCandidate> {
                mdbStarted.complete(Unit)
                if (withTimeoutOrNull(2_000L) { tmdbStarted.await() } == null) {
                    error("TMDB nicht gleichzeitig gestartet")
                }
                return listOf(
                    MetadataCandidate(
                        "Solo Leveling", 2024, MediaType.SHOW,
                        ExternalIds(imdb = "tt21209876", mal = 52299)
                    )
                )
            }
        }
        var file: String? = null
        val store = MetadataStore({ file }, { file = it })
        val result = MetadataResolver(
            FakeProvider(MetadataOrigin.IMDB, error = IllegalStateException("darf nicht laufen")),
            mdb, MetadataCorrections(), store, tmdb = tmdb
        ).resolve(query())
        assertEquals(MetadataStatus.CONFIRMED, result.status)
        assertEquals(52299, result.ids.mal)
        assertEquals(127532, result.ids.tmdb)
    }
}
