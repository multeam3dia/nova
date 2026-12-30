package de.nova.player

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import de.nova.player.data.ContentCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentCacheTest {

    private var file: String? = null
    private var clock = ContentCache.TRAILER_SINCE_MS + 1_000_000L

    private fun cache() = ContentCache(
        read = { file },
        write = { file = it },
        now = { clock }
    )

    private fun details(title: String) = Details(
        title = title,
        url = "https://example.test/title",
        source = SourceId.ANIWORLD,
        kind = Kind.ANIME
    )

    private fun episode(n: Int) = Episode("Folge $n", "ep$n", n, 1)

    @Test
    fun detailsStayForSixHours() {
        val cache = cache()
        cache.putDetails("u", details("Titel"))
        assertEquals("Titel", cache.details("u")?.title)
        clock += ContentCache.TTL_MS
        assertNotNull(cache.details("u"))
        clock += 1
        assertNull(cache.details("u"))
    }

    @Test
    fun oldDetailsAreStillThereForChecks() {
        val cache = cache()
        cache.putDetails("u", details("Titel"))
        clock += ContentCache.TTL_MS * 10
        assertNull(cache.details("u"))
        assertEquals("Titel", cache.savedDetails("u")?.title)
    }

    @Test
    fun episodesStayForSixHours() {
        val cache = cache()
        val list = listOf(episode(1), episode(2))
        cache.putEpisodes("s1", list)
        assertEquals(list, cache.episodes("s1"))
        clock += ContentCache.TTL_MS + 1
        assertNull(cache.episodes("s1"))
        assertEquals(list, cache.savedEpisodes("s1"))
    }

    @Test
    fun newCacheReadsTheStoredFile() {
        cache().putDetails("u", details("Titel"))
        cache().putEpisodes("s1", listOf(episode(1)))
        assertNotNull(file)
        val again = cache()
        assertEquals("Titel", again.details("u")?.title)
        assertEquals(1, again.episodes("s1")?.size)
    }

    @Test
    fun brokenFileGivesAnEmptyCache() {
        file = "{ kaputt"
        val cache = cache()
        assertNull(cache.details("u"))
        cache.putDetails("u", details("Titel"))
        assertEquals("Titel", cache.details("u")?.title)
    }

    @Test
    fun shortAnimeMetaDescriptionLoadsFreshAgain() {
        file = """{"details":{"u":{"details":{"title":"T","url":"u","source":"ANIWORLD","kind":"ANIME","description":"Schaue T an. Alle Episoden online im Stream. Kurz..."},"savedAt":1000}}}"""
        val cache = cache()
        assertNull(cache.details("u"))
        assertEquals("T", cache.savedDetails("u")?.title)
    }

    @Test
    fun oldDetailsWithoutTrailerLoadFreshAgain() {
        file = """{"details":{"u":{"details":{"title":"T","url":"u","source":"ANIWORLD","kind":"ANIME"},"savedAt":${ContentCache.TRAILER_SINCE_MS - 1000}}}}"""
        val cache = cache()
        assertNull(cache.details("u"))
        // The old entry stays for offline use until the fresh one replaces it.
        assertEquals("T", cache.savedDetails("u")?.title)
    }

    @Test
    fun detailsWithoutTrailerAfterTheUpdateStay() {
        file = """{"details":{"u":{"details":{"title":"T","url":"u","source":"ANIWORLD","kind":"ANIME"},"savedAt":${ContentCache.TRAILER_SINCE_MS}}}}"""
        assertEquals("T", cache().details("u")?.title)
    }

    @Test
    fun oldDetailsWithTrailerStay() {
        file = """{"details":{"u":{"details":{"title":"T","url":"u","source":"ANIWORLD","kind":"ANIME","trailerUrl":"https://youtu.be/abcdef"},"savedAt":${ContentCache.TRAILER_SINCE_MS - 1000}}}}"""
        assertEquals("https://youtu.be/abcdef", cache().details("u")?.trailerUrl)
    }

    @Test
    fun oldDetailsWithoutImdbStillLoad() {
        file = """{"details":{"u":{"details":{"title":"T","url":"u","source":"ANIWORLD","kind":"ANIME"},"savedAt":1000}}}"""
        assertNull(cache().savedDetails("u")?.imdbId)
    }

    @Test
    fun pinnedTitleSurvivesTtlAndUnpinRemovesItsPages() {
        val cache = cache()
        cache.putDetails("u", details("Titel").copy(seasons = listOf(Season("Staffel 1", "s1", 1))))
        cache.putEpisodes("s1", listOf(episode(1)))
        cache.setPinnedTitles(mapOf("u" to listOf("s1")))
        clock += ContentCache.TTL_MS * 10
        // Online the pages load fresh again, offline the saved pages stay.
        assertNull(cache.details("u"))
        assertNull(cache.episodes("s1"))
        assertEquals("Titel", cache.savedDetails("u")?.title)
        assertEquals(1, cache.savedEpisodes("s1")?.size)
        val again = cache()
        assertEquals("Titel", again.savedDetails("u")?.title)
        again.setPinnedTitles(emptyMap())
        assertNull(again.savedDetails("u"))
        assertNull(again.savedEpisodes("s1"))
    }

    @Test
    fun unpinOnlyRemovesTitlesWithoutADownload() {
        val cache = cache()
        cache.putDetails("u", details("Titel").copy(seasons = listOf(Season("Staffel 1", "s1", 1))))
        cache.putDetails("o", details("Andere").copy(seasons = listOf(Season("Staffel 1", "s2", 1))))
        cache.putEpisodes("s1", listOf(episode(1)))
        cache.putEpisodes("s2", listOf(episode(2)))
        cache.setPinnedTitles(mapOf("u" to listOf("s1"), "o" to listOf("s2")))
        cache.setPinnedTitles(mapOf("o" to listOf("s2")))
        assertNull(cache.savedDetails("u"))
        assertNull(cache.savedEpisodes("s1"))
        assertEquals("Andere", cache.savedDetails("o")?.title)
        assertEquals(1, cache.savedEpisodes("s2")?.size)
    }

    @Test
    fun pinnedEntriesAreNotEvictedWhenCacheIsFull() {
        val cache = cache()
        cache.setPinnedTitles(mapOf("u" to listOf("s1")))
        cache.putDetails("u", details("Titel"))
        cache.putEpisodes("s1", listOf(episode(1)))
        for (i in 1..ContentCache.MAX_ENTRIES + 5) {
            clock += 1
            cache.putDetails("other$i", details("Titel $i"))
            cache.putEpisodes("other-season-$i", listOf(episode(i)))
        }
        assertEquals("Titel", cache.savedDetails("u")?.title)
        assertEquals(1, cache.savedEpisodes("s1")?.size)
        assertNull(cache.savedDetails("other1"))
        assertNull(cache.savedEpisodes("other-season-1"))
        assertNotNull(cache.savedDetails("other${ContentCache.MAX_ENTRIES + 5}"))
    }

    @Test
    fun pinnedTitleTakesOverNewSeasonsFromDetails() {
        val cache = cache()
        cache.setPinnedTitles(mapOf("u" to listOf("s1")))
        cache.putDetails("u", details("Titel").copy(seasons = listOf(
            Season("Staffel 1", "s1", 1),
            Season("Staffel 2", "s2", 2)
        )))
        cache.putEpisodes("s2", listOf(episode(2)))
        clock += ContentCache.TTL_MS * 10
        assertEquals(setOf("s1", "s2"), cache.pinnedTitles()["u"]?.toSet())
        assertEquals(1, cache.savedEpisodes("s2")?.size)
    }

    @Test
    fun clearRemovesAllEntries() {
        val cache = cache()
        cache.putDetails("u", details("Titel"))
        cache.putEpisodes("s1", listOf(episode(1)))
        cache.clear()
        assertNull(cache.details("u"))
        assertNull(cache.episodes("s1"))
        assertTrue(cache().savedDetails("u") == null)
    }
}
