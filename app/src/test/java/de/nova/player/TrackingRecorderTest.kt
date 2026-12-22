package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.LibraryChange
import de.nova.player.data.ProgressEntry
import de.nova.player.data.WriteSource
import de.nova.player.tracking.MediaScope
import de.nova.player.tracking.PlaybackEvent
import de.nova.player.tracking.PlaybackSignal
import de.nova.player.tracking.TrackingIntent
import de.nova.player.tracking.TrackingPlan
import de.nova.player.tracking.TrackingRecorder
import de.nova.player.tracking.TrackingService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingRecorderTest {
    private val calls = mutableListOf<TrackingIntent>()
    private var active = true
    private var playback = true
    private var queued = 0
    private val recorder = TrackingRecorder(
        planForProfile = {
            if (active) TrackingPlan(
                active = true,
                importSource = mapOf(MediaScope.VIDEO to TrackingService.SIMKL, MediaScope.ANIME to TrackingService.MAL),
                pushTargets = mapOf(
                    MediaScope.VIDEO to setOf(TrackingService.SIMKL),
                    MediaScope.ANIME to setOf(TrackingService.MAL, TrackingService.SIMKL)
                )
            ) else TrackingPlan()
        },
        playbackProgressForProfile = { playback },
        enqueue = { _, _, intent -> calls += intent; true },
        onQueued = { queued++ },
        now = { 1000L },
        newId = { "id-1" }
    )

    private fun entry(key: String, url: String, finished: Boolean) = ProgressEntry(
        key = key, title = "Folge", showTitle = "Serie", url = url, source = SourceId.ANIWORLD.name,
        kind = Kind.ANIME.name, season = 1, number = 1,
        positionMs = if (finished) 1L else 1000L, durationMs = if (finished) 1L else 100_000L
    )

    @Test fun trackingOffQueuesNothing() = runBlocking {
        active = false
        recorder.onLibraryChange("p", LibraryChange(WriteSource.MANUAL, saved = listOf(entry("e", "/e", true))))
        assertTrue(calls.isEmpty())
        assertEquals(0, queued)
    }

    @Test fun manualFinishedAnimeSaveQueuesWatch() = runBlocking {
        recorder.onLibraryChange("p", LibraryChange(WriteSource.MANUAL, saved = listOf(entry("e", "/e", true))))
        val intent = calls.single() as TrackingIntent.Watch
        assertEquals("e", intent.episodeKey)
        assertEquals(Kind.ANIME, intent.kind)
        assertEquals(1, queued)
    }

    @Test fun removedUnfinishedEntryDoesNotSendUnwatch() = runBlocking {
        recorder.onLibraryChange("p", LibraryChange(WriteSource.MANUAL, removed = listOf(entry("e", "/e", false))))
        assertTrue(calls.isEmpty())
    }

    @Test fun removedWatchedEntryQueuesUnwatch() = runBlocking {
        recorder.onLibraryChange("p", LibraryChange(WriteSource.MANUAL, removed = listOf(entry("e", "/e", true))))
        assertTrue(calls.single() is TrackingIntent.Unwatch)
    }

    @Test fun playbackOriginIsIgnoredAndDisabledProgressStillQueuesStop() = runBlocking {
        recorder.onLibraryChange("p", LibraryChange(WriteSource.PLAYBACK, saved = listOf(entry("e", "/e", true))))
        assertTrue(calls.isEmpty())
        playback = false
        val ctx = PlaybackEvent("/t", Kind.ANIME, "T", SourceId.ANIWORLD, 1, 1, "/e", PlaybackSignal.PAUSE, 40, 1L)
        recorder.onPlayback("p", ctx)
        assertTrue(calls.isEmpty())
        recorder.onPlayback("p", ctx.copy(signal = PlaybackSignal.STOP, percent = 100))
        assertEquals(PlaybackSignal.STOP, (calls.single() as TrackingIntent.Playback).signal)
    }
}
