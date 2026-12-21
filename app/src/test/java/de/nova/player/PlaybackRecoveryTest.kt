package de.nova.player

import de.nova.player.core.Hoster
import de.nova.player.data.Diagnose
import de.nova.player.player.PlaybackRecovery
import de.nova.player.player.RecoveryAttempt
import de.nova.player.player.recoveryAttemptLine
import de.nova.player.player.recoveryExhaustedLine
import de.nova.player.player.recoveryFailedLine
import de.nova.player.player.recoverySuccessLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryTest {

    private fun hoster(name: String, track: String = "Deutsch") = Hoster(name, track, "token")

    @Test
    fun sameStreamIsRetriedOnlyOncePerLoadedStream() {
        val recovery = PlaybackRecovery()
        recovery.startFresh(PlaybackRecovery.hosterKey(hoster("VOE")))
        assertTrue(recovery.takeSameStreamRetry())
        assertFalse(recovery.takeSameStreamRetry())

        recovery.startProvider(PlaybackRecovery.hosterKey(hoster("Byse")))
        assertTrue(recovery.takeSameStreamRetry())
        assertFalse(recovery.takeSameStreamRetry())
    }

    @Test
    fun nextProviderSkipsCurrentAndTriedProviders() {
        val recovery = PlaybackRecovery()
        recovery.startFresh(PlaybackRecovery.hosterKey(hoster("VOE")))
        val candidates = listOf(hoster("VOE"), hoster("Byse"), hoster("Filemoon"))

        assertEquals("Byse", recovery.nextHoster(candidates)?.name)
        assertEquals("Filemoon", recovery.nextHoster(candidates)?.name)
        assertNull(recovery.nextHoster(candidates))
    }

    @Test
    fun providersThatFailedAtStartAreSkippedLater() {
        val recovery = PlaybackRecovery()
        val voe = hoster("VOE")
        val byse = hoster("Byse")
        val filemoon = hoster("Filemoon")
        recovery.startFresh(
            PlaybackRecovery.hosterKey(byse),
            setOf(PlaybackRecovery.hosterKey(voe))
        )

        assertNull(recovery.nextHoster(listOf(voe, byse)))
        assertEquals("Filemoon", recovery.nextHoster(listOf(voe, byse, filemoon))?.name)
    }

    @Test
    fun failedProviderIsNotTriedAgain() {
        val recovery = PlaybackRecovery()
        recovery.startFresh(PlaybackRecovery.hosterKey(hoster("VOE")))
        val candidates = listOf(hoster("VOE"), hoster("Byse"), hoster("Filemoon"))

        assertEquals("Byse", recovery.nextHoster(candidates)?.name)
        // Byse failed during resolution, so the next call continues with Filemoon.
        assertEquals("Filemoon", recovery.nextHoster(candidates)?.name)
        assertNull(recovery.nextHoster(candidates))
    }

    @Test
    fun freshStartForgetsEarlierProvidersAndResetsAttemptNumbers() {
        val recovery = PlaybackRecovery()
        recovery.startFresh(PlaybackRecovery.hosterKey(hoster("VOE")))
        recovery.nextHoster(listOf(hoster("VOE"), hoster("Byse")))
        recovery.recordAttempt("gleicher Stream", "VOE", "Deutsch", 1000, "Test")

        recovery.startFresh(PlaybackRecovery.hosterKey(hoster("VOE")))
        val first = recovery.recordAttempt("gleicher Stream", "VOE", "Deutsch", 1000, "Test")
        assertEquals(1, first.number)
        assertEquals("Byse", recovery.nextHoster(listOf(hoster("VOE"), hoster("Byse")))?.name)
    }

    @Test
    fun attemptsAreNumberedAndKeepTheLastPosition() {
        val recovery = PlaybackRecovery()
        val first = recovery.recordAttempt(
            PlaybackRecovery.SAME_STREAM,
            "VOE",
            "Deutsch",
            125_000,
            "Netzwerk- oder Quellenfehler"
        )
        val second = recovery.recordAttempt(
            PlaybackRecovery.NEXT_PROVIDER,
            "Byse",
            "Deutsch",
            -10,
            "Netzwerk- oder Quellenfehler"
        )

        assertEquals(1, first.number)
        assertEquals(125_000L, first.positionMs)
        assertEquals(2, second.number)
        assertEquals(0L, second.positionMs)
    }

    @Test
    fun logLinesNameAttemptTargetReasonAndPosition() {
        val attempt = RecoveryAttempt(
            1,
            PlaybackRecovery.SAME_STREAM,
            "VOE",
            "Deutsch",
            42_000,
            "Netzwerkverbindung fehlgeschlagen"
        )
        val start = recoveryAttemptLine(attempt)
        val failed = recoveryFailedLine(attempt, "Netzwerkverbindung fehlgeschlagen")
        val success = recoverySuccessLine(attempt)
        val exhausted = recoveryExhaustedLine("Zeitüberschreitung", "Deutsch")

        assertTrue(start.contains("Versuch=1"))
        assertTrue(start.contains("Ziel=gleicher Stream"))
        assertTrue(start.contains("Hoster=VOE"))
        assertTrue(start.contains("Grund=Netzwerkverbindung fehlgeschlagen"))
        assertTrue(start.contains("Position=42000 ms"))
        assertTrue(failed.contains("fehlgeschlagen"))
        assertTrue(failed.contains("Grund=Netzwerkverbindung fehlgeschlagen"))
        assertTrue(success.contains("erfolgreich"))
        assertTrue(exhausted.contains("kein weiterer Anbieter"))
        assertTrue(exhausted.contains("Grund=Zeitüberschreitung"))
    }

    @Test
    fun recoveryLogLinesSurviveTheLogFilter() {
        val attempt = RecoveryAttempt(
            2,
            PlaybackRecovery.NEXT_PROVIDER,
            "Byse",
            "Deutsch",
            120_000,
            "Ungültiger HTTP-Status"
        )
        val lines = listOf(
            recoveryAttemptLine(attempt),
            recoveryFailedLine(attempt, "Anbieter konnte nicht geladen werden"),
            recoverySuccessLine(attempt),
            recoveryExhaustedLine("Ungültiger HTTP-Status", "Deutsch")
        )
        for (line in lines) {
            val scrubbed = Diagnose.scrub(line)
            assertFalse(scrubbed.contains("[verborgen]"))
            assertEquals(line, scrubbed)
        }
    }
}
