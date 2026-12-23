package de.nova.player.pair

import de.nova.player.data.BackupLogic
import de.nova.player.data.LibraryBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException

/**
 * Waits on the TV for the backup of a phone in the same WLAN. The server has
 * one job: accept one valid upload with the shown one-time code and hand the
 * parsed backup to [onImport]. The UDP beacon lets the phone find the TV
 * without typing the address or the code.
 */
class PairHost(
    private val code: String,
    private val onImport: suspend (LibraryBackup) -> String,
    private val onDone: (message: String, ok: Boolean) -> Unit
) {
    @Volatile
    private var stopped = false
    @Volatile
    private var server: ServerSocket? = null
    @Volatile
    private var beacon: DatagramSocket? = null
    @Volatile
    private var clientSocket: Socket? = null

    /** Stops the server, the beacon and an open upload, e.g. when the screen is left. */
    fun stop() {
        stopped = true
        runCatching { server?.close() }
        runCatching { beacon?.close() }
        runCatching { clientSocket?.close() }
    }

    suspend fun serve() = withContext(Dispatchers.IO) {
        val socket = openServer()
        if (socket == null) {
            onDone("Kein freier Port im WLAN gefunden.", false)
            return@withContext
        }
        server = socket
        val port = socket.localPort
        coroutineScope {
            val beaconJob = launch(Dispatchers.IO) { sendBeacons(port) }
            try {
                val deadline = System.currentTimeMillis() + PairProtocol.SESSION_TIMEOUT_MS
                var requests = 0
                while (!stopped && System.currentTimeMillis() < deadline &&
                    requests < PairProtocol.MAX_REQUESTS
                ) {
                    val incoming = try {
                        socket.accept()
                    } catch (e: SocketTimeoutException) {
                        continue
                    } catch (e: SocketException) {
                        break
                    }
                    requests++
                    val outcome = handle(incoming)
                    if (outcome != null) {
                        if (!stopped) onDone(outcome.message, true)
                        break
                    }
                }
                if (!stopped) {
                    if (requests >= PairProtocol.MAX_REQUESTS) {
                        onDone("Zu viele Versuche. Bitte neu starten.", false)
                    } else if (System.currentTimeMillis() >= deadline) {
                        onDone("Zeit abgelaufen. Bitte neu starten.", false)
                    }
                }
            } finally {
                beaconJob.cancel()
                stop()
            }
        }
    }

    private fun openServer(): ServerSocket? {
        for (offset in 0 until PairProtocol.PORT_TRIES) {
            val port = PairProtocol.PORT + offset
            val socket = ServerSocket()
            try {
                // The address stays free for a restart right after this one.
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(port))
                socket.soTimeout = 1000
                return socket
            } catch (t: Throwable) {
                runCatching { socket.close() }
            }
        }
        return null
    }

    private suspend fun sendBeacons(port: Int) {
        val text = PairProtocol.beaconText(code, port).toByteArray(Charsets.UTF_8)
        val targets = broadcastAddresses()
        try {
            DatagramSocket().use { udp ->
                beacon = udp
                udp.broadcast = true
                while (!stopped) {
                    for (address in targets) {
                        runCatching {
                            udp.send(
                                DatagramPacket(
                                    text,
                                    text.size,
                                    address,
                                    PairProtocol.DISCOVERY_PORT
                                )
                            )
                        }
                    }
                    delay(PairProtocol.BEACON_INTERVAL_MS)
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            // Without a beacon the phone finds no TV. The TV stays open and
            // shows the code; nothing crashes.
        } finally {
            beacon = null
        }
    }

    private fun broadcastAddresses(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .forEach { nif ->
                    nif.interfaceAddresses.forEach { address ->
                        address.broadcast?.let { out += it }
                    }
                }
        }
        runCatching { out += InetAddress.getByName("255.255.255.255") }
        return out.toList()
    }

    private data class Outcome(val message: String)

    /** Handles one request. Returns the result only for an accepted upload. */
    private suspend fun handle(client: Socket): Outcome? {
        if (stopped) return null
        clientSocket = client
        try {
            client.soTimeout = 5000
            val input = client.getInputStream()
            val output = client.getOutputStream()
            val head = readHead(input)
            if (head == null) {
                respond(output, 400, "Bad Request", "Ungültige Anfrage.")
                return null
            }
            val parts = head.first().split(" ")
            if (parts.size < 3) {
                respond(output, 400, "Bad Request", "Ungültige Anfrage.")
                return null
            }
            if (parts[0] != "POST") {
                respond(output, 405, "Method Not Allowed", "Nur POST.")
                return null
            }
            val givenCode = PairProtocol.targetCode(parts[1])
            if (givenCode == null || !PairProtocol.codeMatches(code, givenCode)) {
                respond(output, 403, "Forbidden", "Falscher Code.")
                return null
            }
            val length = head.drop(1)
                .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.toIntOrNull()
            if (length == null || length <= 0) {
                respond(output, 411, "Length Required", "Länge fehlt.")
                return null
            }
            if (length > PairProtocol.MAX_BUNDLE_BYTES) {
                respond(output, 413, "Payload Too Large", "Die Sicherung ist zu groß.")
                return null
            }
            val body = readBody(input, length)
            if (body == null) {
                respond(output, 400, "Bad Request", "Übertragung unvollständig.")
                return null
            }
            val backup = BackupLogic.parse(String(body, Charsets.UTF_8))
            if (backup == null) {
                respond(output, 400, "Bad Request", "Keine gültige Sicherung.")
                return null
            }
            val message = try {
                onImport(backup)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                respond(output, 500, "Internal Server Error", "Übernahme fehlgeschlagen.")
                return null
            }
            respond(output, 200, "OK", "OK")
            return Outcome(message)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            // A broken client must not stop the server.
            return null
        } finally {
            if (clientSocket === client) clientSocket = null
            runCatching { client.close() }
        }
    }

    /** Reads the request head up to the empty line. Null when it is too big. */
    private fun readHead(input: InputStream): List<String>? {
        val out = ByteArrayOutputStream()
        var state = 0
        while (out.size() < PairProtocol.MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) return null
            out.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code ->
                    return out.toString("UTF-8").trimEnd('\r', '\n').split("\r\n")
                b == '\r'.code -> 1
                else -> 0
            }
        }
        return null
    }

    private fun readBody(input: InputStream, length: Int): ByteArray? {
        val data = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(data, read, length - read)
            if (count <= 0) return null
            read += count
        }
        return data
    }

    private fun respond(output: OutputStream, status: Int, reason: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        runCatching {
            output.write(head.toByteArray(Charsets.US_ASCII))
            output.write(bytes)
            output.flush()
        }
    }
}
