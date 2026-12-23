package de.nova.player

import de.nova.player.pair.PairProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PairProtocolTest {

    @Test
    fun codeAlwaysHasSixDigitsAndNeverStartsWithZero() {
        val random = Random(42)
        repeat(50) {
            val code = PairProtocol.newCode(random)
            assertEquals(6, code.length)
            assertTrue(PairProtocol.isValidCode(code))
            assertTrue(code[0] != '0')
        }
        assertFalse(PairProtocol.isValidCode("12345"))
        assertFalse(PairProtocol.isValidCode("1234567"))
        assertFalse(PairProtocol.isValidCode("12a456"))
        assertFalse(PairProtocol.isValidCode(""))
    }

    @Test
    fun codeComparisonAcceptsOnlyTheSameValidCode() {
        assertTrue(PairProtocol.codeMatches("123456", "123456"))
        assertFalse(PairProtocol.codeMatches("123456", "123457"))
        assertFalse(PairProtocol.codeMatches("123456", "12345"))
        assertFalse(PairProtocol.codeMatches("12345", "123456"))
        assertFalse(PairProtocol.codeMatches("", ""))
    }

    @Test
    fun beaconRoundTripKeepsCodeAndPort() {
        val text = PairProtocol.beaconText("654321", 8790)
        val beacon = PairProtocol.parseBeacon(text)
        assertNotNull(beacon)
        assertEquals("654321", beacon!!.code)
        assertEquals(8790, beacon.port)
        assertEquals(beacon, PairProtocol.parseBeacon("  $text\r\n"))
    }

    @Test
    fun otherDatagramsOnThePortAreIgnored() {
        assertNull(PairProtocol.parseBeacon(""))
        assertNull(PairProtocol.parseBeacon("HIKARI-PAIR?123456"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?12345:8787"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?123456"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?123456:80"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?123456:8787:1"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?abcdef:8787"))
        assertNull(PairProtocol.parseBeacon("NOVA-PAIR?123456:99999"))
    }

    @Test
    fun targetAcceptsOnlyTheBundlePathWithACode() {
        assertEquals("123456", PairProtocol.targetCode("/bundle?t=123456"))
        assertEquals("123456", PairProtocol.targetCode("/bundle?x=1&t=123456"))
        assertNull(PairProtocol.targetCode("/bundle"))
        assertNull(PairProtocol.targetCode("/bundle?"))
        assertNull(PairProtocol.targetCode("/bundle?t="))
        assertNull(PairProtocol.targetCode("/bundle?t=12345"))
        assertNull(PairProtocol.targetCode("/bundle?t=abcdef"))
        assertNull(PairProtocol.targetCode("/other?t=123456"))
        assertNull(PairProtocol.targetCode("bundle?t=123456"))
        assertNull(PairProtocol.targetCode("/bundle?x=t=123456"))
    }

    @Test
    fun bundleLimitMatchesTheBackupLimit() {
        assertEquals(de.nova.player.data.BackupLogic.MAX_BYTES, PairProtocol.MAX_BUNDLE_BYTES)
    }
}
