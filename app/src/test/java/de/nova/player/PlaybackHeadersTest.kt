package de.nova.player

import de.nova.player.core.Net
import de.nova.player.core.Stream
import de.nova.player.player.playbackDataSourceFactory
import de.nova.player.player.playbackHeaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackHeadersTest {

    @Test
    fun usesDefaultUserAgentOnceAndKeepsLanguageHeader() {
        val stream = Stream(
            "https://cdn.example/master.m3u8",
            "https://embed.example/e/1",
            mapOf("Accept-Language" to "de-DE,de;q=0.9,en;q=0.6")
        )
        val headers = playbackHeaders(stream)
        assertEquals(1, headers.keys.count { it.equals("User-Agent", ignoreCase = true) })
        assertEquals(Net.UA, headers["User-Agent"])
        assertEquals("https://embed.example/e/1", headers["Referer"])
        assertEquals("de-DE,de;q=0.9,en;q=0.6", headers["Accept-Language"])
    }

    @Test
    fun keepsStreamUserAgentOnlyOnce() {
        val stream = Stream(
            "https://cdn.example/master.m3u8",
            "https://frame.example/f/1",
            mapOf(
                "User-Agent" to "Windows UA",
                "Origin" to "https://frame.example",
                "Accept-Language" to "de-DE,de;q=0.9,en;q=0.6"
            )
        )
        val headers = playbackHeaders(stream)
        assertEquals("Windows UA", headers["User-Agent"])
        assertEquals(1, headers.keys.count { it.equals("User-Agent", ignoreCase = true) })
        assertEquals("https://frame.example", headers["Origin"])
        assertEquals("https://frame.example/f/1", headers["Referer"])
    }

    @Test
    fun playerDataSourceDoesNotAddSecondUserAgent() {
        val stream = Stream(
            "https://cdn.example/master.m3u8",
            "https://embed.example/e/1",
            mapOf("Accept-Language" to "de-DE,de;q=0.9,en;q=0.6")
        )
        val factory = playbackDataSourceFactory(stream)
        val userAgent = factory.javaClass.getDeclaredField("userAgent")
            .apply { isAccessible = true }
            .get(factory)
        assertNull("setUserAgent would add a second User-Agent header", userAgent)
        val props = factory.javaClass.getDeclaredField("defaultRequestProperties")
            .apply { isAccessible = true }
            .get(factory)!!
        val snapshot = props.javaClass.getMethod("getSnapshot").invoke(props) as Map<*, *>
        assertEquals(Net.UA, snapshot["User-Agent"])
        assertEquals("de-DE,de;q=0.9,en;q=0.6", snapshot["Accept-Language"])
    }

    @Test
    fun omitsBlankRefererAndStreamUserAgent() {
        val stream = Stream(
            "https://cdn.example/master.m3u8",
            "",
            mapOf("User-Agent" to " ", "Accept-Language" to "de-DE,de;q=0.9,en;q=0.6")
        )
        val headers = playbackHeaders(stream)
        assertEquals(Net.UA, headers["User-Agent"])
        assertFalse(headers.containsKey("Referer"))
        assertEquals("de-DE,de;q=0.9,en;q=0.6", headers["Accept-Language"])
    }
}
