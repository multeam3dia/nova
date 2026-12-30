package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.metadata.AnimeEpisodeMapStore
import de.nova.player.metadata.AnimeEpisodeMapper
import de.nova.player.metadata.AnimeEpisodeRecord
import de.nova.player.metadata.AnimeSeasonMap
import de.nova.player.metadata.MalRelationRule
import de.nova.player.metadata.fetchMalRelationRules
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AnimeEpisodeMapTest {

    @Before
    fun setUp() {
        Net.apiTransport = null
    }

    @After
    fun tearDown() {
        Net.apiTransport = null
    }

    private fun details(source: SourceId, seasons: List<Season>) = Details(
        title = "Test",
        url = "title",
        source = source,
        kind = if (source == SourceId.SERIENSTREAM) Kind.SERIES else Kind.ANIME,
        seasons = seasons
    )

    private fun episodes(season: Int, count: Int) =
        (1..count).map { Episode("E$it", "url/s$season/e$it", it, season) }

    @Test
    fun sumsEarlierSeasonsToAbsoluteMalEpisode() = runBlocking {
        var file: String? = null
        val store = AnimeEpisodeMapStore({ file }, { file = it })
        val seasons = listOf(Season("Staffel 1", "s1", 1), Season("Staffel 2", "s2", 2))
        var episodeLoads = 0
        val mapper = AnimeEpisodeMapper(
            store = store,
            loadDetails = { _, _ -> details(SourceId.ANIWORLD, seasons) },
            loadEpisodes = { _, url ->
                episodeLoads++
                if (url == "s1") episodes(1, 29) else episodes(2, 27)
            },
            loadRules = { emptyList() },
            now = { 1000L }
        )
        val mapped = mapper.map("https://aniworld.to/anime/test", SourceId.ANIWORLD, 235, 2, 3)
        assertNotNull(mapped)
        assertEquals(235, mapped!!.malId)
        assertEquals(32, mapped.episode)
        assertEquals(32, mapped.absoluteEpisode)
        assertFalse(mapped.ruleApplied)
        // Only the previous season had to be loaded for this offset.
        assertEquals(1, episodeLoads)

        // A second call uses the saved map and loads no episode list again.
        episodeLoads = 0
        val again = mapper.map("https://aniworld.to/anime/test", SourceId.ANIWORLD, 235, 2, 5)
        assertEquals(34, again?.episode)
        assertEquals(0, episodeLoads)
        val saved = store.get("https://aniworld.to/anime/test")
        assertEquals(1, saved?.seasons?.first { it.season == 1 }?.start)
        assertEquals(30, saved?.seasons?.first { it.season == 2 }?.start)
    }

    @Test
    fun absoluteEpisodeWorksWithoutMalId() = runBlocking {
        val seasons = listOf(Season("Staffel 1", "s1", 1), Season("Staffel 2", "s2", 2))
        val traces = ArrayList<String>()
        val mapper = AnimeEpisodeMapper(
            store = AnimeEpisodeMapStore({ null }, {}),
            loadDetails = { _, _ -> details(SourceId.ANIWORLD, seasons) },
            loadEpisodes = { _, url -> if (url == "s1") episodes(1, 29) else episodes(2, 27) },
            loadRules = { emptyList() },
            trace = { traces.add(it) }
        )
        assertEquals(46, mapper.absoluteEpisode("https://aniworld.to/anime/test", SourceId.ANIWORLD, 2, 17))
        assertTrue(traces.any { it.contains("absolut=46") && it.contains("Staffeln=[1:29]") && it.contains("MAL=fehlt") })
        assertNull(mapper.absoluteEpisode("https://aniworld.to/anime/test", SourceId.ANIWORLD, 2, 0))
        assertNull(mapper.map("https://aniworld.to/anime/test", SourceId.ANIWORLD, null, 2, 17))
    }

    @Test
    fun mappingTraceShowsSeasonCountsAndRelationRule() = runBlocking {
        val seasons = listOf(Season("Staffel 1", "s1", 1), Season("Staffel 2", "s2", 2))
        val traces = ArrayList<String>()
        val mapper = AnimeEpisodeMapper(
            store = AnimeEpisodeMapStore({ null }, {}),
            loadDetails = { _, _ -> details(SourceId.SERIENSTREAM, seasons) },
            loadEpisodes = { _, url -> if (url == "s1") episodes(1, 25) else episodes(2, 12) },
            loadRules = { listOf(MalRelationRule(26, 37, 25777, 1, 12)) },
            trace = { traces.add(it) }
        )
        val mapped = mapper.map("https://serienstream.to/serie/x", SourceId.SERIENSTREAM, 16498, 2, 1)
        assertEquals(25777, mapped?.malId)
        assertTrue(traces.any {
            it.contains("Quelle=SERIENSTREAM") && it.contains("S2/E1, absolut=26") &&
                it.contains("Staffeln=[1:25,2:0]") && it.contains("Regel=ja") &&
                it.contains("Ziel=MAL 25777 Folge 1")
        })
    }

    @Test
    fun relationRulesMapSeasonToOwnMalEntry() = runBlocking {
        val store = AnimeEpisodeMapStore({ null }, {})
        val seasons = listOf(Season("Staffel 1", "s1", 1), Season("Staffel 2", "s2", 2))
        val rules = listOf(
            MalRelationRule(26, 37, 25777, 1, 12),
            MalRelationRule(38, 49, 35760, 1, 12)
        )
        val mapper = AnimeEpisodeMapper(
            store = store,
            loadDetails = { _, _ -> details(SourceId.ANIWORLD, seasons) },
            loadEpisodes = { _, url -> if (url == "s1") episodes(1, 25) else episodes(2, 12) },
            loadRules = { rules }
        )
        val first = mapper.map("https://aniworld.to/anime/aot", SourceId.ANIWORLD, 16498, 2, 1)
        assertEquals(25777, first?.malId)
        assertEquals(1, first?.episode)
        assertEquals(26, first?.absoluteEpisode)
        assertTrue(first?.ruleApplied == true)

        val lastOfEntry = mapper.map("https://aniworld.to/anime/aot", SourceId.ANIWORLD, 16498, 2, 12)
        assertEquals(25777, lastOfEntry?.malId)
        assertEquals(12, lastOfEntry?.episode)

        val nextEntry = mapper.map("https://aniworld.to/anime/aot", SourceId.ANIWORLD, 16498, 2, 13)
        assertEquals(35760, nextEntry?.malId)
        assertEquals(1, nextEntry?.episode)
        assertEquals(38, nextEntry?.absoluteEpisode)
    }

    @Test
    fun serienstreamAnimeUsesSameSeasonMapping() = runBlocking {
        val seasons = listOf(Season("Staffel 1", "ss1", 1), Season("Staffel 2", "ss2", 2))
        val mapper = AnimeEpisodeMapper(
            store = AnimeEpisodeMapStore({ null }, {}),
            loadDetails = { source, _ ->
                assertEquals(SourceId.SERIENSTREAM, source)
                details(SourceId.SERIENSTREAM, seasons)
            },
            loadEpisodes = { source, url ->
                assertEquals(SourceId.SERIENSTREAM, source)
                if (url == "ss1") episodes(1, 10) else episodes(2, 10)
            },
            loadRules = { emptyList() }
        )
        val mapped = mapper.map("https://serienstream.to/serie/x", SourceId.SERIENSTREAM, 999, 2, 1)
        assertEquals(999, mapped?.malId)
        assertEquals(11, mapped?.episode)
    }

    @Test
    fun missingPreviousSeasonOrFilmReturnsNull() = runBlocking {
        val seasons = listOf(Season("Staffel 1", "s1", 1), Season("Staffel 2", "s2", 2))
        val mapper = AnimeEpisodeMapper(
            store = AnimeEpisodeMapStore({ null }, {}),
            loadDetails = { _, _ -> details(SourceId.ANIWORLD, seasons) },
            loadEpisodes = { _, url -> if (url == "s1") null else episodes(2, 12) },
            loadRules = { emptyList() }
        )
        val key = "https://aniworld.to/anime/x"
        assertNull(mapper.map(key, SourceId.ANIWORLD, 1, 2, 1))
        assertNull(mapper.map(key, SourceId.ANIWORLD, 1, 0, 1))
        assertNull(mapper.map(key, SourceId.ANIWORLD, null, 2, 1))
    }

    @Test
    fun savesFinishedSeasonsBeforeMissingSeasonStopsMapping() = runBlocking {
        var file: String? = null
        val store = AnimeEpisodeMapStore({ file }, { file = it })
        val seasons = listOf(
            Season("Staffel 1", "s1", 1),
            Season("Staffel 2", "s2", 2),
            Season("Staffel 3", "s3", 3)
        )
        var failSeason2 = true
        var loads = ArrayList<String>()
        val mapper = AnimeEpisodeMapper(
            store = store,
            loadDetails = { _, _ -> details(SourceId.ANIWORLD, seasons) },
            loadEpisodes = { _, url ->
                loads.add(url)
                when {
                    url == "s1" -> episodes(1, 10)
                    url == "s2" && failSeason2 -> null
                    url == "s2" -> episodes(2, 10)
                    else -> episodes(3, 10)
                }
            },
            loadRules = { emptyList() },
            now = { 1000L }
        )
        val key = "https://aniworld.to/anime/x"
        assertNull(mapper.map(key, SourceId.ANIWORLD, 5, 3, 1))
        assertEquals(10, store.get(key)?.seasons?.firstOrNull { it.season == 1 }?.count ?: 0)

        // The next attempt only loads the missing season and then succeeds.
        failSeason2 = false
        loads = ArrayList()
        val mapped = mapper.map(key, SourceId.ANIWORLD, 5, 3, 2)
        assertEquals(22, mapped?.episode)
        assertFalse(loads.contains("s1"))
        assertTrue(loads.contains("s2"))
    }

    @Test
    fun ruleErrorFallsBackToMainMalEntry() = runBlocking {
        val seasons = listOf(Season("Staffel 1", "s1", 1))
        var errors = 0
        val mapper = AnimeEpisodeMapper(
            store = AnimeEpisodeMapStore({ null }, {}),
            loadDetails = { _, _ -> details(SourceId.ANIWORLD, seasons) },
            loadEpisodes = { _, _ -> episodes(1, 12) },
            loadRules = { error("offline") },
            onError = { errors++ }
        )
        val mapped = mapper.map("https://aniworld.to/anime/x", SourceId.ANIWORLD, 235, 1, 4)
        assertEquals(235, mapped?.malId)
        assertEquals(4, mapped?.episode)
        assertFalse(mapped?.ruleApplied == true)
        assertEquals(1, errors)
    }

    @Test
    fun storeFileWorkRunsOffTheCallingThread() = runBlocking {
        val caller = Thread.currentThread()
        val storeThreads = ArrayList<Thread>()
        var file: String? = null
        val store = AnimeEpisodeMapStore(
            read = {
                storeThreads.add(Thread.currentThread())
                file
            },
            write = {
                storeThreads.add(Thread.currentThread())
                file = it
            }
        )
        val seasons = listOf(Season("Staffel 1", "s1", 1))
        val mapper = AnimeEpisodeMapper(
            store = store,
            loadDetails = { _, _ -> details(SourceId.ANIWORLD, seasons) },
            loadEpisodes = { _, _ -> episodes(1, 12) },
            loadRules = { emptyList() },
            now = { 1000L }
        )
        assertNotNull(mapper.map("https://aniworld.to/anime/test", SourceId.ANIWORLD, 235, 1, 3))
        assertTrue(storeThreads.size >= 2)
        assertTrue(storeThreads.none { it === caller })
    }

    @Test
    fun rulesParserReadsAniSkipRulesAndNotFound() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.endsWith("/relation-rules/16498"))
            """{"statusCode":200,"found":true,"rules":[{"from":{"start":26,"end":37},"to":{"malId":25777,"start":1,"end":12}}]}"""
        }
        val rules = fetchMalRelationRules(16498)
        assertEquals(listOf(MalRelationRule(26, 37, 25777, 1, 12)), rules)
    }

    @Test
    fun oldCachedRulesWithoutVersionAreFetchedAgain() = runBlocking {
        val store = AnimeEpisodeMapStore({ null }, {})
        val key = "https://aniworld.to/anime/black-clover"
        val seasons = listOf(Season("Staffel 1", "s1", 1), Season("Staffel 2", "s2", 2))
        store.put(
            AnimeEpisodeRecord(
                titleUrl = key, source = SourceId.ANIWORLD, malId = 34572,
                seasons = listOf(
                    AnimeSeasonMap(1, "s1", 170, 1, 1000L),
                    AnimeSeasonMap(2, "s2", 12, 171, 1000L)
                ),
                rules = emptyList(), rulesAt = 1000L, rulesVersion = 0
            )
        )
        var ruleLoads = 0
        val mapper = AnimeEpisodeMapper(
            store = store,
            loadDetails = { _, _ -> details(SourceId.ANIWORLD, seasons) },
            loadEpisodes = { _, url -> if (url == "s1") episodes(1, 170) else episodes(2, 13) },
            loadRules = {
                ruleLoads++
                listOf(MalRelationRule(171, Int.MAX_VALUE, 61967, 1, Int.MAX_VALUE))
            },
            now = { 2000L }
        )
        val mapped = mapper.map(key, SourceId.ANIWORLD, 34572, 2, 1)
        assertEquals(61967, mapped?.malId)
        assertEquals(1, mapped?.episode)
        assertEquals(1, ruleLoads)
        assertEquals(1, store.get(key)?.rulesVersion)
        val again = mapper.map(key, SourceId.ANIWORLD, 34572, 2, 2)
        assertEquals(61967, again?.malId)
        assertEquals(2, again?.episode)
        assertEquals(1, ruleLoads)
    }

    @Test
    fun openEndedRuleMapsLaterSeasonToOwnEntry() = runBlocking {
        Net.apiTransport = { url, _, _ ->
            assertTrue(url.endsWith("/relation-rules/34572"))
            """{"statusCode":200,"found":true,"rules":[{"from":{"start":171},"to":{"malId":61967,"start":1}}]}"""
        }
        val rules = fetchMalRelationRules(34572)
        assertEquals(listOf(MalRelationRule(171, Int.MAX_VALUE, 61967, 1, Int.MAX_VALUE)), rules)
        val seasons = listOf(Season("Staffel 1", "s1", 1), Season("Staffel 2", "s2", 2))
        val mapper = AnimeEpisodeMapper(
            store = AnimeEpisodeMapStore({ null }, {}),
            loadDetails = { _, _ -> details(SourceId.ANIWORLD, seasons) },
            loadEpisodes = { _, url -> if (url == "s1") episodes(1, 170) else episodes(2, 12) },
            loadRules = { rules }
        )
        val first = mapper.map("https://aniworld.to/anime/black-clover", SourceId.ANIWORLD, 34572, 2, 1)
        assertEquals(61967, first?.malId)
        assertEquals(1, first?.episode)
        assertEquals(171, first?.absoluteEpisode)
        assertTrue(first?.ruleApplied == true)
        val second = mapper.map("https://aniworld.to/anime/black-clover", SourceId.ANIWORLD, 34572, 2, 2)
        assertEquals(61967, second?.malId)
        assertEquals(2, second?.episode)
    }
}
