package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.metadata.ExternalIds
import de.nova.player.metadata.ImdbSuggestionClient
import de.nova.player.metadata.MdbListAuth
import de.nova.player.metadata.MetadataCorrections
import de.nova.player.metadata.MetadataOrigin
import de.nova.player.metadata.MetadataProvider
import de.nova.player.metadata.MetadataResolver
import de.nova.player.metadata.MetadataService
import de.nova.player.metadata.MetadataStatus
import de.nova.player.metadata.MetadataStore
import de.nova.player.metadata.TitleMetadata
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
import org.junit.Test

class MetadataServiceTest {

    @After
    fun tearDown() {
        Net.transport = null
        Net.apiTransport = null
    }

    @Test
    fun ensureRunsOncePerTitleAtATime() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = MetadataStore({ null }, {})
        val service = MetadataService(scope, store, { MetadataCorrections() },
            { _, _ -> loads++; gate.await(); null }, { "" }, { null }, { _, _, _ -> error("nicht erreicht") })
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
            { _, _ -> error("Details darf nicht laden") }, { "" }, { MdbListAuth.ApiKey("key") },
            { _, _, _ -> called++; error("nicht erreicht") }, now = { 2000L })
        assertEquals(rec, service.resolve(Kind.ANIME, rec.key, "X"))
        assertEquals(0, called)
    }

    @Test
    fun tmdbOnlyResolvesWithoutMdb() = runBlocking {
        Net.transport = { """{"d":[]}""" }
        Net.apiTransport = { _, _, _ -> """{"results":[]}""" }
        val store = MetadataStore({ null }, {})
        var gotTmdb: MetadataProvider? = null
        var gotMdb: MetadataProvider? = null
        val service = MetadataService(CoroutineScope(SupervisorJob()), store, { MetadataCorrections() },
            { _, _ -> null }, { "tmdb-token" }, { null },
            { tmdb, mdb, corrections ->
                gotTmdb = tmdb; gotMdb = mdb
                MetadataResolver(ImdbSuggestionClient(), mdb, corrections, store, tmdb = tmdb)
            }, now = { 1000L })
        service.resolve(Kind.ANIME, "https://aniworld.to/anime/x", "X")
        assertNotNull(gotTmdb)
        assertNull(gotMdb)
    }
}
