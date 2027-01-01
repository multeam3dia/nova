package de.nova.player

import de.nova.player.core.Net
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.metadata.ServiceSeason
import de.nova.player.metadata.SkipEpisodeMapStore
import de.nova.player.metadata.SkipEpisodeMapper
import de.nova.player.metadata.TmdbClient
import de.nova.player.metadata.fetchTvdbSeasons
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipEpisodeMapTest {

    @After
    fun tearDown() {
        Net.apiTransport = null
        TmdbClient.clearCache()
    }

    @Test
    fun mapsAbsoluteEpisodeToTmdbAndTvdbOrder() = runBlocking {
        val store = SkipEpisodeMapStore({ null }, {})
        val mapper = SkipEpisodeMapper(
            store = store,
            fetchTmdb = { listOf(ServiceSeason(1, 1225)) },
            fetchTvdb = { listOf(ServiceSeason(1, 28), ServiceSeason(2, 26), ServiceSeason(3, 27)) },
            now = { 1000L }
        )
        val mapped = mapper.map(46, tmdbId = 30983, tvdbId = 72454)
        assertEquals(ServiceEpisode(1, 46), mapped.tmdb)
        assertEquals(ServiceEpisode(2, 18), mapped.tvdb)
    }

    @Test
    fun tmdbAndTvdbCountsLoadInParallel() = runBlocking {
        val tvdbStarted = CompletableDeferred<Unit>()
        val mapper = SkipEpisodeMapper(
            store = SkipEpisodeMapStore({ null }, {}),
            fetchTmdb = {
                tvdbStarted.await()
                listOf(ServiceSeason(1, 10))
            },
            fetchTvdb = {
                tvdbStarted.complete(Unit)
                listOf(ServiceSeason(1, 4), ServiceSeason(2, 9))
            },
            now = { 1000L }
        )
        val mapped = withTimeout(5_000) {
            mapper.map(5, tmdbId = 7, tvdbId = 8)
        }
        assertEquals(ServiceEpisode(1, 5), mapped.tmdb)
        assertEquals(ServiceEpisode(2, 1), mapped.tvdb)
    }

    @Test
    fun mapAbsoluteHandlesSeasonBoundariesAndOverflow() {
        val seasons = listOf(ServiceSeason(1, 28), ServiceSeason(2, 26))
        assertEquals(ServiceEpisode(1, 28), SkipEpisodeMapper.mapAbsolute(28, seasons))
        assertEquals(ServiceEpisode(2, 1), SkipEpisodeMapper.mapAbsolute(29, seasons))
        assertEquals(ServiceEpisode(2, 26), SkipEpisodeMapper.mapAbsolute(54, seasons))
        assertNull(SkipEpisodeMapper.mapAbsolute(55, seasons))
        assertNull(SkipEpisodeMapper.mapAbsolute(1, emptyList()))
    }

    @Test
    fun seasonsAreCachedAndStored() = runBlocking {
        var file: String? = null
        val store = SkipEpisodeMapStore({ file }, { file = it })
        var tmdbCalls = 0
        var tvdbCalls = 0
        val mapper = SkipEpisodeMapper(
            store = store,
            fetchTmdb = { tmdbCalls++; listOf(ServiceSeason(1, 10)) },
            fetchTvdb = { tvdbCalls++; listOf(ServiceSeason(1, 4), ServiceSeason(2, 9)) },
            now = { 1000L }
        )
        val first = mapper.map(5, tmdbId = 7, tvdbId = 8)
        assertEquals(ServiceEpisode(2, 1), first.tvdb)
        val second = mapper.map(6, tmdbId = 7, tvdbId = 8)
        assertEquals(ServiceEpisode(2, 2), second.tvdb)
        assertEquals(1, tmdbCalls)
        assertEquals(1, tvdbCalls)
        assertTrue(file!!.contains("\"key\":\"tmdb:7\""))
        assertTrue(file!!.contains("\"key\":\"tvdb:8\""))
        assertEquals(2, store.get("tvdb:8")?.seasons?.size)
    }

    @Test
    fun expiredCountsAreRefreshedAndStaleCountsSurviveAnError() = runBlocking {
        var file: String? = null
        val store = SkipEpisodeMapStore({ file }, { file = it })
        var time = 0L
        var fail = false
        var calls = 0
        val mapper = SkipEpisodeMapper(
            store = store,
            fetchTmdb = {
                calls++
                if (fail) error("offline")
                listOf(ServiceSeason(1, 3))
            },
            fetchTvdb = { emptyList() },
            now = { time }
        )
        mapper.map(1, tmdbId = 5, tvdbId = null)
        time = SkipEpisodeMapper.TTL_MS + 1
        fail = true
        val mapped = mapper.map(2, tmdbId = 5, tvdbId = null)
        assertEquals(ServiceEpisode(1, 2), mapped.tmdb)
        assertEquals(2, calls)
    }

    @Test
    fun fetchTvdbSeasonsCountsAiredOrderPagesWithoutSpecials() = runBlocking {
        val pages = mutableListOf<Int>()
        Net.apiTransport = { url, _, _ ->
            val page = url.substringAfter("page=").toInt()
            pages.add(page)
            if (page == 1) {
                """{"links":{"last":2},"data":[
                    {"airedSeason":0,"airedEpisodeNumber":1},
                    {"airedSeason":1,"airedEpisodeNumber":1},
                    {"airedSeason":1,"airedEpisodeNumber":2}
                ]}"""
            } else {
                """{"links":{"last":2},"data":[
                    {"airedSeason":2,"airedEpisodeNumber":1},
                    {"airedSeason":1,"airedEpisodeNumber":2},
                    {"airedSeason":2,"airedEpisodeNumber":2}
                ]}"""
            }
        }
        val seasons = fetchTvdbSeasons(72454)
        assertEquals(listOf(ServiceSeason(1, 2), ServiceSeason(2, 2)), seasons)
        assertEquals(setOf(1, 2), pages.toSet())
    }

    @Test
    fun tvdbPageFailureFailsInsteadOfSavingPartialCounts() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            if (url.endsWith("page=1")) {
                """{"links":{"last":2},"data":[{"airedSeason":1,"airedEpisodeNumber":1}]}"""
            } else error("offline")
        }
        assertTrue(runCatching { fetchTvdbSeasons(72454) }.isFailure)
        var file: String? = null
        val errors = ArrayList<Throwable>()
        val mapper = SkipEpisodeMapper(
            store = SkipEpisodeMapStore({ file }, { file = it }),
            fetchTmdb = { emptyList() },
            fetchTvdb = { fetchTvdbSeasons(it) },
            onError = { errors.add(it) }
        )
        val mapped = mapper.map(2, tmdbId = null, tvdbId = 72454)
        assertNull(mapped.tvdb)
        assertNull(file)
        assertEquals(1, errors.size)
    }

    @Test
    fun storeFileWorkRunsOffTheCallingThread() = runBlocking {
        val caller = Thread.currentThread()
        val storeThreads = ArrayList<Thread>()
        var file: String? = null
        val store = SkipEpisodeMapStore(
            read = {
                storeThreads.add(Thread.currentThread())
                file
            },
            write = {
                storeThreads.add(Thread.currentThread())
                file = it
            }
        )
        val mapper = SkipEpisodeMapper(
            store = store,
            fetchTmdb = { listOf(ServiceSeason(1, 10)) },
            fetchTvdb = { emptyList() },
            now = { 1000L }
        )
        mapper.map(3, tmdbId = 7, tvdbId = null)
        assertEquals(2, storeThreads.size)
        assertTrue(storeThreads.none { it === caller })
    }

    @Test
    fun tmdbClientReadsSeasonCountsAndIgnoresSpecials() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.contains("/3/tv/424242?"))
            """{"seasons":[
                {"season_number":0,"episode_count":35},
                {"season_number":2,"episode_count":27},
                {"season_number":1,"episode_count":1225}
            ]}"""
        }
        val seasons = TmdbClient("0123456789abcdef0123456789abcdef").seasonCounts(424242)
        assertEquals(listOf(ServiceSeason(1, 1225), ServiceSeason(2, 27)), seasons)
    }
}
