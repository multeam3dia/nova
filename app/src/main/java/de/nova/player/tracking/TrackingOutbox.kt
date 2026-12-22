package de.nova.player.tracking

import de.nova.player.core.Kind
import de.nova.player.core.SourceId

enum class PlaybackSignal { START, PAUSE, STOP }

enum class OutboxState { PENDING, SENT, FAILED, SKIPPED, NEEDS_BINDING }

enum class MergeField { WATCHED, RESUME, STATUS }

sealed interface TrackingIntent {
    val titleKey: String
    val kind: Kind
    val title: String
    val source: SourceId
    val season: Int
    val number: Int
    val episodeKey: String
    val eventId: String
    val at: Long

    data class Watch(
        override val titleKey: String,
        override val kind: Kind,
        override val title: String,
        override val source: SourceId,
        override val season: Int,
        override val number: Int,
        override val episodeKey: String,
        override val eventId: String,
        override val at: Long
    ) : TrackingIntent

    data class Unwatch(
        override val titleKey: String,
        override val kind: Kind,
        override val title: String,
        override val source: SourceId,
        override val season: Int,
        override val number: Int,
        override val episodeKey: String,
        override val eventId: String,
        override val at: Long
    ) : TrackingIntent

    data class Playback(
        override val titleKey: String,
        override val kind: Kind,
        override val title: String,
        override val source: SourceId,
        override val season: Int,
        override val number: Int,
        override val episodeKey: String,
        override val eventId: String,
        override val at: Long,
        val signal: PlaybackSignal,
        val percent: Int
    ) : TrackingIntent

    data class Status(
        override val titleKey: String,
        override val kind: Kind,
        override val title: String,
        override val source: SourceId,
        override val season: Int,
        override val number: Int,
        override val episodeKey: String,
        override val eventId: String,
        override val at: Long,
        val status: WatchStatus
    ) : TrackingIntent
}

data class TrackingBinding(
    val profile: String,
    val titleKey: String,
    val service: TrackingService,
    val bucket: String,
    val remoteId: String,
    val manual: Boolean,
    val numbering: String,
    val title: String,
    val updatedAt: Long,
    val kind: Kind? = null,
    val source: SourceId? = null,
    val remoteKind: TrackKind? = null,
    val remoteIds: TrackingIds? = null
)

data class TrackingOutboxRow(
    val id: Long,
    val profile: String,
    val service: TrackingService,
    val intent: TrackingIntent,
    val state: OutboxState,
    val attempts: Int,
    val nextAttemptAt: Long,
    val lastError: String?
)

data class TrackingConflict(
    val id: Long,
    val service: TrackingService,
    val titleKey: String,
    val bucket: String,
    val mediaKey: MediaKey?,
    val field: String,
    val localValue: String,
    val remoteValue: String,
    val resolvedAt: Long? = null
)

data class ConflictSpec(
    val service: TrackingService,
    val titleKey: String,
    val bucket: String,
    val key: MediaKey?,
    val field: MergeField,
    val localValue: String,
    val remoteValue: String
)

object TrackingOutboxPolicy {

    fun coalesceKey(intent: TrackingIntent): String? =
        (intent as? TrackingIntent.Playback)?.let { "${it.titleKey}\u0000${it.episodeKey}" }

    fun intentKey(intent: TrackingIntent): String = when (intent) {
        is TrackingIntent.Playback ->
            "playback:${intent.titleKey}:${intent.episodeKey}:${intent.signal.name}"
        else -> intent.eventId
    }

    fun apply(existing: List<TrackingIntent>, incoming: TrackingIntent): List<TrackingIntent> {
        val key = coalesceKey(incoming) ?: return existing + incoming
        val index = existing.indexOfLast { it is TrackingIntent.Playback && coalesceKey(it) == key }
        if (index < 0) return existing + incoming
        val last = existing[index] as TrackingIntent.Playback
        val next = incoming as TrackingIntent.Playback
        if (last.signal == PlaybackSignal.STOP &&
            (next.signal == PlaybackSignal.START || next.signal == PlaybackSignal.PAUSE)
        ) {
            return existing + incoming
        }
        val incomingKey = intentKey(incoming)
        return buildList {
            existing.forEachIndexed { i, item ->
                when {
                    i == index -> add(incoming)
                    item is TrackingIntent.Playback && intentKey(item) == incomingKey -> Unit
                    else -> add(item)
                }
            }
        }
    }

    fun retryDelayMs(attempt: Int): Long =
        minOf(60_000L shl attempt.coerceIn(0, 9), 21_600_000L)
}
