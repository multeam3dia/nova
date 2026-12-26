package de.nova.player

import de.nova.player.player.BackgroundPlayback
import de.nova.player.player.BackgroundPlayback.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundPlaybackTest {
    @Test
    fun phoneKeepsPlayingWhileScreenIsOffOrLocked() {
        assertTrue(BackgroundPlayback.continuesOnStop(isTv = false, screenOn = false, keyguardLocked = false))
        assertTrue(BackgroundPlayback.continuesOnStop(isTv = false, screenOn = true, keyguardLocked = true))
    }

    @Test
    fun phonePausesWhenLeavingWithUnlockedScreen() {
        assertFalse(BackgroundPlayback.continuesOnStop(isTv = false, screenOn = true, keyguardLocked = false))
    }

    @Test
    fun tvNeverUsesBackgroundPlayback() {
        assertFalse(BackgroundPlayback.continuesOnStop(isTv = true, screenOn = false, keyguardLocked = true))
        assertFalse(BackgroundPlayback.continuesOnStop(isTv = true, screenOn = true, keyguardLocked = false))
    }

    @Test
    fun cpuStaysAwakeWhileNextEpisodeLoadsAfterTheEnd() {
        assertTrue(
            BackgroundPlayback.keepsCpuAwake(
                playingNow = false,
                loadingNext = true,
                playerMissing = false
            )
        )
    }

    @Test
    fun cpuStaysAwakeWhilePlayingOrBetweenPlayers() {
        assertTrue(
            BackgroundPlayback.keepsCpuAwake(
                playingNow = true,
                loadingNext = false,
                playerMissing = false
            )
        )
        assertTrue(
            BackgroundPlayback.keepsCpuAwake(
                playingNow = false,
                loadingNext = false,
                playerMissing = true
            )
        )
    }

    @Test
    fun cpuCanSleepAfterARealEndOrPause() {
        assertFalse(
            BackgroundPlayback.keepsCpuAwake(
                playingNow = false,
                loadingNext = false,
                playerMissing = false
            )
        )
    }

    @Test
    fun cpuCanSleepWhileMissingTrackWaitsForTheUser() {
        assertFalse(
            BackgroundPlayback.keepsCpuAwake(
                playingNow = false,
                loadingNext = true,
                playerMissing = true,
                waitingForTrack = true
            )
        )
        assertFalse(
            BackgroundPlayback.keepsCpuAwake(
                playingNow = false,
                loadingNext = false,
                playerMissing = true,
                waitingForTrack = true
            )
        )
    }

    @Test
    fun cpuStaysAwakeAgainAfterTheUserStartsTheEpisode() {
        assertTrue(
            BackgroundPlayback.keepsCpuAwake(
                playingNow = true,
                loadingNext = false,
                playerMissing = false,
                waitingForTrack = false
            )
        )
        assertTrue(
            BackgroundPlayback.keepsCpuAwake(
                playingNow = false,
                loadingNext = false,
                playerMissing = true,
                waitingForTrack = false
            )
        )
    }

    @Test
    fun seekStaysInsideTheVideo() {
        assertEquals(
            0L,
            BackgroundPlayback.seekTarget(positionMs = 3_000L, durationMs = 600_000L, deltaMs = -10_000L)
        )
        assertEquals(
            34_000L,
            BackgroundPlayback.seekTarget(positionMs = 24_000L, durationMs = 600_000L, deltaMs = 10_000L)
        )
        assertEquals(
            600_000L,
            BackgroundPlayback.seekTarget(positionMs = 595_000L, durationMs = 600_000L, deltaMs = 10_000L)
        )
    }

    @Test
    fun seekWithoutKnownDurationHasNoUpperLimit() {
        assertEquals(
            1_500_000L,
            BackgroundPlayback.seekTarget(positionMs = 1_490_000L, durationMs = 0L, deltaMs = 10_000L)
        )
        assertEquals(
            0L,
            BackgroundPlayback.seekTarget(positionMs = 0L, durationMs = 0L, deltaMs = -10_000L)
        )
    }

    @Test
    fun actionsShowPlayOrPauseAndOptionalNext() {
        assertEquals(
            listOf(Action.REWIND, Action.PLAY, Action.FORWARD),
            BackgroundPlayback.actions(playing = false, hasNext = false)
        )
        assertEquals(
            listOf(Action.REWIND, Action.PAUSE, Action.FORWARD),
            BackgroundPlayback.actions(playing = true, hasNext = false)
        )
        assertEquals(
            listOf(Action.REWIND, Action.PAUSE, Action.FORWARD, Action.NEXT),
            BackgroundPlayback.actions(playing = true, hasNext = true)
        )
    }

    @Test
    fun compactViewShowsRewindPlayPauseAndForward() {
        assertEquals(listOf(0, 1, 2), BackgroundPlayback.compactIndices(4).toList())
        assertEquals(listOf(0, 1, 2), BackgroundPlayback.compactIndices(3).toList())
    }

    @Test
    fun notificationShowsShowTitleAndEpisodeTitle() {
        assertEquals("Serie" to "Folge 1", BackgroundPlayback.notificationText("Serie", "Folge 1"))
        assertEquals("Film" to "", BackgroundPlayback.notificationText("Film", "Film"))
        assertEquals("Folge 1" to "", BackgroundPlayback.notificationText("", "Folge 1"))
        assertEquals("Nova" to "", BackgroundPlayback.notificationText(" ", ""))
    }
}
