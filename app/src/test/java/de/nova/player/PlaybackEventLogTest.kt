package de.nova.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import de.nova.player.data.Diagnose
import de.nova.player.player.pauseReasonLabel
import de.nova.player.player.playbackBufferEndLine
import de.nova.player.player.playbackBufferStartLine
import de.nova.player.player.playbackCauseChain
import de.nova.player.player.playbackErrorLine
import de.nova.player.player.playbackHeldLine
import de.nova.player.player.playbackPauseLine
import de.nova.player.player.playbackResumeLine
import de.nova.player.player.playbackStateLabel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackEventLogTest {

    @Test
    fun pauseReasonsHaveClearNames() {
        assertTrue(
            pauseReasonLabel(Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .contains("Benutzer")
        )
        assertTrue(
            pauseReasonLabel(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
                .contains("Audio-Fokus")
        )
        assertTrue(
            pauseReasonLabel(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
                .contains("Audio-Ausgang")
        )
        assertTrue(
            pauseReasonLabel(Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
                .contains("Fernbedienung")
        )
        assertTrue(pauseReasonLabel(999).contains("unbekannt (999)"))
    }

    @Test
    fun playbackStatesHaveNames() {
        assertTrue(playbackStateLabel(Player.STATE_IDLE) == "IDLE")
        assertTrue(playbackStateLabel(Player.STATE_BUFFERING) == "BUFFERING")
        assertTrue(playbackStateLabel(Player.STATE_READY) == "READY")
        assertTrue(playbackStateLabel(Player.STATE_ENDED) == "ENDED")
        assertTrue(playbackStateLabel(999).contains("unbekannt (999)"))
    }

    @Test
    fun pauseAndResumeLinesContainReasonAndPosition() {
        val pause = playbackPauseLine(
            Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            123_456L,
            600_000L,
            Player.STATE_READY
        )
        assertTrue(pause.startsWith("Wiedergabe pausiert: Grund=Benutzer"))
        assertTrue(pause.contains("Position=123456 ms"))
        assertTrue(pause.contains("Dauer=600000 ms"))
        assertTrue(pause.contains("Zustand=READY"))
        assertFalse(Diagnose.scrub(pause).contains("[verborgen]"))

        val resume = playbackResumeLine(
            Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            124_000L,
            600_000L,
            Player.STATE_READY
        )
        assertTrue(resume.startsWith("Wiedergabe fortgesetzt: Grund=Benutzer"))
    }

    @Test
    @Suppress("DEPRECATION")
    fun heldLineContainsSuppressionReason() {
        val line = playbackHeldLine(
            Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE,
            75_000L,
            600_000L,
            Player.STATE_READY
        )
        assertTrue(line.startsWith("Wiedergabe angehalten: Grund=Audio-Ausgang ungeeignet"))
        assertTrue(line.contains("Position=75000 ms"))
        assertTrue(line.contains("Zustand=READY"))
        assertFalse(Diagnose.scrub(line).contains("[verborgen]"))

        val focusLoss = playbackHeldLine(
            Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS,
            75_000L,
            600_000L,
            Player.STATE_READY
        )
        assertTrue(Diagnose.scrub(focusLoss).contains("Audio-Fokus vorübergehend verloren"))
    }

    @Test
    fun bufferLinesContainReasonAndDuration() {
        val start = playbackBufferStartLine(50_000L, 600_000L, true, Player.STATE_BUFFERING)
        assertTrue(start.startsWith("Puffer start: Grund=Warten auf Daten"))
        assertTrue(start.contains("Position=50000 ms"))
        assertTrue(start.contains("playWhenReady=true"))
        assertTrue(start.contains("Zustand=BUFFERING"))
        assertFalse(Diagnose.scrub(start).contains("[verborgen]"))

        val end = playbackBufferEndLine(
            positionMs = 50_000L,
            durationMs = 600_000L,
            playWhenReady = true,
            state = Player.STATE_READY,
            bufferedMs = 2_500L
        )
        assertTrue(end.startsWith("Puffer Ende: Grund=READY"))
        assertTrue(end.contains("Pufferzeit=2500 ms"))
    }

    @Test
    fun errorLineContainsCodeMessageCauseAndBufferState() {
        val error = PlaybackException(
            "Source error",
            IllegalStateException("boom"),
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        )
        val line = playbackErrorLine(
            error = error,
            positionMs = 222_000L,
            durationMs = 600_000L,
            state = Player.STATE_IDLE,
            playWhenReady = true,
            bufferedMs = 3_000L
        )
        assertTrue(line.contains("Grund=Netzwerk- oder Quellenfehler (Kennung 2000)"))
        assertTrue(line.contains("Source error"))
        assertTrue(line.contains("Ursache=IllegalStateException: boom"))
        assertTrue(line.contains("Position=222000 ms"))
        assertTrue(line.contains("Zustand=IDLE"))
        assertTrue(line.contains("Puffer=ja (seit 3000 ms)"))

        val scrubbed = Diagnose.scrub(line)
        assertFalse(scrubbed.contains("[verborgen]"))
        assertTrue(scrubbed.contains("Grund=Netzwerk- oder Quellenfehler (Kennung 2000)"))
        assertTrue(scrubbed.contains("Ursache=IllegalStateException: boom"))

        val plain = playbackErrorLine(
            PlaybackException("Ende", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED),
            0L,
            0L,
            Player.STATE_IDLE,
            true,
            null
        )
        assertTrue(plain.contains("Ursache=keine"))
        assertTrue(plain.contains("Puffer=nein"))
    }

    @Test
    fun allErrorReasonsSurviveTheLogFilter() {
        val codes = listOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_TIMEOUT,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_UNSPECIFIED,
            PlaybackException.CUSTOM_ERROR_CODE_BASE
        )
        for (code in codes) {
            val line = playbackErrorLine(
                PlaybackException("Test", null, code),
                1_000L,
                2_000L,
                Player.STATE_IDLE,
                true,
                null
            )
            val scrubbed = Diagnose.scrub(line)
            assertFalse("Fehlergrund wurde verborgen: $line -> $scrubbed", scrubbed.contains("[verborgen]"))
        }
    }

    @Test
    fun causeChainIsLimitedAndReadable() {
        val error = PlaybackException(
            "a",
            IllegalStateException("b", RuntimeException("c", Error("d", Exception("e")))),
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        )
        val chain = playbackCauseChain(error, limit = 2)
        assertTrue(chain.startsWith("IllegalStateException: b -> RuntimeException: c"))
        assertTrue(!chain.contains("Error: d"))
    }
}
