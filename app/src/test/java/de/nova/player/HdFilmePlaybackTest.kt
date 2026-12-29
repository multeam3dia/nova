package de.nova.player

import de.nova.player.core.Hoster
import de.nova.player.core.Net
import de.nova.player.core.SourceId
import de.nova.player.source.HdFilmeParser
import de.nova.player.source.HdFilmeSource
import de.nova.player.source.SourceDomains
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HdFilmePlaybackTest {
    @Before fun setUp() {
        SourceDomains.resetForTests(); Net.transport = null; Net.followTransport = null
        Net.jsonTransport = null; Net.apiTransport = null
    }
    @After fun tearDown() {
        SourceDomains.resetForTests(); Net.transport = null; Net.followTransport = null
        Net.jsonTransport = null; Net.apiTransport = null
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private val page = "https://hdfilme.to/filme1/949-heat-stream"
    private val embed = "https://devideosrc.co/custom/movie/tt0113277"

    private fun mainPage() = """<html><body>HDfilme<main data-resolve-token="tok123" data-id="56744623" data-type="movie" data-mode="hd"></main></body></html>"""

    @Test fun hostersFollowsPlayLinkWhenNoEmbedOnPage() = runBlocking {
        Net.transport = { url ->
            when (url) {
                page -> fixture("hf_movie_heat.html")
                "https://hdfilme.to/filme1/dl/56744623" ->
                    """<html><body><iframe src="$embed"></iframe></body></html>"""
                embed -> mainPage()
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        Net.jsonTransport = { url, headers, json ->
            assertEquals("https://devideosrc.co/api/resolve", url)
            assertEquals("https://devideosrc.co", headers["Origin"])
            val body = Json.parseToJsonElement(json).jsonObject
            assertEquals("tok123", body["token"]?.jsonPrimitive?.content)
            assertEquals("56744623", body["id"]?.jsonPrimitive?.content)
            assertEquals("movie", body["type"]?.jsonPrimitive?.content)
            assertEquals("hd", body["mode"]?.jsonPrimitive?.content)
            assertNull(body["season"])
            """{"ok":true,"sources":[
              {"url":"https://voe.sx/e/abc"},
              {"url":"https://voe.sx/e/abc"},
              {"url":"https://filemoon.sx/e/xyz"},
              {"url":"javascript:alert(1)"}
            ]}"""
        }
        val hosters = HdFilmeSource().hosters(page)
        assertEquals(listOf("VOE", "Filemoon"), hosters.map { it.name })
        assertEquals(listOf("https://voe.sx/e/abc", "https://filemoon.sx/e/xyz"), hosters.map { it.url })
        assertTrue(hosters.all { it.trackLabel == "Deutsch" })
    }

    @Test fun hostersMapKnownHostsToSettingsNames() = runBlocking {
        Net.transport = { url ->
            when (url) {
                page -> fixture("hf_movie_heat.html")
                "https://hdfilme.to/filme1/dl/56744623" ->
                    """<html><body><iframe src="$embed"></iframe></body></html>"""
                embed -> mainPage()
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        Net.jsonTransport = { _, _, _ ->
            """{"ok":true,"sources":[
              {"url":"https://voe.sx/e/one"},
              {"url":"https://doodstream.com/e/two"},
              {"url":"https://filemoon.sx/e/three"},
              {"url":"https://vidmoly.to/e/four"},
              {"url":"https://stream.test/e/five"},
              {"url":"https://other.test/e/six"}
            ]}"""
        }
        val hosters = HdFilmeSource().hosters(page)
        assertEquals(
            listOf("VOE", "Doodstream", "Filemoon", "Vidmoly", "Server 1 (stream.test)", "Server 2 (other.test)"),
            hosters.map { it.name }
        )
        assertEquals(
            listOf(
                "https://voe.sx/e/one",
                "https://doodstream.com/e/two",
                "https://filemoon.sx/e/three",
                "https://vidmoly.to/e/four",
                "https://stream.test/e/five",
                "https://other.test/e/six"
            ),
            hosters.map { it.url }
        )
    }

    @Test fun byseHostIsNamedByseAndUsesBysePath() = runBlocking {
        Net.transport = { "" }
        val apiUrls = java.util.concurrent.CopyOnWriteArrayList<String>()
        Net.apiTransport = { url, _, _ ->
            apiUrls.add(url)
            "{}"
        }
        val hosters = HdFilmeParser.resolveSources(
            """{"ok":true,"sources":[{"url":"https://byse.example/e/code1"}]}"""
        )
        assertEquals(listOf("Byse"), hosters.map { it.name })
        val error = runCatching { HdFilmeSource().resolve(hosters.single(), page) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals(
            listOf("https://byse.example/api/videos/code1/embed/details"),
            apiUrls
        )
    }

    @Test fun hostersRejectsVpnPageWithNeutralResult() = runBlocking {
        Net.transport = { url ->
            when (url) {
                page -> fixture("hf_movie_heat.html")
                "https://hdfilme.to/filme1/dl/56744623" -> fixture("hf_play_vpn.html")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val hosters = HdFilmeSource().hosters(page)
        assertTrue(hosters.isEmpty())
    }

    @Test fun hostersUsesEmbedFromPageWhenPresent() = runBlocking {
        Net.transport = { url ->
            when (url) {
                page -> """<html><body>HDfilme<script>{"src":"https:\/\/devideosrc.co\/custom\/movie\/tt0113277"}</script></body></html>"""
                embed -> mainPage()
                "https://hdfilme.to/filme1/dl/56744623" ->
                    throw AssertionError("play link must not be opened when page has embed")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        Net.jsonTransport = { _, _, _ ->
            """{"ok":true,"sources":[{"url":"https://stream.test/e/one"}]}"""
        }
        val hosters = HdFilmeSource().hosters(page)
        assertEquals(listOf("Server 1 (stream.test)"), hosters.map { it.name })
    }

    @Test fun resolveDirectHlsIsReturnedWithoutExtractor() = runBlocking {
        Net.transport = { url -> throw AssertionError("direct stream must not fetch: $url") }
        val hoster = Hoster("Server 1 (cdn.test)", "Deutsch", "https://cdn.test/master.m3u8?x=1")
        val stream = HdFilmeSource().resolve(hoster, page)
        assertEquals("https://cdn.test/master.m3u8?x=1", stream.url)
        assertEquals(page, stream.referer)
    }

    @Test fun resolveEmbedUsesExtractors() = runBlocking {
        val url = "https://stream.test/e/abc"
        Net.transport = { requested ->
            assertEquals(url, requested)
            """<html><body><script>var file = "https://cdn.test/hls/master.m3u8";</script></body></html>"""
        }
        val hoster = Hoster("Server 1 (stream.test)", "Deutsch", url)
        val stream = HdFilmeSource().resolve(hoster, page)
        assertEquals("https://cdn.test/hls/master.m3u8", stream.url)
        assertEquals(url, stream.referer)
    }

    @Test fun dr0pstreamStreamCarriesAcceptLanguageForToken() = runBlocking {
        val embedUrl = "https://dr0pstream.com/e/qyt8rxltgfog"
        Net.transport = { requested ->
            assertEquals(embedUrl, requested)
            fixture("hf_dr0pstream.html")
        }
        val stream = HdFilmeSource().resolve(Hoster("Server 1 (dr0pstream.com)", "Deutsch", embedUrl), page)
        assertTrue(stream.url.startsWith("https://r1.dropcdn.io/hls2/01/00001/qyt8rxltgfog_n/master.m3u8?"))
        assertEquals(embedUrl, stream.referer)
        assertEquals("de-DE,de;q=0.9,en;q=0.6", stream.headers["Accept-Language"])
    }

    @Test fun superplayerStreamCarriesAcceptLanguageForToken() = runBlocking {
        val embedUrl = "https://superplayer.ws/e/ioiq6ftcjfna"
        Net.transport = { requested ->
            assertEquals(embedUrl, requested)
            fixture("hf_superplayer.html")
        }
        val stream = HdFilmeSource().resolve(Hoster("Server 2 (superplayer.ws)", "Deutsch", embedUrl), page)
        assertTrue(stream.url.startsWith("https://srv3.supercdn.ws/hls2/01/00001/qyt8rxltgfog_n/master.m3u8?"))
        assertEquals(embedUrl, stream.referer)
        assertEquals("de-DE,de;q=0.9,en;q=0.6", stream.headers["Accept-Language"])
    }

    @Test fun mixdropReadsProtocolRelativeMp4() = runBlocking {
        val embedUrl = "https://mxdrop.to/e/7kk0kq9qh3000x"
        Net.transport = { requested ->
            assertEquals(embedUrl, requested)
            fixture("hf_mixdrop.html")
        }
        val stream = HdFilmeSource().resolve(Hoster("Server 3 (mxdrop.to)", "Deutsch", embedUrl), page)
        assertTrue(
            stream.url,
            stream.url.startsWith("https://2dncph4n5u.mxcontent.net/v2/7kk0kq9qh3000x.mp4?")
        )
        assertEquals(embedUrl, stream.referer)
        assertEquals("de-DE,de;q=0.9,en;q=0.6", stream.headers["Accept-Language"])
    }

    @Test fun hostersCancellationIsRethrown() = runBlocking {
        Net.transport = { throw CancellationException("stop") }
        val error = runCatching { HdFilmeSource().hosters(page) }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }
}
