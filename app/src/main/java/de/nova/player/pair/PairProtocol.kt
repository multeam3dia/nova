package de.nova.player.pair

import de.nova.player.data.BackupLogic
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Random

/**
 * Rules for the local transfer between a phone and a TV. No Android types, so
 * the beacon format, the one-time code and the request check stay easy to test.
 */
object PairProtocol {
    /** First TCP port for the transfer. The next free port up to [PORT_TRIES] is used. */
    const val PORT = 8787
    const val PORT_TRIES = 20
    const val DISCOVERY_PORT = 47821
    const val BEACON_PREFIX = "NOVA-PAIR?"
    const val BEACON_INTERVAL_MS = 1500L
    const val SESSION_TIMEOUT_MS = 5L * 60L * 1000L
    const val MAX_HEADER_BYTES = 8 * 1024
    const val MAX_BUNDLE_BYTES = BackupLogic.MAX_BYTES
    const val MAX_REQUESTS = 20

    data class Beacon(val code: String, val port: Int)

    private val CODE = Regex("\\d{6}")

    /** A six digit code, the first digit is never zero. */
    fun newCode(random: Random = SecureRandom()): String =
        (100000 + random.nextInt(900000)).toString()

    fun isValidCode(code: String): Boolean = CODE.matches(code)

    /** Compares the shown code with the sent one without an early stop. */
    fun codeMatches(expected: String, given: String): Boolean {
        if (!isValidCode(expected) || !isValidCode(given)) return false
        return MessageDigest.isEqual(expected.toByteArray(), given.toByteArray())
    }

    fun beaconText(code: String, port: Int): String = "$BEACON_PREFIX$code:$port"

    /** Reads a beacon text. Returns null for anything else on the UDP port. */
    fun parseBeacon(text: String): Beacon? {
        val clean = text.trim()
        if (!clean.startsWith(BEACON_PREFIX)) return null
        val rest = clean.removePrefix(BEACON_PREFIX)
        val parts = rest.split(":")
        if (parts.size != 2) return null
        val code = parts[0]
        val port = parts[1].toIntOrNull() ?: return null
        if (!isValidCode(code) || port !in 1024..65535) return null
        return Beacon(code, port)
    }

    /**
     * Reads the code from the request target of the upload, e.g.
     * `/bundle?t=123456`. Only this path with a six digit code is accepted.
     */
    fun targetCode(target: String): String? {
        val clean = target.trim()
        val mark = clean.indexOf('?')
        if (mark <= 0) return null
        if (clean.substring(0, mark) != "/bundle") return null
        val params = clean.substring(mark + 1).split("&")
        val code = params.firstOrNull { it.startsWith("t=") }?.substring(2) ?: return null
        return code.takeIf { isValidCode(it) }
    }
}
