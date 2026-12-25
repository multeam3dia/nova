package de.nova.player.pair

import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/** Finds a TV that waits for Nova data and uploads the backup encrypted. */
object PairClient {

    sealed interface Result {
        /** The TV accepted and imported the backup. */
        data object Sent : Result
        data class Failed(val message: String) : Result
    }

    /**
     * Listens for the TV beacon and then sends [bundle] encrypted. The phone
     * proves the code first; the TV proves it back in the final OK. The code
     * never travels in clear text. Blocking, so call it on an IO thread.
     * [cancelled] is checked while waiting for the beacon and before each
     * step of the upload, so "Abbrechen" stops the transfer.
     */
    fun send(
        bundle: String,
        code: String,
        onStatus: (String) -> Unit = {},
        timeoutMs: Long = 12_000L,
        cancelled: () -> Boolean = { false }
    ): Result {
        if (cancelled()) return Result.Failed("Abgebrochen.")
        if (!PairProtocol.isValidCode(code)) {
            return Result.Failed("Bitte den 16-stelligen Code vom TV eingeben.")
        }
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
                socket.soTimeout = PairProtocol.HANDSHAKE_TIMEOUT_MS.toInt()
                val handshakeDeadline = System.currentTimeMillis() +
                    PairProtocol.HANDSHAKE_TIMEOUT_MS
                val out = socket.getOutputStream()
                val input = socket.getInputStream()
                val keys = PairCrypto.newKeyPair()
                val clientPublic = keys.public.encoded
                val clientNonce = PairCrypto.randomBytes(PairCrypto.NONCE_BYTES)
                writeLine(out, PairProtocol.helloLine(clientPublic, clientNonce))
                if (cancelled()) return Result.Failed("Abgebrochen.")
                val challengeText = PairProtocol.readLine(input, deadlineAt = handshakeDeadline)
                if (PairProtocol.errorCode(challengeText) != null) {
                    return Result.Failed(statusMessage(challengeText))
                }
                val challenge = PairProtocol.parseChallenge(
                    challengeText ?: return Result.Failed("Der TV hat nicht geantwortet.")
                ) ?: return Result.Failed("Der TV hat unerwartet geantwortet.")
                val shared = PairCrypto.sharedSecret(keys.private, challenge.publicKey)
                    ?: return Result.Failed("Der TV hat unerwartet geantwortet.")
                val session = PairCrypto.session(
                    shared, code, clientNonce, challenge.nonce, clientPublic, challenge.publicKey
                )
                if (cancelled()) return Result.Failed("Abgebrochen.")
                onStatus("Übertrage verschlüsselt …")
                val sealed = PairCrypto.encrypt(session.encKey, session.aad, bytes)
                if (cancelled()) return Result.Failed("Abgebrochen.")
                writeLine(
                    out,
                    PairProtocol.sendLine(session.clientProof, sealed.iv, sealed.ciphertext.size)
                )
                out.write(sealed.ciphertext)
                out.flush()
                // The TV imports first, so the answer gets its own longer time.
                socket.soTimeout = PairProtocol.ANSWER_TIMEOUT_MS.toInt()
                val answerDeadline = System.currentTimeMillis() + PairProtocol.ANSWER_TIMEOUT_MS
                val answer = PairProtocol.readLine(input, deadlineAt = answerDeadline)
                val proof = PairProtocol.parseOk(answer)
                when {
                    proof != null && PairCrypto.sameBytes(session.serverProof, proof) ->
                        Result.Sent
                    proof != null -> Result.Failed("Der TV konnte nicht geprüft werden.")
                    else -> Result.Failed(statusMessage(answer))
                }
            }
        } catch (t: Throwable) {
            Result.Failed("Übertragung fehlgeschlagen. Bitte erneut versuchen.")
        }
    }

    private fun writeLine(output: OutputStream, line: String) {
        output.write((line + "\n").toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private data class Found(val port: Int, val address: InetAddress)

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
                    return Found(beacon.port, address)
                }
                null
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun statusMessage(line: String?): String {
        if (line == null) return "Der TV hat nicht geantwortet."
        return when (PairProtocol.errorCode(line)) {
            "CODE" -> "Der TV hat den Code abgelehnt. Bitte Code prüfen und neu starten."
            "SIZE" -> "Die Sicherung ist zu groß für den TV."
            "DATA" -> "Der TV konnte die Sicherung nicht lesen."
            "IMPORT" -> "Der TV konnte die Sicherung nicht übernehmen."
            else -> "Der TV hat die Übertragung abgelehnt."
        }
    }
}
