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
    private val filemoonLink = "https://filemoon.to/e/abc123"
    private val filemoonFrame = "https://frame.example/6is/abc123"

    @Before
    fun setUp() {
        Net.transport = { url ->
            when {
                url.startsWith("https://aniworld.to/r?t=") -> fixture("voe_redirect.html")
                url.startsWith("https://juliaeachsomeone.com/e/") -> fixture("voe_embed.html")
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        Net.apiTransport = { url, _, _ -> throw IllegalStateException("No API fixture for $url") }
        Net.jsonTransport = { url, _, _ -> throw IllegalStateException("No JSON fixture for $url") }
        Net.redirectTransport = { url -> throw IllegalStateException("No redirect fixture for $url") }
    }

    @After
    fun tearDown() {
        Net.transport = null
        Net.apiTransport = null
        Net.jsonTransport = null
        Net.redirectTransport = null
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

    private fun playbackJson(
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

    private fun mockFilemoon(
        playback: String,
        onAttest: ((String) -> Unit)? = null,
        onPlayback: ((Map<String, String>) -> Unit)? = null,
        onApi: ((String, Map<String, String>) -> Unit)? = null
    ) {
        Net.transport = { "" }
        Net.apiTransport = { url, headers, _ ->
            onApi?.invoke(url, headers)
            when (url) {
                "https://filemoon.to/api/videos/abc123/embed/details" ->
                    """{"embed_frame_url":"$filemoonFrame"}"""
                "https://filemoon.to/api/videos/abc123/embed/settings" ->
                    """{"captcha_required":false}"""
                else -> throw IllegalArgumentException("No API fixture for $url")
            }
        }
        Net.jsonTransport = { url, headers, body ->
            when (url) {
                "https://frame.example/api/videos/access/challenge" ->
                    """{"challenge_id":"c1","nonce":"n1"}"""
                "https://frame.example/api/videos/access/attest" -> {
                    onAttest?.invoke(body)
                    """{"token":"tok","viewer_id":"v1","device_id":"d1","confidence":0.45}"""
                }
                "https://frame.example/api/videos/abc123/embed/playback" -> {
                    onPlayback?.invoke(headers)
                    playback
                }
                else -> throw IllegalArgumentException("No JSON fixture for $url")
            }
        }
    }

    @Test
    fun voeResolvesToPlaylist() = runBlocking {
        val stream = Extractors.resolve("VOE", redirectPage, "https://aniworld.to/")
        assertTrue("no playlist: ${stream.url}", stream.url.contains(".m3u8"))
        assertTrue("playlist not absolute", stream.url.startsWith("https://"))
    }

    @Test
    fun vidmolyResolvesFromFilePattern() = runBlocking {
        val page = """<script>var player = player.setup({ sources: [{ file: 'https://cdn.example/hls/master.m3u8?t=1&s=2' }] });</script>"""
        Net.redirectTransport = { url ->
            when (url) {
                "https://aniworld.to/r?t=vid" -> 302 to "https://vidmoly.net/embed-abc123.html"
                else -> throw IllegalArgumentException("No redirect fixture for $url")
            }
        }
        Net.transport = { url ->
            when (url) {
                "https://vidmoly.biz/embed-abc123.html" -> page
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val stream = Extractors.resolve("Vidmoly", "https://aniworld.to/r?t=vid", "https://aniworld.to/")
        assertEquals("https://cdn.example/hls/master.m3u8?t=1&s=2", stream.url)
        assertEquals("https://vidmoly.biz/embed-abc123.html", stream.referer)
    }

    @Test
    fun vidmolyFallsBackToRedirectTarget() = runBlocking {
        val page = """<script>var player = player.setup({ sources: [{ file: 'https://cdn.example/hls/fallback.m3u8?x=1' }] });</script>"""
        Net.redirectTransport = { url ->
            when (url) {
                "https://aniworld.to/r?t=vid2" -> 302 to "https://vidmoly.net/embed-def456.html"
                else -> throw IllegalArgumentException("No redirect fixture for $url")
            }
        }
        Net.transport = { url ->
            when (url) {
                "https://vidmoly.biz/embed-def456.html" -> throw java.io.IOException("connect failed")
                "https://vidmoly.net/embed-def456.html" -> page
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val stream = Extractors.resolve("Vidmoly", "https://aniworld.to/r?t=vid2", "https://aniworld.to/")
        assertEquals("https://cdn.example/hls/fallback.m3u8?x=1", stream.url)
        assertEquals("https://vidmoly.net/embed-def456.html", stream.referer)
    }

    @Test
    fun vidmolyResolvesDirectEmbedUrl() = runBlocking {
        val page = """<script>var player = player.setup({ sources: [{ file: 'https://cdn.example/hls/direct.m3u8' }] });</script>"""
        Net.redirectTransport = { url ->
            when (url) {
                "https://vidmoly.biz/embed-direct.html" -> 200 to null
                else -> throw IllegalArgumentException("No redirect fixture for $url")
            }
        }
        Net.transport = { url ->
            when (url) {
                "https://vidmoly.biz/embed-direct.html" -> page
                else -> throw IllegalArgumentException("No fixture for $url")
            }
        }
        val stream = Extractors.resolve("Vidmoly", "https://vidmoly.biz/embed-direct.html", "https://aniworld.to/")
        assertEquals("https://cdn.example/hls/direct.m3u8", stream.url)
    }

    @Test
    fun ipv4AddressesComeFirst() {
        val v6a = java.net.InetAddress.getByName("2606:4700:3030::ac43:ac8b")
        val v4 = java.net.InetAddress.getByName("104.21.88.46")
        val v6b = java.net.InetAddress.getByName("2606:4700:3032::6815:582e")
        assertEquals(listOf(v4, v6a, v6b), Net.ipv4First(listOf(v6a, v4, v6b)))
    }

    @Test
    fun filemoonUsesEmbedPlaybackFlow() = runBlocking {
        val parts = filemoonParts()
        val version = 17
        val key = parts[version - 1] + parts[parts.size - version]
        assertEquals(32, key.size)
        val iv = ByteArray(12) { (it + 5).toByte() }
        val sourceUrl = "https://cdn.example/hls/master.m3u8?t=abc&s=1"
        val plain = """{"sources":[{"quality":"x","label":"1080p","height":1080,"url":"$sourceUrl"}]}"""
            .replace("&", "\\u0026")
        var attestBody = ""
        var detailsHeaders: Map<String, String> = emptyMap()
        var settingsHeaders: Map<String, String> = emptyMap()
        var playbackHeaders: Map<String, String> = emptyMap()
        mockFilemoon(
            playbackJson(parts, key, iv, plain, version),
            onAttest = { attestBody = it },
            onPlayback = { playbackHeaders = it },
            onApi = { url, headers ->
                if (url.endsWith("/details")) detailsHeaders = headers
                if (url.endsWith("/settings")) settingsHeaders = headers
            }
        )

        val stream = Extractors.resolve("Filemoon", filemoonLink, "https://aniworld.to/")
        assertEquals(sourceUrl, stream.url)
        assertEquals(filemoonFrame, stream.referer)
        assertEquals("https://frame.example", stream.headers["Origin"])
        assertTrue("user agent: ${stream.headers}", stream.headers["User-Agent"]?.contains("Windows") == true)
        assertEquals("aniworld.to", detailsHeaders["X-Embed-Origin"])
        assertEquals("https://aniworld.to/", detailsHeaders["X-Embed-Referer"])
        assertEquals(filemoonLink, detailsHeaders["X-Embed-Parent"])
        assertEquals("aniworld.to", settingsHeaders["X-Embed-Origin"])
        assertEquals("https://aniworld.to/", settingsHeaders["X-Embed-Referer"])
        assertTrue("attest body: $attestBody", attestBody.contains("\"challenge_id\":\"c1\""))
        assertTrue("attest body: $attestBody", attestBody.contains("\"public_key\""))
        assertTrue("attest body: $attestBody", attestBody.contains("\"signature\""))
        assertEquals(filemoonFrame, playbackHeaders["Referer"])
        assertEquals("https://frame.example", playbackHeaders["Origin"])
        assertEquals("aniworld.to", playbackHeaders["X-Embed-Origin"])
        assertEquals("https://aniworld.to/", playbackHeaders["X-Embed-Referer"])
        assertEquals(filemoonLink, playbackHeaders["X-Embed-Parent"])
        assertEquals("byse_viewer_id=v1; byse_device_id=d1", playbackHeaders["Cookie"])
    }

    @Test
    fun filemoonEmbedFlowUsesAllKeyPartsWithoutVersion() = runBlocking {
        val parts = listOf(
            ByteArray(16) { (it + 1).toByte() },
            ByteArray(16) { (it + 21).toByte() }
        )
        val key = parts[0] + parts[1]
        val iv = ByteArray(12) { (it + 9).toByte() }
        val plain = """{"sources":[{"height":1080,"url":"https://cdn.example/all.m3u8?x=1\u0026y=2"}]}"""
        mockFilemoon(playbackJson(parts, key, iv, plain, version = null))

        val stream = Extractors.resolve("Filemoon", "https://filemoon.to/e/abc123", "https://aniworld.to/")
        assertEquals("https://cdn.example/all.m3u8?x=1&y=2", stream.url)
        assertEquals(filemoonFrame, stream.referer)
        assertEquals("https://frame.example", stream.headers["Origin"])
    }
}
