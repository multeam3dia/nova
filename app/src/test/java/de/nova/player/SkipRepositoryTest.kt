package de.nova.player

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.skip.SkipProvider
import de.nova.player.skip.SkipQuery
import de.nova.player.skip.SkipRepository
import de.nova.player.skip.SkipStamp
import de.nova.player.skip.SkipStore
import de.nova.player.skip.SkipType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeSkipProvider(
    override val name: String,
    override val supportedKinds: Set<Kind>,
    var result: List<SkipStamp> = emptyList(),
    var error: Throwable? = null
) : SkipProvider {
    var calls = 0
    override suspend fun fetch(query: SkipQuery): List<SkipStamp> {
        calls++
        error?.let { throw it }
        return result
    }
}

class SkipRepositoryTest {

    @Test
    fun firstNonEmptyWinsAndTypeFilterSkipsUnsupported() = runBlocking {
        val ani = FakeSkipProvider("AniSkip", setOf(Kind.ANIME), listOf(SkipStamp(SkipType.OPENING, 0, 1000)))
        val intro = FakeSkipProvider("IntroDB", setOf(Kind.SERIES), listOf(SkipStamp(SkipType.INTRO, 0, 2000)))
        val repo = SkipRepository(listOf(ani, intro), SkipStore({ null }, {}))
        val result = repo.load(SkipQuery("key", "X", null, Kind.SERIES, 1, 1, 1, 1000, "tt1", null, null))
        assertEquals(listOf(SkipStamp(SkipType.INTRO, 0, 2000)), result.stamps)
        assertEquals("IntroDB", result.source)
        assertEquals(0, ani.calls)
    }

    @Test
    fun providerErrorContinuesAndEmptyErrorIsNotCached() = runBlocking {
        val bad = FakeSkipProvider("AniSkip", setOf(Kind.ANIME), error = HttpError(500, "x"))
        val good = FakeSkipProvider("IntroDB", setOf(Kind.ANIME), listOf(SkipStamp(SkipType.INTRO, 0, 1000)))
        var file: String? = null
        val repo = SkipRepository(listOf(bad, good), SkipStore({ file }, { file = it }))
        val query = SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1000, "tt1", null, null)
        val firstResult = repo.load(query)
        assertEquals("IntroDB", firstResult.source)
        assertEquals(2, firstResult.attempts.size)
        assertEquals("AniSkip", firstResult.attempts[0].provider)
        assertTrue(firstResult.attempts[0].error?.contains("HttpError") == true)
        assertEquals("IntroDB", firstResult.attempts[1].provider)
        assertEquals(1, firstResult.attempts[1].count)
        val emptyBad = FakeSkipProvider("AniSkip", setOf(Kind.ANIME), error = HttpError(500, "x"))
        val empty = SkipRepository(listOf(emptyBad), SkipStore({ file }, { file = it }))
        assertTrue(empty.load(query.copy(episode = 2)).stamps.isEmpty())
        assertEquals(1, emptyBad.calls)
        empty.load(query.copy(episode = 2))
        assertEquals(2, emptyBad.calls)
    }

    @Test
    fun cacheHitAvoidsNetwork() = runBlocking {
        var file: String? = null
        val store = SkipStore({ file }, { file = it })
        store.put(
            SkipStore.key(SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1000, null, null, 52299)),
            listOf(SkipStamp(SkipType.INTRO, 0, 1000)),
            1000,
            "TheIntroDB"
        )
        val provider = FakeSkipProvider("AniSkip", setOf(Kind.ANIME), listOf(SkipStamp(SkipType.OPENING, 0, 2000)))
        val repo = SkipRepository(listOf(provider), store, now = { 2000 })
        val result = repo.load(SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1000, null, null, 52299))
        assertTrue(result.cached)
        assertEquals("TheIntroDB", result.source)
        assertEquals(0, provider.calls)
        // Another resolved MAL episode must not reuse the cached stamps.
        repo.load(SkipQuery("key", "X", null, Kind.ANIME, 1, 1, 1, 1000, null, null, 52299, 2))
        assertEquals(1, provider.calls)
        // Another mapped service episode must not reuse the cached stamps either.
        repo.load(
            SkipQuery(
                "key", "X", null, Kind.ANIME, 1, 1, 1, 1000, null, null, 52299,
                tmdbSeason = 1, tmdbEpisode = 2
            )
        )
        assertEquals(2, provider.calls)
    }
}
