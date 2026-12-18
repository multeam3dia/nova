package de.nova.player.ui

import de.nova.player.core.Net
import de.nova.player.data.Settings
import de.nova.player.source.AniworldSource
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Autoplay at the end of a season and across seasons. */
class NextEpisodeTest {

    @Before
    fun setUp() {
        Net.transport = { url ->
            when {
                url.contains("aniworld.to") && url.contains("/staffel-2") ->
                    fixture("aniworld_series.html").replace("/staffel-1/", "/staffel-2/")
                url.contains("aniworld.to/anime/") -> fixture("aniworld_series.html")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
    }

    @After
    fun tearDown() {
        Net.transport = null
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) {
            "missing fixture $name"
        }.bufferedReader().use { it.readText() }

    @Test
    fun lastEpisodeHasNoNextInSameSeason() = runBlocking {
        val source = AniworldSource()
        val page = "https://aniworld.to/anime/solo-leveling/staffel-1/episode-12"
        assertNull(nextEpisode(source, page, 12))
    }

    @Test
    fun nextSeasonStartsWithFirstEpisode() = runBlocking {
        val source = AniworldSource()
        val page = "https://aniworld.to/anime/solo-leveling/staffel-1/episode-12"
        val next = nextSeasonEpisode(source, page, 1)
        assertNotNull(next)
        assertEquals(2, next!!.season)
        assertEquals(1, next.number)
        assertEquals(
            "https://aniworld.to/anime/solo-leveling/staffel-2/episode-1",
            next.url
        )
    }

    @Test
    fun noNextSeasonAfterLastSeason() = runBlocking {
        val source = AniworldSource()
        val page = "https://aniworld.to/anime/solo-leveling/staffel-2/episode-12"
        assertNull(nextSeasonEpisode(source, page, 2))
    }

    @Test
    fun followingEpisodeContinuesIntoNextSeason() = runBlocking {
        val source = AniworldSource()
        val page = "https://aniworld.to/anime/solo-leveling/staffel-1/episode-12"
        val next = followingEpisode(source, page, 1, 12)
        assertNotNull(next)
        assertEquals(2, next!!.season)
        assertEquals(1, next.number)
    }

    @Test
    fun followingEpisodeStaysInSeasonWhenNextExists() = runBlocking {
        val source = AniworldSource()
        val page = "https://aniworld.to/anime/solo-leveling/staffel-1/episode-1"
        val next = followingEpisode(source, page, 1, 1)
        assertNotNull(next)
        assertEquals(1, next!!.season)
        assertEquals(2, next.number)
    }

    @Test
    fun followingEpisodeStopsAfterLastSeason() = runBlocking {
        val source = AniworldSource()
        val page = "https://aniworld.to/anime/solo-leveling/staffel-2/episode-12"
        assertNull(followingEpisode(source, page, 2, 12))
    }

    @Test
    fun filmSeasonDoesNotJumpToSeasonOne() = runBlocking {
        val source = AniworldSource()
        val page = "https://aniworld.to/anime/solo-leveling/staffel-0/episode-1"
        assertNull(nextSeasonEpisode(source, page, 0))
    }

    @Test
    fun nextSeasonIsOnByDefault() {
        val settings = Settings()
        assertTrue(settings.autoplayNext)
        assertTrue(settings.autoplayNextSeason)
    }
}
