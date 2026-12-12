package de.nova.player

import de.nova.player.core.Net
import de.nova.player.stream.Extractors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Runs the VOE chain on saved pages: site redirect, hoster bounce page and the
 * encoded player block. This is the step that decides whether a video plays.
 */
class ExtractorTest {

    private val redirectPage = "https://aniworld.to/r?t=example"
    private val embedPage = "https://juliaeachsomeone.com/e/nrn8djmpn2mm"

    @Before
    fun setUp() {
        Net.transport = { url ->
            when {
                url.startsWith("https://aniworld.to/r?t=") -> fixture("voe_redirect.html")
                url.startsWith("https://juliaeachsomeone.com/e/") -> fixture("voe_embed.html")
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
    fun voeResolvesToPlaylist() = runBlocking {
        val stream = Extractors.resolve("VOE", redirectPage, "https://aniworld.to/")
        assertTrue("no playlist: ${stream.url}", stream.url.contains(".m3u8"))
        assertTrue("playlist not absolute", stream.url.startsWith("https://"))
    }
}
