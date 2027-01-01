package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.data.LibraryStore
import de.nova.player.data.Settings
import de.nova.player.metadata.TmdbClient
import de.nova.player.source.HdFilmePeople
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class HdFilmeWiringTest {
    @Before fun setUp() { HdFilmePeople.clear(); TmdbClient.clearCache(); Net.apiTransport = null }
    @After fun tearDown() { HdFilmePeople.clear(); TmdbClient.clearCache(); Net.apiTransport = null }

    @Test fun installWithoutMetadataReturnsNoPeople() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw AssertionError("TMDB must not be called") }
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = false, tmdbToken = "settings-token")),
            embeddedToken = "embedded-token"
        )
        assertTrue(HdFilmePeople.search("Al Pacino").isEmpty())
        // Skip services may need metadata IDs, but not a TMDB people search.
        HdFilmePeople.install(
            flowOf(
                Settings(
                    externalMetadataEnabled = false,
                    skipServicesEnabled = true,
                    tmdbToken = "settings-token"
                )
            ),
            embeddedToken = "embedded-token"
        )
        assertTrue(HdFilmePeople.search("Al Pacino").isEmpty())
    }

    @Test fun installUsesSettingsTokenAndEmbeddedTokenAsFallback() = runBlocking {
        var auth: String? = null
        Net.apiTransport = { url, headers, _ ->
            assertTrue(url.contains("https://api.themoviedb.org/3/search/person"))
            assertTrue(url.contains("query=Al+Pacino") || url.contains("query=Al%20Pacino"))
            auth = headers["Authorization"]
            """{"results":[{"id":1158,"name":"Al Pacino","known_for_department":"Acting"}]}"""
        }
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = true, tmdbToken = "settings-token")),
            embeddedToken = "embedded-token"
        )
        val hit = HdFilmePeople.search("Al Pacino").single()
        assertEquals("https://hdfilme.to/actors/al-pacino-1158", hit.url)
        assertEquals("Bearer settings-token", auth)

        TmdbClient.clearCache()
        auth = null
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = true, tmdbToken = "")),
            embeddedToken = "embedded-token"
        )
        assertEquals(1, HdFilmePeople.search("Al Pacino").size)
        assertEquals("Bearer embedded-token", auth)
    }

    @Test fun installTurnsLookupErrorsIntoEmptyPeople() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw IOException("offline") }
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = true, tmdbToken = "settings-token")),
            embeddedToken = "embedded-token"
        )
        assertTrue(HdFilmePeople.search("Al Pacino").isEmpty())
    }

    @Test fun installKeepsCancellation() = runBlocking {
        Net.apiTransport = { _, _, _ -> throw CancellationException("stop") }
        HdFilmePeople.install(
            flowOf(Settings(externalMetadataEnabled = true, tmdbToken = "settings-token")),
            embeddedToken = "embedded-token"
        )
        val error = runCatching { HdFilmePeople.search("Al Pacino") }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }

    @Test fun libraryKnowsHdFilmeSource() {
        assertEquals(SourceId.HD_FILME, LibraryStore.sourceOf("HD_FILME"))
        assertEquals(Kind.MOVIE, Kind.valueOf("MOVIE"))
    }
}
