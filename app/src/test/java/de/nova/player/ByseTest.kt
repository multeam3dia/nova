package de.nova.player

import de.nova.player.core.Hoster
import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.data.Diagnose
import de.nova.player.source.FilmoSource
import de.nova.player.stream.Byse
import de.nova.player.stream.Extractors
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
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
        Diagnose.clear()
        Net.transport = { "" }
        Net.apiTransport = { url, _, _ -> throw IllegalStateException("No API fixture for $url") }
        Net.jsonTransport = { url, _, _ -> throw IllegalStateException("No JSON fixture for $url") }
    }

    @After
    fun tearDown() {
        Diagnose.clear()
        Net.transport = null
        Net.apiTransport = null
        Net.jsonTransport = null
    }

    private fun b64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun b64UrlDecode(text: String): ByteArray {
        val clean = text.replace('-', '+').replace('_', '/')
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        return Base64.getDecoder().decode(padded)
    }

    private fun rawSignatureToDer(raw: ByteArray): ByteArray {
        fun part(bytes: ByteArray): ByteArray {
            var start = 0
            while (start < bytes.size - 1 && bytes[start] == 0.toByte()) start++
            var value = bytes.copyOfRange(start, bytes.size)
            if (value[0].toInt() and 0x80 != 0) value = byteArrayOf(0) + value
            return byteArrayOf(0x02, value.size.toByte()) + value
        }
        val body = part(raw.copyOfRange(0, 32)) + part(raw.copyOfRange(32, 64))
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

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

    private fun mockByse(
        host: String,
        prefix: String,
        playback: String = playbackJson(),
        verifyResponse: String = """{"status":"ok","token":"captok"}"""
    ): Captured {
        val captured = Captured()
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
                    verifyResponse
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
    fun byseLogsEachStepOnSuccess() = runBlocking {
        mockByse("https://byse.example", "")
        Extractors.resolve("Byse", link, "https://filmo.to/")
        val dump = Diagnose.dump()
        assertTrue(dump, dump.contains("Byse: Start: Host=byse.example, Typ=d, Seite=Filmquelle 1"))
        for (step in listOf(
            "Details: ok",
            "Einstellungen: ok, Captcha=ja",
            "Challenge: ok",
            "Attest: ok",
            "Captcha: ok, PoW-Schwierigkeit=16",
            "PoW: ok",
            "Verify: ok",
            "Playback: ok",
            "Entschlüsselung: ok",
            "Ergebnis: Stream gefunden"
        )) {
            assertTrue("missing $step in:\n$dump", dump.contains(step))
        }
    }

    @Test
    fun byseLogsDetailsHttpFailure() = runBlocking {
        Net.apiTransport = { url, _, _ -> throw HttpError(403, url) }
        val failed = runCatching {
            Extractors.resolve("Filemoon", "https://filemoon.to/e/code1", "https://aniworld.to/")
        }
        assertTrue(failed.isFailure)
        val log = Diagnose.dump()
        assertTrue(log, log.contains("Byse: Start: Host=filemoon.to, Typ=e, Seite=Animequelle"))
        assertTrue(log, log.contains("Byse: Details: fehlgeschlagen: HTTP 403"))
    }

    @Test
    fun byseLogsVerifyFailureStatus() = runBlocking {
        mockByse(
            "https://byse.example",
            "",
            verifyResponse = """{"status":"error"}"""
        )
        val failed = runCatching {
            Extractors.resolve("Byse", link, "https://filmo.to/")
        }
        assertTrue(failed.isFailure)
        val log = Diagnose.dump()
        assertTrue(
            log,
            log.contains("Byse: Verify: fehlgeschlagen: Status=error")
        )
    }

    @Test
    fun byseLogsDecodeFailure() = runBlocking {
        mockByse("https://byse.example", "", """{"playback":{"key_parts":[]}}""")
        val failed = runCatching {
            Extractors.resolve("Byse", link, "https://filmo.to/")
        }
        assertTrue(failed.isFailure)
        val log = Diagnose.dump()
        assertTrue(log, log.contains("Byse: Entschlüsselung: fehlgeschlagen: key_parts fehlen"))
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
        assertEquals("filmo.to", captured.detailsHeaders["X-Embed-Origin"])
        assertEquals("https://filmo.to/", captured.detailsHeaders["X-Embed-Referer"])
        assertEquals(link, captured.detailsHeaders["X-Embed-Parent"])
        assertTrue("attest: ${captured.attestBody}", captured.attestBody.contains("\"challenge_id\":\"c1\""))
        assertTrue("attest: ${captured.attestBody}", captured.attestBody.contains("\"public_key\""))
        assertTrue("attest: ${captured.attestBody}", captured.attestBody.contains("\"signature\""))
        assertTrue("captcha: ${captured.captchaBody}", captured.captchaBody.contains("\"token\":\"tok\""))
        assertEquals("filmo.to", captured.captchaHeaders["X-Embed-Origin"])
        assertEquals("https://filmo.to/", captured.captchaHeaders["X-Embed-Referer"])
        assertEquals(link, captured.captchaHeaders["X-Embed-Parent"])
        assertEquals("byse_viewer_id=v1; byse_device_id=d1", captured.captchaHeaders["Cookie"])
        assertTrue("verify: ${captured.verifyBody}", captured.verifyBody.contains("\"solution\":\"36375\""))
        assertEquals("captok", captured.playbackHeaders["X-Captcha-Token"])
        assertEquals(frame, captured.playbackHeaders["Referer"])
        assertEquals("https://frame.example", captured.playbackHeaders["Origin"])
        assertEquals("filmo.to", captured.playbackHeaders["X-Embed-Origin"])
        assertEquals("https://filmo.to/", captured.playbackHeaders["X-Embed-Referer"])
        assertEquals(link, captured.playbackHeaders["X-Embed-Parent"])
        assertEquals("byse_viewer_id=v1; byse_device_id=d1", captured.playbackHeaders["Cookie"])
        assertTrue("playback: ${captured.playbackBody}", captured.playbackBody.contains("\"token\":\"tok\""))
    }

    @Test
    fun attestationSendsPaddedJwkAndVerifiableSignature() = runBlocking {
        val captured = mockByse("https://byse.example", "")
        Extractors.resolve("Byse", link, "https://filmo.to/")
        val root = Json.parseToJsonElement(captured.attestBody).jsonObject
        val jwk = root["public_key"]!!.jsonObject
        val x = b64UrlDecode(jwk["x"]!!.jsonPrimitive.content)
        val y = b64UrlDecode(jwk["y"]!!.jsonPrimitive.content)
        assertEquals("P-256", jwk["crv"]!!.jsonPrimitive.content)
        assertEquals(32, x.size)
        assertEquals(32, y.size)
        val raw = b64UrlDecode(root["signature"]!!.jsonPrimitive.content)
        assertEquals(64, raw.size)
        val params = AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec("secp256r1"))
        }.getParameterSpec(ECParameterSpec::class.java)
        val publicKey = KeyFactory.getInstance("EC").generatePublic(
            ECPublicKeySpec(ECPoint(BigInteger(1, x), BigInteger(1, y)), params)
        )
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(powNonce.toByteArray(Charsets.UTF_8))
        assertTrue(verifier.verify(rawSignatureToDer(raw)))
    }

    @Test
    fun attestationCoordinatesAreAlways32Bytes() {
        val short = Byse.fixedCoordinate(byteArrayOf(0x01, 0x02))
        assertEquals(32, short.size)
        assertEquals(0, short[0].toInt())
        assertEquals(0x01, short[30].toInt())
        assertEquals(0x02, short[31].toInt())
        val leadingZero = ByteArray(33).also { it[32] = 0x7F }
        val trimmed = Byse.fixedCoordinate(leadingZero)
        assertEquals(32, trimmed.size)
        assertEquals(0x7F, trimmed[31].toInt())
        val full = ByteArray(32) { 0x11 }
        assertTrue(full.contentEquals(Byse.fixedCoordinate(full)))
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
