package de.nova.player.tracking

import kotlin.math.abs

data class ApplyAction(
    val key: MediaKey,
    val watched: Boolean? = null,
    val resumePercent: Int? = null,
    val clearResume: Boolean = false,
    val status: WatchStatus? = null,
    val applyStatus: Boolean = false
)

data class PushChange(
    val key: MediaKey,
    val watched: Boolean? = null,
    val resumePercent: Int? = null,
    val status: WatchStatus? = null
)

data class ImportMergeResult(
    val nextBase: TrackingState,
    val apply: List<ApplyAction>,
    val push: List<PushChange>,
    val conflicts: List<ConflictSpec>
)

data class TargetMergeResult(
    val push: List<PushChange>,
    val conflicts: List<ConflictSpec>,
    val nextBase: TrackingState,
    val canCommitBase: Boolean
)

object TrackingMerge {
    const val RESUME_EPSILON = 2

    private val STATUS_KEY = MediaKey.MOVIE

    fun merge(
        base: TrackingState,
        local: TrackingState,
        remote: TrackingState,
        service: TrackingService,
        titleKey: String,
        bucket: String
    ): ImportMergeResult {
        val apply = mutableListOf<ApplyAction>()
        val push = mutableListOf<PushChange>()
        val conflicts = mutableListOf<ConflictSpec>()
        val nextWatched = linkedSetOf<MediaKey>()
        val nextResume = linkedMapOf<MediaKey, Int>()

        val watchedKeys = (base.watched + local.watched + remote.watched).sortedBy { it.wire() }
        for (key in watchedKeys) {
            val b = key in base.watched
            val l = key in local.watched
            val r = key in remote.watched
            val next = when {
                l == r -> l
                l != b -> {
                    push += PushChange(key, watched = l)
                    l
                }
                else -> {
                    apply += ApplyAction(key, watched = r)
                    r
                }
            }
            if (next) nextWatched += key
        }

        val resumeKeys = (
            base.resume.keys + local.resume.keys + remote.resume.keys
            ).sortedBy { it.wire() }
        for (key in resumeKeys) {
            val b = base.resume[key]
            val l = local.resume[key]
            val r = remote.resume[key]
            if (key in local.watched && l == null) continue
            val localEqualsRemote = resumeEqual(l, r)
            val localEqualsBase = resumeEqual(l, b)
            val remoteEqualsBase = resumeEqual(r, b)
            val next = when {
                localEqualsRemote -> l
                !localEqualsBase && remoteEqualsBase -> {
                    if (l != null) push += PushChange(key, resumePercent = l)
                    l
                }
                localEqualsBase && !remoteEqualsBase -> {
                    if (r == null) apply += ApplyAction(key, clearResume = true)
                    else apply += ApplyAction(key, resumePercent = r)
                    r
                }
                else -> {
                    conflicts += conflict(
                        service, titleKey, bucket, key, MergeField.RESUME,
                        l?.toString().orEmpty(), r?.toString().orEmpty()
                    )
                    b
                }
            }
            if (next != null) nextResume[key] = next
        }

        val baseStatus = base.status
        val localStatus = local.status
        val remoteStatus = remote.status
        val nextStatus = when {
            localStatus == WatchStatus.UNKNOWN -> {
                if (remoteStatus != baseStatus) {
                    apply += ApplyAction(
                        STATUS_KEY,
                        status = remoteStatus,
                        applyStatus = true
                    )
                }
                remoteStatus
            }
            localStatus == remoteStatus -> localStatus
            localStatus != baseStatus && remoteStatus == baseStatus -> {
                push += PushChange(STATUS_KEY, status = localStatus)
                localStatus
            }
            remoteStatus != baseStatus && localStatus == baseStatus -> {
                apply += ApplyAction(
                    STATUS_KEY,
                    status = remoteStatus,
                    applyStatus = true
                )
                remoteStatus
            }
            else -> {
                conflicts += conflict(
                    service, titleKey, bucket, null, MergeField.STATUS,
                    localStatus.name, remoteStatus.name
                )
                baseStatus
            }
        }

        return ImportMergeResult(
            nextBase = TrackingState(nextWatched, nextResume, nextStatus),
            apply = apply.toList(),
            push = push.toList(),
            conflicts = conflicts.toList()
        )
    }

    fun mergeTarget(
        base: TrackingState,
        local: TrackingState,
        target: TrackingState,
        service: TrackingService,
        titleKey: String,
        bucket: String
    ): TargetMergeResult {
        val push = mutableListOf<PushChange>()
        val conflicts = mutableListOf<ConflictSpec>()
        val nextWatched = linkedSetOf<MediaKey>()
        val nextResume = linkedMapOf<MediaKey, Int>()

        val watchedKeys = (base.watched + local.watched + target.watched).sortedBy { it.wire() }
        for (key in watchedKeys) {
            val b = key in base.watched
            val l = key in local.watched
            val t = key in target.watched
            val next = when {
                t == l -> l
                t == b -> {
                    push += PushChange(key, watched = l)
                    l
                }
                else -> {
                    conflicts += conflict(
                        service, titleKey, bucket, key, MergeField.WATCHED,
                        l.toString(), t.toString()
                    )
                    b
                }
            }
            if (next) nextWatched += key
        }

        val resumeKeys = (
            base.resume.keys + local.resume.keys + target.resume.keys
            ).sortedBy { it.wire() }
        for (key in resumeKeys) {
            val b = base.resume[key]
            val l = local.resume[key]
            val t = target.resume[key]
            if (key in local.watched && l == null) continue
            val next = when {
                resumeEqual(l, t) -> l
                resumeEqual(t, b) -> {
                    if (l != null) push += PushChange(key, resumePercent = l)
                    l
                }
                else -> {
                    conflicts += conflict(
                        service, titleKey, bucket, key, MergeField.RESUME,
                        l?.toString().orEmpty(), t?.toString().orEmpty()
                    )
                    b
                }
            }
            if (next != null) nextResume[key] = next
        }

        val baseStatus = base.status
        val localStatus = local.status
        val targetStatus = target.status
        val nextStatus = when {
            localStatus == WatchStatus.UNKNOWN -> targetStatus
            targetStatus == localStatus -> localStatus
            targetStatus == baseStatus -> {
                push += PushChange(STATUS_KEY, status = localStatus)
                localStatus
            }
            else -> {
                conflicts += conflict(
                    service, titleKey, bucket, null, MergeField.STATUS,
                    localStatus.name, targetStatus.name
                )
                baseStatus
            }
        }

        return TargetMergeResult(
            push = push.toList(),
            conflicts = conflicts.toList(),
            nextBase = TrackingState(nextWatched, nextResume, nextStatus),
            canCommitBase = push.isEmpty() && conflicts.isEmpty()
        )
    }

    private fun resumeEqual(a: Int?, b: Int?): Boolean =
        if (a != null && b != null) abs(a - b) <= RESUME_EPSILON else a == b

    private fun conflict(
        service: TrackingService,
        titleKey: String,
        bucket: String,
        key: MediaKey?,
        field: MergeField,
        localValue: String,
        remoteValue: String
    ) = ConflictSpec(service, titleKey, bucket, key, field, localValue, remoteValue)
}
