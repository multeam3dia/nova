package de.nova.player

import de.nova.player.core.Net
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

/**
 * Runs the hoster extractors on saved pages and generated API data. This is the
 * step that decides whether a video plays.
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
        Net.apiTransport = null
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) {
            "missing fixture $name"
        }.bufferedReader().use { it.readText() }

    private fun b64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun encrypt(key: ByteArray, iv: ByteArray, plain: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    }

    private fun filemoonApiJson(
        parts: List<ByteArray>,
        key: ByteArray,
        iv: ByteArray,
        plain: String,
        version: Int?
    ): String {
        val payload = encrypt(key, iv, plain)
        val versionField = if (version != null) ",\"version\":$version" else ""
        val partList = parts.joinToString(",") { "\"${b64Url(it)}\"" }
        return """{"playback":{"algorithm":"AES-256-GCM","iv":"${b64Url(iv)}","payload":"${b64Url(payload)}","key_parts":[$partList]$versionField}}"""
    }

    private fun filemoonParts(): List<ByteArray> = (0 until 30).map { i ->
        val size = if (i % 5 == 2) 24 else 16
        ByteArray(size) { j -> (i * 17 + j * 13 + 1).toByte() }
    }

    @Test
    fun voeResolvesToPlaylist() = runBlocking {
        val stream = Extractors.resolve("VOE", redirectPage, "https://aniworld.to/")
        assertTrue("no playlist: ${stream.url}", stream.url.contains(".m3u8"))
        assertTrue("playlist not absolute", stream.url.startsWith("https://"))
    }

    @Test
    fun vidmolyResolvesFromFilePattern() = runBlocking {
        Net.transport = { url ->
            when {
                url.startsWith("https://aniworld.to/r?t=vid") ->
                    """<script>var player = player.setup({ sources: [{ file: 'https://cdn.example/hls/master.m3u8?t=1&s=2' }] });</script>"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val stream = Extractors.resolve("Vidmoly", "https://aniworld.to/r?t=vid", "https://aniworld.to/")
        assertEquals("https://cdn.example/hls/master.m3u8?t=1&s=2", stream.url)
    }

    @Test
    fun filemoonDecryptsBysePlayback() = runBlocking {
        val parts = filemoonParts()
        val version = 17
        val key = parts[version - 1] + parts[parts.size - version]
        assertEquals(32, key.size)
        val iv = ByteArray(12) { (it + 5).toByte() }
        val sourceUrl = "https://cdn.example/hls/master.m3u8?t=abc&s=1"
        val plain = """{"sources":[{"quality":"x","label":"1080p","height":1080,"url":"$sourceUrl"}]}"""
            .replace("&", "\\u0026")
        val apiJson = filemoonApiJson(parts, key, iv, plain, version)

        var apiReferer = ""
        Net.transport = { "" }
        Net.apiTransport = { url, headers, _ ->
            when (url) {
                "https://filemoon.to/api/videos/abc123" -> {
                    apiReferer = headers["Referer"].orEmpty()
                    apiJson
                }
                "https://filemoon.to/api/videos/abc123/embed/details" ->
                    """{"embed_frame_url":"https://frame.example/6is/abc123"}"""
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }

        val stream = Extractors.resolve("Filemoon", "https://filemoon.to/e/abc123", "https://aniworld.to/")
        assertEquals(sourceUrl, stream.url)
        assertEquals("https://filemoon.to/e/abc123", apiReferer)
        assertEquals("https://frame.example/6is/abc123", stream.referer)
        assertEquals("https://frame.example", stream.headers["Origin"])
    }

    @Test
    fun filemoonUsesHalvesWhenVersionPairIsNotUsable() = runBlocking {
        val parts = filemoonParts().toMutableList()
        parts[0] = ByteArray(24) { 7 }
        parts[1] = ByteArray(24) { 8 }
        val key = parts[3] + parts[4]
        assertEquals(32, key.size)
        val iv = ByteArray(12) { (it + 3).toByte() }
        val apiJson = filemoonApiJson(
            parts, key, iv,
            """{"sources":[{"url":"https://cdn.example/halves.m3u8"}]}""",
            version = 2
        )

        Net.transport = { "" }
        Net.apiTransport = { url, _, _ ->
            when (url) {
                "https://filemoon.to/api/videos/abc123" -> apiJson
                else -> throw IllegalStateException("details not available")
            }
        }

        val stream = Extractors.resolve("Filemoon", "https://filemoon.to/e/abc123", "https://aniworld.to/")
        assertEquals("https://cdn.example/halves.m3u8", stream.url)
    }

    @Test
    fun filemoonFallsBackToFirstKeyPartsAndKeepsEmbedUrl() = runBlocking {
        val parts = filemoonParts()
        val key = parts[0] + parts[1]
        assertEquals(32, key.size)
        val iv = ByteArray(12) { (it + 9).toByte() }
        val plain = """{"sources":[{"height":480,"url":"https://cdn.example/low.m3u8"},""" +
            """{"height":1080,"url":"https://cdn.example/high.m3u8?x=1\u0026y=2"}]}"""
        val apiJson = filemoonApiJson(parts, key, iv, plain, version = null)

        Net.transport = { "" }
        Net.apiTransport = { url, _, _ ->
            when (url) {
                "https://filemoon.to/api/videos/abc123" -> apiJson
                else -> throw IllegalStateException("details not available")
            }
        }

        val stream = Extractors.resolve("Filemoon", "https://filemoon.to/e/abc123", "https://aniworld.to/")
        assertEquals("https://cdn.example/high.m3u8?x=1&y=2", stream.url)
        assertEquals("https://filemoon.to/e/abc123", stream.referer)
        assertTrue("unexpected headers: ${stream.headers}", stream.headers.isEmpty())
    }
}
