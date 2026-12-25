package de.nova.player

import de.nova.player.pair.PairCrypto
import de.nova.player.pair.PairProtocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.Random

class PairProtocolTest {

    @Test
    fun codeAlwaysHasSixteenDigitsAndNeverStartsWithZero() {
        val random = Random(42)
        repeat(50) {
            val code = PairProtocol.newCode(random)
            assertEquals(PairProtocol.CODE_LENGTH, code.length)
            assertEquals(16, code.length)
            assertTrue(PairProtocol.isValidCode(code))
            assertTrue(code[0] != '0')
        }
        assertFalse(PairProtocol.isValidCode("123456789012345"))
        assertFalse(PairProtocol.isValidCode("12345678901234567"))
        assertFalse(PairProtocol.isValidCode("123456789012345a"))
        assertFalse(PairProtocol.isValidCode(""))
    }

    @Test
    fun beaconRoundTripKeepsOnlyThePort() {
        val text = PairProtocol.beaconText(8790)
        assertEquals("NOVA-PAIR?2:8790", text)
        assertFalse(Regex("\\d{${PairProtocol.CODE_LENGTH}}").containsMatchIn(text))
        val beacon = PairProtocol.parseBeacon(text)
        assertNotNull(beacon)
        assertEquals(8790, beacon!!.port)
        assertEquals(beacon, PairProtocol.parseBeacon("  $text\r\n"))
    }

    @Test
    fun otherDatagramsOnThePortAreIgnored() {
        assertNull(PairProtocol.parseBeacon(""))
        assertNull(PairProtocol.parseBeacon("HIKARI-PAIR?2:8787"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?123456:8787"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?1:8787"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?2"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?2:80"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?2:8787:1"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?2:abcdef"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?2:99999"))
    }

    @Test
    fun encryptedProtocolLinesRoundTrip() {
        val publicKey = ByteArray(91) { it.toByte() }
        val nonce = ByteArray(PairCrypto.NONCE_BYTES) { (it + 1).toByte() }
        val proof = ByteArray(PairCrypto.PROOF_BYTES) { (it + 2).toByte() }
        val iv = ByteArray(PairCrypto.IV_BYTES) { (it + 3).toByte() }

        val hello = PairProtocol.parseHello(PairProtocol.helloLine(publicKey, nonce))
        assertNotNull(hello)
        assertArrayEquals(publicKey, hello!!.publicKey)
        assertArrayEquals(nonce, hello.nonce)

        val challenge = PairProtocol.parseChallenge(
            PairProtocol.challengeLine(publicKey, nonce)
        )
        assertNotNull(challenge)
        assertArrayEquals(publicKey, challenge!!.publicKey)
        assertArrayEquals(nonce, challenge.nonce)
        assertArrayEquals(proof, PairProtocol.parseOk(PairProtocol.okLine(proof)))

        val send = PairProtocol.parseSend(PairProtocol.sendLine(proof, iv, 1234))
        assertNotNull(send)
        assertArrayEquals(proof, send!!.proof)
        assertArrayEquals(iv, send.iv)
        assertEquals(1234, send.length)
    }

    @Test
    fun brokenProtocolLinesAreRejected() {
        val key = PairCrypto.hex(ByteArray(91) { it.toByte() })
        val nonce = PairCrypto.hex(ByteArray(PairCrypto.NONCE_BYTES))
        val proof = PairCrypto.hex(ByteArray(PairCrypto.PROOF_BYTES))
        val iv = PairCrypto.hex(ByteArray(PairCrypto.IV_BYTES))
        assertNull(PairProtocol.parseHello("NOVA2 HELLO $key"))
        assertNull(PairProtocol.parseHello("NOVA1 HELLO $key $nonce"))
        assertNull(PairProtocol.parseHello("NOVA2 HELLO $key ${nonce}00"))
        assertNull(PairProtocol.parseHello("NOVA2 HELLO xyz $nonce"))
        assertNull(PairProtocol.parseChallenge("NOVA2 CHALLENGE $key"))
        assertNull(PairProtocol.parseChallenge("NOVA2 CHALLENGE $key ${nonce}00"))
        assertNull(PairProtocol.parseChallenge("NOVA2 CHALLENGE $key $nonce zz"))
        assertNull(PairProtocol.parseOk("NOVA2 OK"))
        assertNull(PairProtocol.parseOk("NOVA2 OK zz"))
        assertNull(PairProtocol.parseOk(PairProtocol.errorLine("CODE")))
        assertNull(PairProtocol.parseSend("NOVA2 SEND $proof $iv"))
        assertNull(PairProtocol.parseSend("NOVA2 SEND $proof $iv 0"))
        assertNull(PairProtocol.parseSend("NOVA2 SEND $proof $iv abc"))
        assertNull(PairProtocol.parseSend("NOVA2 SEND $proof ${iv}00 12"))
        assertEquals("CODE", PairProtocol.errorCode(PairProtocol.errorLine("CODE")))
    }

    @Test
    fun readLineStopsAtNewlineAndRejectsLongLines() {
        val input = ByteArrayInputStream("NOVA2 OK\r\nrest".toByteArray(Charsets.US_ASCII))
        assertEquals("NOVA2 OK", PairProtocol.readLine(input))
        assertNull(PairProtocol.readLine(ByteArrayInputStream(ByteArray(100) { 'a'.code.toByte() }), 50))
        assertNull(PairProtocol.readLine(ByteArrayInputStream(ByteArray(0))))
        assertEquals("abcdef", PairProtocol.readLine(ByteArrayInputStream("abcdef\n".toByteArray()), 6))
        assertNull(
            PairProtocol.readLine(
                ByteArrayInputStream("NOVA2 OK\n".toByteArray(Charsets.US_ASCII)),
                deadlineAt = 1L
            )
        )
    }

    @Test
    fun challengeHasNoCodeProofBeforeTheClientProvesIt() {
        val publicKey = ByteArray(91) { it.toByte() }
        val nonce = ByteArray(PairCrypto.NONCE_BYTES) { it.toByte() }
        val line = PairProtocol.challengeLine(publicKey, nonce)
        assertEquals(4, line.split(" ").size)
        // An old peer that adds a proof is rejected, never read as a challenge.
        assertNull(
            PairProtocol.parseChallenge(line + " " + PairCrypto.hex(ByteArray(32)))
        )
    }

    @Test
    fun differentCodesGiveDifferentProofs() {
        val shared = ByteArray(32) { 7 }
        val nonceA = ByteArray(PairCrypto.NONCE_BYTES) { 1 }
        val nonceB = ByteArray(PairCrypto.NONCE_BYTES) { 2 }
        val keyA = ByteArray(91) { 3 }
        val keyB = ByteArray(91) { 4 }
        val right = PairCrypto.session(
            shared, "1234567890123456", nonceA, nonceB, keyA, keyB
        )
        val wrong = PairCrypto.session(
            shared, "1234567890123457", nonceA, nonceB, keyA, keyB
        )
        assertFalse(PairCrypto.sameBytes(right.clientProof, wrong.clientProof))
        assertFalse(PairCrypto.sameBytes(right.serverProof, wrong.serverProof))
        assertFalse(PairCrypto.sameBytes(right.encKey, wrong.encKey))
    }

    @Test
    fun bundleLimitMatchesTheBackupLimit() {
        assertEquals(de.nova.player.data.BackupLogic.MAX_BYTES, PairProtocol.MAX_BUNDLE_BYTES)
    }
}
