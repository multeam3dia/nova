package de.nova.player.pair

import de.nova.player.data.BackupLogic
import de.nova.player.data.LibraryBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
 * parsed backup to [onImport]. The code is never sent over the network. The
 * phone proves it first; only then does the TV send its own proof back with
 * the final OK. The backup travels encrypted.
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
        val text = PairProtocol.beaconText(port).toByteArray(Charsets.UTF_8)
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
            client.soTimeout = PairProtocol.HANDSHAKE_TIMEOUT_MS.toInt()
            val handshakeDeadline = System.currentTimeMillis() +
                PairProtocol.HANDSHAKE_TIMEOUT_MS
            val input = client.getInputStream()
            val output = client.getOutputStream()
            val hello = PairProtocol.parseHello(
                PairProtocol.readLine(input, deadlineAt = handshakeDeadline)
                    ?: return fail(output, "BAD")
            ) ?: return fail(output, "BAD")
            val keys = PairCrypto.newKeyPair()
            val serverPublic = keys.public.encoded
            val serverNonce = PairCrypto.randomBytes(PairCrypto.NONCE_BYTES)
            val shared = PairCrypto.sharedSecret(keys.private, hello.publicKey)
                ?: return fail(output, "BAD")
            val session = PairCrypto.session(
                shared, code, hello.nonce, serverNonce, hello.publicKey, serverPublic
            )
            writeLine(output, PairProtocol.challengeLine(serverPublic, serverNonce))
            val send = PairProtocol.parseSend(
                PairProtocol.readLine(input, deadlineAt = handshakeDeadline)
                    ?: return fail(output, "BAD")
            ) ?: return fail(output, "BAD")
            if (!PairCrypto.sameBytes(session.clientProof, send.proof)) {
                return fail(output, "CODE")
            }
            val maxCipher = PairProtocol.MAX_BUNDLE_BYTES + PairCrypto.TAG_BYTES
            if (send.length <= PairCrypto.TAG_BYTES || send.length > maxCipher) {
                return fail(output, "SIZE")
            }
            // The upload may be slow; it gets its own longer deadline.
            client.soTimeout = PairProtocol.BODY_IDLE_TIMEOUT_MS
            val bodyDeadline = System.currentTimeMillis() + PairProtocol.UPLOAD_TIMEOUT_MS
            val ciphertext = readBody(input, send.length, bodyDeadline)
                ?: return fail(output, "BAD")
            val plain = PairCrypto.decrypt(session.encKey, send.iv, session.aad, ciphertext)
                ?: return fail(output, "DATA")
            val backup = BackupLogic.parse(String(plain, Charsets.UTF_8))
                ?: return fail(output, "DATA")
            val message = try {
                onImport(backup)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                return fail(output, "IMPORT")
            }
            writeLine(output, PairProtocol.okLine(session.serverProof))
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

    private fun fail(output: OutputStream, error: String): Outcome? {
        writeLine(output, PairProtocol.errorLine(error))
        return null
    }

    private fun writeLine(output: OutputStream, line: String) {
        runCatching {
            output.write((line + "\n").toByteArray(Charsets.US_ASCII))
            output.flush()
        }
    }

    private fun readBody(input: InputStream, length: Int, deadlineAt: Long): ByteArray? {
        val data = ByteArray(length)
        var read = 0
        while (read < length) {
            if (System.currentTimeMillis() > deadlineAt) return null
            val count = input.read(data, read, length - read)
            if (count <= 0) return null
            read += count
        }
        return data
    }

}
