package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.ProgressEntry
import de.nova.player.tracking.MediaScope
import de.nova.player.tracking.PlaybackContext
import de.nova.player.tracking.PlaybackSignal
import de.nova.player.tracking.PlaybackStart
import de.nova.player.tracking.TrackingIntent
import de.nova.player.tracking.TrackingPlaybackReporter
import de.nova.player.tracking.TrackingPlan
import de.nova.player.tracking.TrackingRecorder
import de.nova.player.tracking.TrackingService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackingPlaybackTest {
    private val calls = mutableListOf<TrackingIntent>()
    private val recorder = TrackingRecorder(
        planForProfile = {
            TrackingPlan(
                true,
                mapOf(MediaScope.VIDEO to TrackingService.SIMKL),
                mapOf(MediaScope.VIDEO to setOf(TrackingService.SIMKL))
            )
        },
        playbackProgressForProfile = { true },
        enqueue = { _, _, intent -> calls += intent; true }
    )
    private val reporter = TrackingPlaybackReporter("p", recorder, now = { 1000L })
    private val ctx = PlaybackContext("/show", Kind.SERIES, "Show", SourceId.SERIENSTREAM, 1, 2, "/ep2")

    @Test fun startPauseAndStopUseCorrectSignalsAndPercents() = runBlocking {
        reporter.started(ctx)
        reporter.paused(ctx, 42_000L, 100_000L)
        reporter.stopped(ctx, 97_000L, 100_000L)
        val events = calls.map { it as TrackingIntent.Playback }
        assertEquals(
            listOf(PlaybackSignal.START, PlaybackSignal.PAUSE, PlaybackSignal.STOP),
            events.map { it.signal }
        )
        assertEquals(listOf(0, 42, 97), events.map { it.percent })
        assertEquals("/show", calls[0].titleKey)
    }

    @Test fun zeroOrUnknownDurationDoesNotCreatePauseOrStop() = runBlocking {
        reporter.started(ctx)
        reporter.paused(ctx, 10_000L, 0L)
        reporter.stopped(ctx, 10_000L, 0L)
        assertEquals(listOf(PlaybackSignal.START), calls.map { (it as TrackingIntent.Playback).signal })
    }

    @Test fun pauseAtOrAboveFinishedThresholdQueuesStop() = runBlocking {
        reporter.started(ctx)
        reporter.paused(ctx, 95_000L, 100_000L)
        assertEquals(
            listOf(PlaybackSignal.START, PlaybackSignal.STOP),
            calls.map { (it as TrackingIntent.Playback).signal }
        )
    }

    @Test fun localResumeWinsOverRemotePercent() {
        val local = ProgressEntry(
            "e", "t", "s", "u", "ANIWORLD", "ANIME",
            season = 1, number = 1, positionMs = 30_000L, durationMs = 100_000L
        )
        assertEquals(PlaybackStart.Local(30_000L), PlaybackStart.choose(local, 80))
    }

    @Test fun remotePercentUsedOnlyWithoutUsableLocalProgress() {
        assertEquals(PlaybackStart.Percent(40), PlaybackStart.choose(null, 40))
        assertEquals(PlaybackStart.Percent(40), PlaybackStart.choose(localAt(2_000L), 40))
        assertNull(PlaybackStart.choose(null, 0))
        assertNull(PlaybackStart.choose(localFinished(), 40))
        assertNull(PlaybackStart.choose(null, 120))
    }

    @Test fun remoteSeekTargetOnlyAppliesNearStart() {
        assertEquals(40_000L, PlaybackStart.remoteSeekMs(100_000L, 0.4f, 0L))
        assertEquals(40_000L, PlaybackStart.remoteSeekMs(100_000L, 0.4f, 999L))
        assertNull(PlaybackStart.remoteSeekMs(100_000L, 0.4f, 1_000L))
        assertNull(PlaybackStart.remoteSeekMs(0L, 0.4f, 0L))
        assertNull(PlaybackStart.remoteSeekMs(100_000L, 0.4f, -1L))
    }

    private fun localAt(ms: Long) = ProgressEntry(
        "e", "t", "s", "u", "ANIWORLD", "ANIME",
        season = 1, number = 1, positionMs = ms, durationMs = 100_000L
    )

    private fun localFinished() = ProgressEntry(
        "e", "t", "s", "u", "ANIWORLD", "ANIME",
        season = 1, number = 1, positionMs = 99_000L, durationMs = 100_000L
    )
}
