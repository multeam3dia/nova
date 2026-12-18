package de.nova.player.player

import de.nova.player.skip.SkipStamp
import de.nova.player.skip.SkipType
import kotlin.math.ceil

data class SkipSettings(
    val autoEnabled: Boolean = false,
    val countdownSeconds: Int = 5,
    val autoTypes: Set<SkipType> = SkipType.entries.toSet()
)

data class SkipUiState(
    val visible: Boolean,
    val stamp: SkipStamp?,
    val label: String,
    val countdownSeconds: Int?,
    val nextEpisode: Boolean,
    val fallback: Boolean
)

sealed interface SkipAction {
    data object None : SkipAction
    data class SeekTo(val positionMs: Long) : SkipAction
    data object NextEpisode : SkipAction
}

data class SkipSeek(val id: Int, val positionMs: Long)

class SkipController(
    private val settings: SkipSettings,
    private val now: () -> Long = System::currentTimeMillis,
    private val skipMarginMs: Long = 500L,
    private val nextEpisodeThresholdMs: Long = 20_000L
) {
    private var stamps: List<SkipStamp> = emptyList()
    private var fallback = false
    private var active: SkipStamp? = null
    private val declined = HashSet<SkipStamp>()
    private var deadlineMs: Long? = null
    private var pendingAuto: SkipAction? = null
    private var lastPositionMs = 0L
    private var lastDurationMs = 0L
    private var lastHasNext = false
    private var fallbackSkipped = false

    fun setStamps(stamps: List<SkipStamp>, fallback: Boolean) {
        this.stamps = stamps.sortedBy { it.startMs }
        this.fallback = fallback
        active = null
        declined.clear()
        deadlineMs = null
        pendingAuto = null
        fallbackSkipped = false
    }

    fun onPosition(positionMs: Long, durationMs: Long, hasNextEpisode: Boolean): SkipUiState {
        lastPositionMs = positionMs
        lastDurationMs = durationMs
        lastHasNext = hasNextEpisode
        if (fallback) {
            val show = SkipFallback.shouldShow(positionMs, fallbackSkipped)
            return SkipUiState(
                visible = show,
                stamp = null,
                label = if (show) "Überspringen" else "",
                countdownSeconds = null,
                nextEpisode = false,
                fallback = true
            )
        }
        declined.removeAll { positionMs >= it.endMs || positionMs < it.startMs - 1_000L }
        val found = stamps.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }
        if (found == null) {
            active = null
            deadlineMs = null
            pendingAuto = null
            return SkipUiState(false, null, "", null, false, false)
        }
        if (found != active) {
            active = found
            pendingAuto = null
            deadlineMs = null
            if (settings.autoEnabled && found.type in settings.autoTypes && found !in declined) {
                deadlineMs = now() + settings.countdownSeconds * 1000L
            }
        }
        var countdown: Int? = null
        val deadline = deadlineMs
        if (deadline != null && active == found) {
            val remaining = deadline - now()
            if (remaining <= 0L) {
                pendingAuto = actionFor(found)
                declined.add(found)
                deadlineMs = null
            } else {
                countdown = ceil(remaining / 1000.0).toInt().coerceAtLeast(1)
            }
        }
        val next = isNextEpisode(found)
        return SkipUiState(
            visible = true,
            stamp = found,
            label = if (next) "Nächste Folge" else labelFor(found.type),
            countdownSeconds = countdown,
            nextEpisode = next,
            fallback = false
        )
    }

    fun onSkipPressed(): SkipAction {
        if (fallback) {
            if (!SkipFallback.shouldShow(lastPositionMs, fallbackSkipped)) return SkipAction.None
            fallbackSkipped = true
            return SkipAction.SeekTo(SkipFallback.target(lastPositionMs))
        }
        val current = active ?: return SkipAction.None
        deadlineMs = null
        pendingAuto = null
        declined.add(current)
        return actionFor(current)
    }

    fun onUserInteraction() {
        val current = active ?: return
        if (deadlineMs != null || pendingAuto != null) {
            declined.add(current)
            deadlineMs = null
            pendingAuto = null
        }
    }

    fun onPause() = onUserInteraction()

    fun onSeek(positionMs: Long) {
        lastPositionMs = positionMs
        active = null
        deadlineMs = null
        pendingAuto = null
        declined.removeAll { positionMs < it.startMs - 1_000L }
    }

    fun consumeAutoAction(): SkipAction? {
        val action = pendingAuto
        pendingAuto = null
        return action
    }

    private fun isNextEpisode(stamp: SkipStamp): Boolean =
        lastHasNext && lastDurationMs > 0 && lastDurationMs - stamp.endMs < nextEpisodeThresholdMs

    private fun actionFor(stamp: SkipStamp): SkipAction =
        if (isNextEpisode(stamp)) SkipAction.NextEpisode
        else SkipAction.SeekTo(stamp.endMs + skipMarginMs)

    private fun labelFor(type: SkipType): String = when (type) {
        SkipType.INTRO -> "Intro überspringen"
        SkipType.RECAP -> "Rückblick überspringen"
        SkipType.OPENING -> "Opening überspringen"
        SkipType.ENDING -> "Abspann überspringen"
        SkipType.CREDITS -> "Credits überspringen"
        SkipType.PREVIEW -> "Vorschau überspringen"
        SkipType.MIXED_OPENING -> "Mixed Opening überspringen"
        SkipType.MIXED_ENDING -> "Mixed Ending überspringen"
    }
}
