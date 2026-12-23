package de.nova.player.pair

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/** Finds a TV that waits for Nova data and uploads the backup text. */
object PairClient {

    sealed interface Result {
        /** The TV accepted and imported the backup. */
        data object Sent : Result
        data class Failed(val message: String) : Result
    }

    /**
     * Listens for the TV beacon and then sends [bundle] with the code. Blocking,
     * so call it on an IO thread. [cancelled] is checked while waiting for the
     * beacon and before the upload, so "Abbrechen" stops the transfer.
     */
    fun send(
        bundle: String,
        onStatus: (String) -> Unit = {},
        timeoutMs: Long = 12_000L,
        cancelled: () -> Boolean = { false }
    ): Result {
        if (cancelled()) return Result.Failed("Abgebrochen.")
        val bytes = bundle.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) return Result.Failed("Die Sicherung ist leer.")
        if (bytes.size > PairProtocol.MAX_BUNDLE_BYTES) {
            return Result.Failed("Die Sicherung ist zu groß für die Übertragung.")
        }
        onStatus("Suche TV im WLAN …")
        val found = discover(timeoutMs, cancelled)
        if (found == null) {
            return if (cancelled()) Result.Failed("Abgebrochen.")
            else Result.Failed("Kein TV gefunden. Ist dort Nova offen und im gleichen WLAN?")
        }
        if (cancelled()) return Result.Failed("Abgebrochen.")
        onStatus("Verbinde mit dem TV …")
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(found.address, found.port), 5000)
                if (cancelled()) return Result.Failed("Abgebrochen.")
                socket.soTimeout = 8000
                val out = socket.getOutputStream()
                val head = "POST /bundle?t=${found.code} HTTP/1.1\r\n" +
                    "Host: ${found.address.hostAddress}:${found.port}\r\n" +
                    "Content-Type: application/json; charset=utf-8\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(head.toByteArray(Charsets.US_ASCII))
                if (cancelled()) return Result.Failed("Abgebrochen.")
                out.write(bytes)
                out.flush()
                val line = readStatusLine(socket.getInputStream())
                if (line != null && line.contains(" 200 ")) {
                    Result.Sent
                } else {
                    Result.Failed(statusMessage(line))
                }
            }
        } catch (t: Throwable) {
            Result.Failed("Übertragung fehlgeschlagen. Bitte erneut versuchen.")
        }
    }

    private data class Found(val code: String, val port: Int, val address: InetAddress)

    private fun discover(timeoutMs: Long, cancelled: () -> Boolean): Found? {
        val buffer = ByteArray(256)
        val deadline = System.currentTimeMillis() + timeoutMs
        return try {
            DatagramSocket(null).use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(PairProtocol.DISCOVERY_PORT))
                while (System.currentTimeMillis() < deadline) {
                    if (cancelled()) return null
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0) break
                    socket.soTimeout = left.coerceAtMost(1000L).toInt()
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    val beacon = PairProtocol.parseBeacon(text) ?: continue
                    val address = packet.address ?: continue
                    if (address.isLoopbackAddress) continue
                    return Found(beacon.code, beacon.port, address)
                }
                null
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun readStatusLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (out.size() < 512) {
            val b = input.read()
            if (b < 0) break
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("US-ASCII").takeIf { it.isNotBlank() }
    }

    private fun statusMessage(line: String?): String = when {
        line == null -> "Der TV hat nicht geantwortet."
        line.contains(" 403 ") -> "Der TV hat den Code abgelehnt. Bitte neu starten."
        line.contains(" 413 ") -> "Die Sicherung ist zu groß für den TV."
        line.contains(" 400 ") -> "Der TV konnte die Sicherung nicht lesen."
        line.contains(" 500 ") -> "Der TV konnte die Sicherung nicht übernehmen."
        else -> "Der TV hat die Übertragung abgelehnt."
    }
}
