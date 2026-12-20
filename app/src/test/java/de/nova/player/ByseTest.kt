package de.nova.player

import de.nova.player.core.Hoster
import de.nova.player.core.Net
import de.nova.player.source.FilmoSource
import de.nova.player.stream.Byse
import de.nova.player.stream.Extractors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Runs the Filmo/Byse path with mocked API answers, including the proof of work. */
class ByseTest {

    private val link = "https://byse.example/d/code1"
    private val frame = "https://frame.example/f/code1"
    private val powNonce = "79243bcc3f768b4ce3c2b0723ea46ae9"
    private val sourceUrl = "https://cdn.example/hls/master.m3u8?x=1&y=2"

    private class Captured {
        var detailsHeaders: Map<String, String> = emptyMap()
        var attestBody = ""
        var captchaBody = ""
        var captchaHeaders: Map<String, String> = emptyMap()
        var verifyBody = ""
        var playbackHeaders: Map<String, String> = emptyMap()
        var playbackBody = ""
    }

    @Before
    fun setUp() {
        Net.transport = { "" }
        Net.apiTransport = { url, _, _ -> throw IllegalStateException("No API fixture for $url") }
        Net.jsonTransport = { url, _, _ -> throw IllegalStateException("No JSON fixture for $url") }
    }

    @After
    fun tearDown() {
        Net.transport = null
        Net.apiTransport = null
        Net.jsonTransport = null
    }

    private fun b64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun playbackJson(): String {
        val parts = (0 until 30).map { i ->
            val size = if (i % 5 == 2) 24 else 16
            ByteArray(size) { j -> (i * 11 + j * 7 + 3).toByte() }
        }
        val version = 12
        val key = parts[version - 1] + parts[parts.size - version]
        val iv = ByteArray(12) { (it + 4).toByte() }
        val plain = """{"sources":[{"height":480,"url":"https://cdn.example/low.m3u8"},""" +
            """{"height":1080,"url":"https://cdn.example/hls/master.m3u8?x=1\u0026y=2"}]}"""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val payload = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val partList = parts.joinToString(",") { "\"${b64Url(it)}\"" }
        return """{"playback":{"algorithm":"AES-256-GCM","iv":"${b64Url(iv)}","payload":"${b64Url(payload)}","key_parts":[$partList],"version":$version}}"""
    }

    private fun mockByse(host: String, prefix: String): Captured {
        val captured = Captured()
        val playback = playbackJson()
        Net.apiTransport = { url, headers, _ ->
            when (url) {
                "$host/api/videos/code1/${prefix}details" -> {
                    captured.detailsHeaders = headers
                    """{"embed_frame_url":"$frame"}"""
                }
                "$host/api/videos/code1/${prefix}settings" -> """{"captcha_required":true}"""
                else -> throw IllegalArgumentException("No API fixture for $url")
            }
        }
        Net.jsonTransport = { url, headers, body ->
            when (url) {
                "https://frame.example/api/videos/access/challenge" ->
                    """{"challenge_id":"c1","nonce":"$powNonce"}"""
                "https://frame.example/api/videos/access/attest" -> {
                    captured.attestBody = body
                    """{"token":"tok","viewer_id":"v1","device_id":"d1","confidence":0.45}"""
                }
                "https://frame.example/api/videos/code1/embed/captcha" -> {
                    captured.captchaHeaders = headers
                    captured.captchaBody = body
                    """{"pow_nonce":"$powNonce","pow_difficulty":16,"pow_token":"ptok"}"""
                }
                "https://frame.example/api/videos/code1/embed/captcha/verify" -> {
                    captured.verifyBody = body
                    """{"status":"ok","token":"captok"}"""
                }
                "https://frame.example/api/videos/code1/embed/playback" -> {
                    captured.playbackHeaders = headers
                    captured.playbackBody = body
                    playback
                }
                else -> throw IllegalArgumentException("No JSON fixture for $url")
            }
        }
        return captured
    }

    @Test
    fun powMatchesKnownSolution() = runBlocking {
        assertEquals("36375", Byse.solvePow(powNonce, 16))
        assertEquals("0", Byse.solvePow(powNonce, 0))
        assertTrue(runCatching { Byse.solvePow(powNonce, 21) }.isFailure)
    }

    @Test
    fun byseEmbedFlowSolvesCaptchaAndSendsHeaders() = runBlocking {
        val captured = mockByse("https://byse.example", "")
        val stream = Extractors.resolve("Byse", link, "https://filmo.to/")
        assertEquals(sourceUrl, stream.url)
        assertEquals(frame, stream.referer)
        assertEquals("https://frame.example", stream.headers["Origin"])
        assertTrue("user agent: ${stream.headers}", stream.headers["User-Agent"]?.contains("Windows") == true)
        assertEquals(link, captured.detailsHeaders["Referer"])
        assertEquals("https://byse.example", captured.detailsHeaders["Origin"])
        assertTrue("attest: ${captured.attestBody}", captured.attestBody.contains("\"challenge_id\":\"c1\""))
        assertTrue("attest: ${captured.attestBody}", captured.attestBody.contains("\"public_key\""))
        assertTrue("attest: ${captured.attestBody}", captured.attestBody.contains("\"signature\""))
        assertTrue("captcha: ${captured.captchaBody}", captured.captchaBody.contains("\"token\":\"tok\""))
        assertEquals(link, captured.captchaHeaders["X-Embed-Parent"])
        assertTrue("verify: ${captured.verifyBody}", captured.verifyBody.contains("\"solution\":\"36375\""))
        assertEquals("captok", captured.playbackHeaders["X-Captcha-Token"])
        assertEquals(frame, captured.playbackHeaders["Referer"])
        assertEquals("https://frame.example", captured.playbackHeaders["Origin"])
        assertEquals(link, captured.playbackHeaders["X-Embed-Parent"])
        assertTrue("playback: ${captured.playbackBody}", captured.playbackBody.contains("\"token\":\"tok\""))
    }

    @Test
    fun filmoResolveReadsOpenLinkAndUsesByseFlow() = runBlocking {
        val captured = mockByse("https://byse.example", "")
        Net.transport = { url ->
            when (url) {
                "https://filmo.to/n" -> """{"x":"abc"}"""
                "https://filmo.to/n/abc" ->
                    """<html><body><a class="open" href="$link" target="_blank">Video öffnen</a></body></html>"""
                link -> ""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val hoster = Hoster("Byse", "Deutsch", "token|csrf")
        val stream = FilmoSource().resolve(hoster, "https://filmo.to/movies/permafrost")
        assertEquals(sourceUrl, stream.url)
        assertEquals(frame, stream.referer)
        assertTrue("user agent: ${stream.headers}", stream.headers["User-Agent"]?.contains("Windows") == true)
        assertEquals(link, captured.detailsHeaders["Referer"])
    }
}
