package de.nova.player

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.metadata.ServiceEpisode
import de.nova.player.tracking.MediaKey
import de.nova.player.tracking.PlaybackSignal
import de.nova.player.tracking.RemoteItem
import de.nova.player.tracking.RemoteSnapshot
import de.nova.player.tracking.ServiceReport
import de.nova.player.tracking.TrackKind
import de.nova.player.tracking.TrackingCodec
import de.nova.player.tracking.TrackingIds
import de.nova.player.tracking.TrackingService
import de.nova.player.tracking.TrackingIntent
import de.nova.player.tracking.TrackingOutboxPolicy
import de.nova.player.tracking.TrackingState
import de.nova.player.tracking.WatchStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackingPersistenceTest {
    private fun watch(id: String, n: Int = 0) = TrackingIntent.Watch(
        titleKey = "show", kind = Kind.SERIES, title = "Show", source = SourceId.ANIWORLD,
        season = 1, number = 1, episodeKey = "ep-$n", eventId = id, at = 100L + n
    )

    private fun pause(id: String, percent: Int) = TrackingIntent.Playback(
        titleKey = "show", kind = Kind.SERIES, title = "Show", source = SourceId.ANIWORLD,
        season = 1, number = 1, episodeKey = "ep-1", eventId = id, at = 200L,
        signal = PlaybackSignal.PAUSE, percent = percent
    )

    @Test fun retryDelayDoublesAndCapsAtSixHours() {
        assertEquals(60_000L, TrackingOutboxPolicy.retryDelayMs(0))
        assertEquals(120_000L, TrackingOutboxPolicy.retryDelayMs(1))
        assertEquals(21_600_000L, TrackingOutboxPolicy.retryDelayMs(20))
    }

    @Test fun watchAndUnwatchAreNeverCombined() {
        val watch = watch("w1")
        val unwatch = TrackingIntent.Unwatch("show", Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, "ep-1", "u1", 300L)
        val result = TrackingOutboxPolicy.apply(listOf(watch), unwatch)
        assertEquals(listOf(watch, unwatch), result)
    }

    @Test fun newerPauseReplacesOlderPauseForSameEpisode() {
        val result = TrackingOutboxPolicy.apply(listOf(pause("p1", 10)), pause("p2", 45))
        assertEquals(1, result.size)
        assertEquals(45, (result.single() as TrackingIntent.Playback).percent)
        assertEquals("p2", result.single().eventId)
    }

    @Test fun stopThenStartKeepsStopAndAppendsStart() {
        val stop = pause("s1", 100).copy(signal = PlaybackSignal.STOP)
        val start = pause("s2", 0).copy(signal = PlaybackSignal.START)
        assertEquals(listOf(stop, start), TrackingOutboxPolicy.apply(listOf(stop), start))
    }

    @Test fun stopThenPauseKeepsStopAndAppendsPause() {
        val stop = pause("s1", 100).copy(signal = PlaybackSignal.STOP)
        val next = pause("s2", 20)
        val result = TrackingOutboxPolicy.apply(listOf(stop), next)
        assertEquals(listOf(stop, next), result)
        assertNull(TrackingOutboxPolicy.coalesceKey(watch("w1")))
    }

    @Test fun stopStartStopKeepsOnlyNewestStopWithoutDuplicateIntentKey() {
        val stop = pause("s1", 100).copy(signal = PlaybackSignal.STOP)
        val start = pause("s2", 0).copy(signal = PlaybackSignal.START)
        val newStop = pause("s3", 100).copy(signal = PlaybackSignal.STOP, at = 300L)
        val pending = TrackingOutboxPolicy.apply(listOf(stop), start)
        val result = TrackingOutboxPolicy.apply(pending, newStop)
        assertEquals(listOf(newStop), result)
        assertEquals(1, result.map(TrackingOutboxPolicy::intentKey).distinct().size)
    }

    @Test fun repositoryCodecRoundTripsAllMediaKeyForms() {
        val state = TrackingState(
            watched = setOf(MediaKey.MOVIE, MediaKey(2, 4), MediaKey(null, 7)),
            resume = mapOf(MediaKey(1, 3) to 42),
            status = WatchStatus.WATCHING
        )
        assertEquals(state, TrackingCodec.decodeState(TrackingCodec.encodeState(state)))
        assertEquals(MediaKey(null, 7), MediaKey.parse("a:7"))
        assertEquals("s:2:e:4", MediaKey(2, 4).wire())
    }

    @Test fun remoteSnapshotCodecRoundTripsSimklIds() {
        val item = RemoteItem(
            remoteId = "simkl:show:11121", kind = TrackKind.SHOW,
            ids = TrackingIds(imdb = "tt0773262", tmdb = 1405, simkl = 11121),
            title = "Dexter", year = 2006, bucket = "title",
            watched = setOf(MediaKey(1, 1)),
            tvdbEpisodes = mapOf(MediaKey(null, 1) to ServiceEpisode(5, 1)),
            mappedTvdbSeasons = listOf(5),
            coveredSeasons = setOf(1, 5)
        )
        val snapshot = RemoteSnapshot(TrackingService.SIMKL, listOf(item), 1L)
        assertEquals(snapshot, TrackingCodec.decodeRemoteSnapshot(TrackingCodec.encodeRemoteSnapshot(snapshot)))
    }

    @Test fun reportCodecRoundTripsUnassignedCount() {
        val report = ServiceReport(
            "SIMKL", 1L, true, imported = 2, pushed = 3, failed = 0, unassigned = 4
        )
        assertEquals(report, TrackingCodec.decodeReport(TrackingCodec.encodeReport(report)))
    }

    @Test fun intentCodecRoundTripsAllVariants() {
        val watch = watch("w1")
        val unwatch = TrackingIntent.Unwatch("show", Kind.SERIES, "Show", SourceId.ANIWORLD, 1, 1, "ep-1", "u1", 300L)
        val playback = pause("p1", 45)
        val status = TrackingIntent.Status(
            titleKey = "show", kind = Kind.SERIES, title = "Show", source = SourceId.ANIWORLD,
            season = 1, number = 1, episodeKey = "ep-1", eventId = "st1", at = 400L,
            status = WatchStatus.COMPLETED
        )
        for (intent in listOf(watch, unwatch, playback, status)) {
            assertEquals(intent, TrackingCodec.decodeIntent(TrackingCodec.encodeIntent(intent)))
        }
    }

    @Test fun intentCodecKeepsHdFilmeFilmSource() {
        val url = "https://hdfilme.to/filme1/949-heat-stream"
        val watch = TrackingIntent.Watch("w-hf", Kind.MOVIE, "Heat", SourceId.HD_FILME, 0, 0, url, "w-hf", 500L)
        assertEquals(watch, TrackingCodec.decodeIntent(TrackingCodec.encodeIntent(watch)))
    }
}
