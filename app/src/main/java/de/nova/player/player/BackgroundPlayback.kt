package de.nova.player.player

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager

/**
 * Rules for phone playback that keeps running while the screen is locked and
 * for the media controls in the notification and on the lock screen. A TV
 * never uses this path, so Fire TV stays unchanged.
 */
object BackgroundPlayback {
    const val CHANNEL_ID = "playback"
    const val NOTIFICATION_ID = 4202
    const val SEEK_STEP_MS = 10_000L

    enum class Action { REWIND, PLAY, PAUSE, FORWARD, NEXT }

    /** True when an ON_STOP must not pause the player. */
    fun continuesOnStop(isTv: Boolean, screenOn: Boolean, keyguardLocked: Boolean): Boolean =
        !isTv && (!screenOn || keyguardLocked)

    /** True on a phone when the screen is off or the lock screen is showing. */
    fun continuesOnStop(context: Context, isTv: Boolean): Boolean {
        if (isTv) return false
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val screenOn = power?.isInteractive ?: true
        val locked = keyguard?.isKeyguardLocked ?: false
        return continuesOnStop(isTv = false, screenOn = screenOn, keyguardLocked = locked)
    }

    /**
     * True when the CPU must stay awake: playing, loading the next episode, or
     * between players. While the user decides about a missing track, the phone
     * may sleep until the episode starts.
     */
    fun keepsCpuAwake(
        playingNow: Boolean,
        loadingNext: Boolean,
        playerMissing: Boolean,
        waitingForTrack: Boolean = false
    ): Boolean = playingNow || (!waitingForTrack && (loadingNext || playerMissing))

    /** Target of a seek by [deltaMs], kept inside the video when its length is known. */
    fun seekTarget(positionMs: Long, durationMs: Long, deltaMs: Long): Long {
        val target = (positionMs + deltaMs).coerceAtLeast(0L)
        return if (durationMs > 0L) target.coerceAtMost(durationMs) else target
    }

    /** Notification actions in order. The first three fit in the compact view. */
    fun actions(playing: Boolean, hasNext: Boolean): List<Action> = buildList {
        add(Action.REWIND)
        add(if (playing) Action.PAUSE else Action.PLAY)
        add(Action.FORWARD)
        if (hasNext) add(Action.NEXT)
    }

    /** Indexes for the compact notification view: rewind, play/pause, forward. */
    fun compactIndices(count: Int): IntArray = IntArray(minOf(3, count)) { it }

    /** Main line and second line for the media notification. */
    fun notificationText(showTitle: String, title: String): Pair<String, String> {
        val show = showTitle.trim()
        val episode = title.trim()
        val primary = show.ifBlank { episode }.ifBlank { "Nova" }
        val secondary = episode.takeIf { it.isNotBlank() && it != primary }.orEmpty()
        return primary to secondary
    }
}
