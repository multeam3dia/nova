package de.nova.player.pair

import de.nova.player.data.BackupLogic
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.SecureRandom
import java.util.Random

/**
 * Rules for the local transfer between a phone and a TV. No Android types, so
 * the beacon format, the lines of the encrypted protocol and the one-time code
 * stay easy to test. The code never leaves the device in clear text. Only the
 * phone proves the code first; the TV proves it back in the final OK.
 */
object PairProtocol {
    /** First TCP port for the transfer. The next free port up to [PORT_TRIES] is used. */
    const val PORT = 8787
    const val PORT_TRIES = 20
    const val DISCOVERY_PORT = 47821
    const val VERSION = 2
    const val BEACON_PREFIX = "NOVA-PAIR?"
    const val BEACON_INTERVAL_MS = 1500L
    const val SESSION_TIMEOUT_MS = 5L * 60L * 1000L
    const val HANDSHAKE_TIMEOUT_MS = 15_000L
    const val UPLOAD_TIMEOUT_MS = 120_000L
    const val BODY_IDLE_TIMEOUT_MS = 30_000
    const val ANSWER_TIMEOUT_MS = 60_000L
    /** 16 digits: an offline search from a captured proof is not practical. */
    const val CODE_LENGTH = 16
    const val MAX_LINE_BYTES = 2048
    const val MAX_PUBLIC_KEY_BYTES = 512
    const val MAX_BUNDLE_BYTES = BackupLogic.MAX_BYTES
    const val MAX_REQUESTS = 20

    data class Beacon(val port: Int)

    data class Hello(val publicKey: ByteArray, val nonce: ByteArray)

    data class Challenge(val publicKey: ByteArray, val nonce: ByteArray)

    data class Send(val proof: ByteArray, val iv: ByteArray, val length: Int)

    private val CODE = Regex("\\d{$CODE_LENGTH}")

    /** A 16 digit code, the first digit is never zero. */
    fun newCode(random: Random = SecureRandom()): String = buildString {
        append(1 + random.nextInt(9))
        repeat(CODE_LENGTH - 1) { append(random.nextInt(10)) }
    }

    fun isValidCode(code: String): Boolean = CODE.matches(code)

    /** The beacon names only the protocol version and the port, never the code. */
    fun beaconText(port: Int): String = "$BEACON_PREFIX$VERSION:$port"

    /** Reads a beacon text. Returns null for anything else on the UDP port. */
    fun parseBeacon(text: String): Beacon? {
        val clean = text.trim()
        if (!clean.startsWith(BEACON_PREFIX)) return null
        val rest = clean.removePrefix(BEACON_PREFIX)
        val parts = rest.split(":")
        if (parts.size != 2) return null
        if (parts[0].toIntOrNull() != VERSION) return null
        val port = parts[1].toIntOrNull() ?: return null
        if (port !in 1024..65535) return null
        return Beacon(port)
    }

    fun helloLine(publicKey: ByteArray, nonce: ByteArray): String =
        "NOVA2 HELLO ${PairCrypto.hex(publicKey)} ${PairCrypto.hex(nonce)}"

    fun parseHello(line: String): Hello? {
        val parts = line.split(" ")
        if (parts.size != 4 || parts[0] != "NOVA2" || parts[1] != "HELLO") return null
        val publicKey = validKey(parts[2]) ?: return null
        val nonce = PairCrypto.unhex(parts[3]) ?: return null
        if (nonce.size != PairCrypto.NONCE_BYTES) return null
        return Hello(publicKey, nonce)
    }

    /** The challenge names the TV key and nonce only, never a code proof. */
    fun challengeLine(publicKey: ByteArray, nonce: ByteArray): String =
        "NOVA2 CHALLENGE ${PairCrypto.hex(publicKey)} ${PairCrypto.hex(nonce)}"

    fun parseChallenge(line: String): Challenge? {
        val parts = line.split(" ")
        if (parts.size != 4 || parts[0] != "NOVA2" || parts[1] != "CHALLENGE") return null
        val publicKey = validKey(parts[2]) ?: return null
        val nonce = PairCrypto.unhex(parts[3]) ?: return null
        if (nonce.size != PairCrypto.NONCE_BYTES) return null
        return Challenge(publicKey, nonce)
    }

    fun sendLine(proof: ByteArray, iv: ByteArray, length: Int): String =
        "NOVA2 SEND ${PairCrypto.hex(proof)} ${PairCrypto.hex(iv)} $length"

    fun parseSend(line: String): Send? {
        val parts = line.split(" ")
        if (parts.size != 5 || parts[0] != "NOVA2" || parts[1] != "SEND") return null
        val proof = PairCrypto.unhex(parts[2]) ?: return null
        val iv = PairCrypto.unhex(parts[3]) ?: return null
        val length = parts[4].toIntOrNull() ?: return null
        if (proof.size != PairCrypto.PROOF_BYTES || iv.size != PairCrypto.IV_BYTES) return null
        if (length <= 0) return null
        return Send(proof, iv, length)
    }

    /** Final line after the TV verified the phone and imported the backup. */
    fun okLine(proof: ByteArray): String = "NOVA2 OK ${PairCrypto.hex(proof)}"

    fun parseOk(line: String?): ByteArray? {
        val parts = line?.trim()?.split(" ") ?: return null
        if (parts.size != 3 || parts[0] != "NOVA2" || parts[1] != "OK") return null
        val proof = PairCrypto.unhex(parts[2]) ?: return null
        return proof.takeIf { it.size == PairCrypto.PROOF_BYTES }
    }

    fun errorLine(code: String): String = "NOVA2 ERR $code"

    fun errorCode(line: String?): String? {
        val parts = line?.trim()?.split(" ") ?: return null
        if (parts.size != 3 || parts[0] != "NOVA2" || parts[1] != "ERR") return null
        return parts[2]
    }

    /**
     * Reads one protocol line. Returns null for a closed stream, a line that is
     * longer than [maxBytes] and a read that passes [deadlineAt], so a slow
     * peer cannot hold a session open forever.
     */
    fun readLine(
        input: InputStream,
        maxBytes: Int = MAX_LINE_BYTES,
        deadlineAt: Long = Long.MAX_VALUE
    ): String? {
        val out = ByteArrayOutputStream()
        while (out.size() <= maxBytes) {
            if (System.currentTimeMillis() > deadlineAt) return null
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return out.toString("US-ASCII").trimEnd('\r')
            out.write(b)
        }
        return null
    }

    private fun validKey(text: String): ByteArray? {
        val key = PairCrypto.unhex(text) ?: return null
        if (key.isEmpty() || key.size > MAX_PUBLIC_KEY_BYTES) return null
        return key
    }
}
