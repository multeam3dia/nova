package de.nova.player

import de.nova.player.core.Net
import de.nova.player.data.Diagnose
import de.nova.player.stream.Extractors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DoodstreamTest {

    private val embed = "https://doodstream.com/e/4ux8obfei4ce"
    private val finalUrl = "https://my3cloud.com/e/4ux8obfei4ce"
    private val prefix = "https://cdn.dood.example/video/4ux8obfei4ce/"
    private val page = "https://hd-filme.stream/filme1/10437-test-stream"

    @Before
    fun setUp() {
        Diagnose.clear()
        Net.transport = null
        Net.followTransport = null
        Net.apiTransport = null
        Net.jsonTransport = null
    }

    @After
    fun tearDown() {
        Diagnose.clear()
        Net.transport = null
        Net.followTransport = null
        Net.apiTransport = null
        Net.jsonTransport = null
    }

    private fun embedPage(passPath: String) =
        """<html><body><script>$.get("$passPath", function(data) { player.setup(data); });</script></body></html>"""

    @Test
    fun resolvesPassMd5FlowLikeStreamflix() = runBlocking {
        var passUrl = ""
        var passHeaders: Map<String, String> = emptyMap()
        Net.followTransport = { url ->
            assertEquals(embed, url)
            finalUrl to embedPage("/pass_md5/4ux8obfei4ce/abc?token=pageTok")
        }
        Net.apiTransport = { url, headers, _ ->
            passUrl = url
            passHeaders = headers
            prefix
        }
        val stream = Extractors.resolve("Doodstream", embed, page)
        assertEquals(finalUrl, stream.referer)
        assertTrue(
            stream.url,
            Regex("""https://cdn\.dood\.example/video/4ux8obfei4ce/[A-Za-z0-9]{10}\?token=pageTok&expiry=\d+""")
                .matches(stream.url)
        )
        assertEquals(finalUrl, stream.headers["Referer"])
        assertEquals("https://my3cloud.com", stream.headers["Origin"])
        assertEquals("*/*", stream.headers["Accept"])
        assertTrue(stream.headers["User-Agent"]?.contains("iPhone") == true)
        assertEquals("https://my3cloud.com/pass_md5/4ux8obfei4ce/abc?token=pageTok", passUrl)
        assertEquals(finalUrl, passHeaders["Referer"])
        assertEquals("*/*", passHeaders["Accept"])
        assertEquals("bytes=0-", passHeaders["Range"])
        assertTrue(passHeaders["User-Agent"]?.contains("Windows") == true)
    }

    @Test
    fun matchesDoodstreamHostWithoutKnownName() = runBlocking {
        val altEmbed = "https://my3cloud.com/e/4ux8obfei4ce"
        Net.followTransport = { url ->
            assertEquals(altEmbed, url)
            finalUrl to embedPage("/pass_md5/4ux8obfei4ce/directTok")
        }
        Net.apiTransport = { _, _, _ -> "$prefix\n" }
        val stream = Extractors.resolve("Server 3 (my3cloud.com)", altEmbed, page)
        assertTrue(
            stream.url,
            Regex("""https://cdn\.dood\.example/video/4ux8obfei4ce/[A-Za-z0-9]{10}\?token=directTok&expiry=\d+""")
                .matches(stream.url)
        )
    }

    @Test
    fun captchaPageWithoutPassMd5GivesNoStream() = runBlocking {
        Net.followTransport = { finalUrl to "<html><body>turnstile captcha</body></html>" }
        Net.apiTransport = { _, _, _ -> throw AssertionError("pass_md5 must not be called") }
        val error = runCatching { Extractors.resolve("Doodstream", embed, page) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals("Kein Stream gefunden.", error?.message)
    }

    @Test
    fun passMd5CancellationIsRethrown() = runBlocking {
        Net.followTransport = { finalUrl to embedPage("/pass_md5/4ux8obfei4ce/abc") }
        Net.apiTransport = { _, _, _ -> throw CancellationException("stop") }
        val error = runCatching { Extractors.resolve("Doodstream", embed, page) }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }
}
