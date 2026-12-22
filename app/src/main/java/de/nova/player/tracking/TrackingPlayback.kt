package de.nova.player.tracking

import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.LibraryLogic
import de.nova.player.data.ProgressEntry
import kotlin.math.roundToInt

data class PlaybackContext(
    val titleKey: String,
    val kind: Kind,
    val title: String,
    val source: SourceId,
    val season: Int,
    val number: Int,
    val episodeKey: String
)

sealed interface PlaybackStart {
    data class Local(val positionMs: Long) : PlaybackStart
    data class Percent(val percent: Int) : PlaybackStart

    companion object {
        fun choose(local: ProgressEntry?, remotePercent: Int?): PlaybackStart? {
            if (local != null) {
                if (local.finished) return null
                if (local.positionMs >= LibraryLogic.MIN_PROGRESS_MS) {
                    return Local(local.positionMs)
                }
            }
            return remotePercent?.takeIf { it in 1..93 }?.let(::Percent)
        }

        /** Returns the seek target only near the start; a late lookup must not override playback. */
        fun remoteSeekMs(durationMs: Long, percent: Float, currentPositionMs: Long): Long? {
            if (durationMs <= 0L || currentPositionMs !in 0 until 1_000L) return null
            return (durationMs * percent).toLong().coerceAtLeast(0L)
        }
    }
}

class TrackingPlaybackReporter(
    private val profile: String,
    private val recorder: TrackingRecorder,
    private val now: () -> Long = System::currentTimeMillis
) {
    suspend fun started(context: PlaybackContext) {
        send(context, PlaybackSignal.START, 0)
    }

    suspend fun paused(context: PlaybackContext, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L || positionMs <= 0L) return
        val percent = percent(positionMs, durationMs)
        send(context, if (percent >= 94) PlaybackSignal.STOP else PlaybackSignal.PAUSE, percent)
    }

    suspend fun stopped(context: PlaybackContext, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L) return
        send(context, PlaybackSignal.STOP, percent(positionMs, durationMs))
    }

    private suspend fun send(context: PlaybackContext, signal: PlaybackSignal, percent: Int) {
        recorder.onPlayback(
            profile,
            PlaybackEvent(
                titleKey = context.titleKey,
                kind = context.kind,
                title = context.title,
                source = context.source,
                season = context.season,
                number = context.number,
                episodeKey = context.episodeKey,
                signal = signal,
                percent = percent,
                at = now()
            )
        )
    }

    private fun percent(positionMs: Long, durationMs: Long): Int =
        ((positionMs.toDouble() / durationMs) * 100).roundToInt().coerceIn(0, 100)
}
