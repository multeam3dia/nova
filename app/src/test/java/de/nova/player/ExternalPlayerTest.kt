package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.Stream
import de.nova.player.player.ExternalPlayer
import de.nova.player.player.ExternalProbe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference

class ExternalPlayerTest {

    @Test
    fun titleUsesShowAndEpisodeForSeries() {
        assertEquals("Dark • S1 E2", ExternalPlayer.title("Dark", "Folge 2", Kind.SERIES, 1, 2))
        assertEquals("Frieren • S2 E12", ExternalPlayer.title("Frieren", "Folge 12", Kind.ANIME, 2, 12))
    }

    @Test
    fun titleKeepsMovieTitleAndFallsBack() {
        assertEquals("Heat", ExternalPlayer.title("Heat", "Heat", Kind.MOVIE, 0, 0))
        assertEquals("Heat", ExternalPlayer.title("", "Heat", Kind.MOVIE, 0, 0))
        assertEquals("Nova", ExternalPlayer.title(" ", "", Kind.MOVIE, 0, 0))
    }

    @Test
    fun headerExtrasUseBothFormats() {
        val stream = Stream(
            url = "https://video.example/file.mp4",
            referer = "https://page.example/",
            headers = mapOf("X-Token" to "abc")
        )
        val headers = ExternalPlayer.headersFor(stream)
        assertEquals(mapOf("Referer" to "https://page.example/", "X-Token" to "abc"), headers)
        assertEquals(
            listOf("Referer: https://page.example/", "X-Token: abc"),
            ExternalPlayer.headerLines(headers)
        )
        assertEquals(
            listOf("Referer", "https://page.example/", "X-Token", "abc"),
            ExternalPlayer.headerPairs(headers)
        )
    }

    @Test
    fun requestCarriesLinkTitleStartPositionAndHeaders() {
        val stream = Stream(
            url = "https://video.example/file.mp4",
            referer = "https://page.example/",
            headers = mapOf("X-Token" to "abc")
        )
        val request = ExternalPlayer.request(stream, "Dark • S1 E2", 123_456L)
        assertEquals("https://video.example/file.mp4", request.url)
        assertEquals("video/*", request.mimeType)
        assertEquals("Dark • S1 E2", request.title)
        assertEquals(123_456, request.positionMs)
        assertEquals(
            listOf("Referer: https://page.example/", "X-Token: abc"),
            request.headerLines
        )
        assertEquals(
            listOf("Referer", "https://page.example/", "X-Token", "abc"),
            request.headerPairs
        )
    }

    @Test
    fun requestClampsPositionAndSkipsMissingHeaders() {
        val stream = Stream("https://video.example/file.mp4", null, emptyMap())
        assertEquals(0, ExternalPlayer.request(stream, "Heat", -5L).positionMs)
        assertEquals(
            Int.MAX_VALUE,
            ExternalPlayer.request(stream, "Heat", Long.MAX_VALUE).positionMs
        )
        assertTrue(ExternalPlayer.request(stream, "Heat", 0L).headerLines.isEmpty())
        assertTrue(ExternalPlayer.request(stream, "Heat", 0L).headerPairs.isEmpty())
    }

    @Test
    fun shareRequestSendsOnlyLinkAndTitle() {
        val stream = Stream(
            url = "https://video.example/file.mp4",
            referer = "https://page.example/",
            headers = mapOf("X-Token" to "abc")
        )
        val request = ExternalPlayer.shareRequest(stream, "Dark • S1 E2")
        assertEquals("https://video.example/file.mp4", request.url)
        assertEquals("text/plain", request.mimeType)
        assertEquals("Dark • S1 E2", request.subject)
    }

    @Test
    fun probeClassifiesStatusCodes() {
        assertEquals(ExternalProbe.OK, ExternalProbe.of(200))
        assertEquals(ExternalProbe.OK, ExternalProbe.of(206))
        assertEquals(ExternalProbe.NEEDS_HEADERS, ExternalProbe.of(401))
        assertEquals(ExternalProbe.NEEDS_HEADERS, ExternalProbe.of(403))
        assertEquals(ExternalProbe.UNAVAILABLE, ExternalProbe.of(404))
        assertEquals(ExternalProbe.UNAVAILABLE, ExternalProbe.of(500))
    }

    @Test
    fun probeTreatsHtmlPageAsUnavailable() {
        assertEquals(ExternalProbe.UNAVAILABLE, ExternalProbe.of(200, "text/html; charset=utf-8"))
        assertEquals(ExternalProbe.OK, ExternalProbe.of(200, "application/vnd.apple.mpegurl"))
        assertEquals(ExternalProbe.OK, ExternalProbe.of(200, "video/mp4"))
        assertEquals(ExternalProbe.NEEDS_HEADERS, ExternalProbe.of(403, "text/html"))
    }

    @Test
    fun probeRequestsLikeVlcWithoutNovaHeaders() = runBlocking {
        val server = ServerSocket(0)
        val request = AtomicReference("")
        Thread {
            runCatching {
                server.accept().use { socket ->
                    request.set(readHeaders(socket))
                    writeResponse(socket, "200 OK", "ok")
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        try {
            val result = ExternalPlayer.probe("http://127.0.0.1:${server.localPort}/video")
            assertEquals(ExternalProbe.OK, result)
            val sent = request.get()
            assertTrue(sent, sent.startsWith("GET /video "))
            assertTrue(sent, sent.contains("User-Agent: ${ExternalPlayer.VLC_USER_AGENT}"))
            assertFalse(sent, sent.contains("Referer", ignoreCase = true))
            assertFalse(sent, sent.contains("Cookie", ignoreCase = true))
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun probeReportsMissingHeaders() = runBlocking {
        val server = ServerSocket(0)
        Thread {
            runCatching {
                server.accept().use { socket ->
                    readHeaders(socket)
                    writeResponse(socket, "403 Forbidden", "no")
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        try {
            val result = ExternalPlayer.probe("http://127.0.0.1:${server.localPort}/video")
            assertEquals(ExternalProbe.NEEDS_HEADERS, result)
            assertTrue(ExternalPlayer.hint(result).contains("Kopfzeilen"))
        } finally {
            runCatching { server.close() }
        }
    }

    @Test
    fun probeReportsFailedLink() = runBlocking {
        val server = ServerSocket(0)
        Thread {
            runCatching {
                server.accept().use { socket ->
                    readHeaders(socket)
                    writeResponse(socket, "500 Internal Server Error", "no")
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        try {
            val result = ExternalPlayer.probe("http://127.0.0.1:${server.localPort}/video")
            assertEquals(ExternalProbe.UNAVAILABLE, result)
            assertTrue(ExternalPlayer.hint(result).contains("Kopfzeilen"))
        } finally {
            runCatching { server.close() }
        }
    }

    private fun readHeaders(socket: java.net.Socket): String {
        socket.soTimeout = 5_000
        val input = socket.getInputStream().bufferedReader()
        val text = StringBuilder()
        while (true) {
            val line = input.readLine() ?: break
            text.append(line).append('\n')
            if (line.isEmpty()) break
        }
        return text.toString()
    }

    private fun writeResponse(socket: java.net.Socket, status: String, body: String) {
        val bytes = body.toByteArray()
        val out = socket.getOutputStream()
        val head = "HTTP/1.1 $status\r\nContent-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.write(bytes)
        out.flush()
    }
}
