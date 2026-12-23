package de.nova.player.tracking

data class TrackerCapabilities(
    val kinds: Set<TrackKind>,
    val status: Boolean,
    val resume: Boolean
)

enum class PushStatus { OK, DUPLICATE, AUTH, RATE_LIMIT, RETRY, NOT_FOUND, INVALID }

data class PushOutcome(
    val status: PushStatus,
    val retryAfterMs: Long? = null,
    val message: String? = null
)

sealed interface PushCommand {
    val ref: RemoteRef

    data class Watched(
        override val ref: RemoteRef,
        val key: MediaKey,
        val watchedAt: Long,
        val count: Int? = null
    ) : PushCommand

    data class Unwatched(
        override val ref: RemoteRef,
        val key: MediaKey
    ) : PushCommand

    data class Playback(
        override val ref: RemoteRef,
        val key: MediaKey,
        val signal: PlaybackSignal,
        val percent: Int,
        val watched: Boolean
    ) : PushCommand

    data class Status(
        override val ref: RemoteRef,
        val status: WatchStatus
    ) : PushCommand
}

/** Result of a live check of one title. A null item means: not in the user's library. */
data class TitleRefresh(val item: RemoteItem?)

interface TrackerProvider {
    val service: TrackingService
    val capabilities: TrackerCapabilities

    suspend fun pull(auth: TrackerAuth): RemoteSnapshot
    suspend fun push(auth: TrackerAuth, commands: List<PushCommand>): List<PushOutcome>
    suspend fun search(auth: TrackerAuth, query: String, kind: TrackKind): List<RemoteItem>

    /** Null when the service has no single-title lookup. */
    suspend fun refreshTitle(
        auth: TrackerAuth,
        title: TrackingTitle,
        kind: TrackKind
    ): TitleRefresh? = null
}

class TrackingApiException(
    val status: Int,
    val retryAfterSeconds: Long? = null,
    message: String
) : Exception(message)
