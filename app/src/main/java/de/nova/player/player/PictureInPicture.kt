package de.nova.player.player

import kotlin.math.ceil

/**
 * Rules for picture-in-picture on phones. A TV has no PiP, so every check
 * keeps the TV path out of it and the app runs there as before.
 */
object PictureInPicture {
    /** Android accepts only aspect ratios in this range (1 / 2.39 to 2.39). */
    const val MIN_ASPECT_RATIO = 1f / 2.39f
    const val MAX_ASPECT_RATIO = 2.39f
    const val DEFAULT_ASPECT_RATIO = 16f / 9f

    /** Phones show PiP since Android 8.0. */
    const val MIN_SDK = 26

    /** Android 12 opens PiP by itself when the user leaves the app. */
    const val AUTO_ENTER_SDK = 31

    /** PiP needs a phone with the feature. A TV never uses PiP. */
    fun supported(sdk: Int, hasFeature: Boolean, isTv: Boolean): Boolean =
        sdk >= MIN_SDK && hasFeature && !isTv

    /** Android 12+ enters PiP on its own; older phones need the leave hint. */
    fun autoEnters(sdk: Int): Boolean = sdk >= AUTO_ENTER_SDK

    /** Video aspect ratio in the range Android accepts. */
    fun aspectRatio(width: Int, height: Int): Float {
        if (width <= 0 || height <= 0) return DEFAULT_ASPECT_RATIO
        return (width.toFloat() / height.toFloat())
            .coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
    }

    /**
     * Numerator of a fraction with [denominator] that stays inside the range
     * Android accepts. Rounds up, so the lower limit 1 / 2.39 is not missed.
     */
    fun aspectNumerator(aspectRatio: Float, denominator: Int): Int {
        val ratio = aspectRatio.coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
        val highest = (MAX_ASPECT_RATIO * denominator).toInt()
        return ceil(ratio * denominator).toInt().coerceIn(1, highest)
    }
}
