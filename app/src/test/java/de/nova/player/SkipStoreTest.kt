package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.skip.SkipQuery
import de.nova.player.skip.SkipStamp
import de.nova.player.skip.SkipStore
import de.nova.player.skip.SkipType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipStoreTest {

    private val stamp = SkipStamp(SkipType.INTRO, 0, 1000)

    @Test
    fun emptyResultUsesShortTtl() {
        var file: String? = null
        val store = SkipStore({ file }, { file = it })
        store.put("k", emptyList(), 1000L)
        assertEquals(emptyList<SkipStamp>(), SkipStore({ file }, {}).get("k", 1000L + SkipStore.EMPTY_TTL_MS))
        assertNull(store.get("k", 1000L + SkipStore.EMPTY_TTL_MS + 1))
    }

    @Test
    fun nonEmptyResultUsesLongTtl() {
        var file: String? = null
        val store = SkipStore({ file }, { file = it })
        store.put("k", listOf(stamp), 1000L)
        assertEquals(listOf(stamp), SkipStore({ file }, {}).get("k", 1000L + SkipStore.NON_EMPTY_TTL_MS))
        assertNull(store.get("k", 1000L + SkipStore.NON_EMPTY_TTL_MS + 1))
    }

    @Test
    fun capsRecordsAndBrokenFileIsEmpty() {
        var file: String? = null
        val store = SkipStore({ file }, { file = it })
        for (i in 0..SkipStore.MAX_RECORDS) {
            store.put("k$i", listOf(stamp), i.toLong())
        }
        assertNull(store.get("k0", 500L))
        assertEquals(listOf(stamp), store.get("k${SkipStore.MAX_RECORDS}", 500L))
        val broken = SkipStore({ "{ kaputt" }, {})
        assertNull(broken.get("k", 1000L))
    }

    @Test
    fun keyContainsSeasonAndEpisode() {
        val query = SkipQuery("https://aniworld.to/anime/x", "X", null, Kind.ANIME, 2, 7, null, 1000, null, null, null)
        val key = SkipStore.key(query)
        assertTrue(key.contains("https://aniworld.to/anime/x"))
        assertTrue(key.contains("|2|7"))
        val movie = query.copy(kind = Kind.MOVIE, season = null)
        assertTrue(SkipStore.key(movie).contains("|0|7"))
    }
}
