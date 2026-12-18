package de.nova.player.player

/** Reports only the first start of a playback, not pause and resume. */
class PlaybackStartGate {
    private var started = false

    fun onPlayingChanged(isPlaying: Boolean): Boolean {
        if (!isPlaying || started) return false
        started = true
        return true
    }
}
