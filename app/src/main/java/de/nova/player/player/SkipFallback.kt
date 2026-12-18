package de.nova.player.player

/** Generic jump button when no real skip segments are available. */
object SkipFallback {
    const val START_MS = 3_000L
    const val END_MS = 120_000L
    const val JUMP_MS = 85_000L

    fun shouldShow(positionMs: Long, alreadySkipped: Boolean): Boolean =
        !alreadySkipped && positionMs in START_MS..END_MS

    fun target(positionMs: Long): Long = positionMs + JUMP_MS
}
