package de.nova.player.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout

/**
 * Aspect ratio choices for the player, like in Streamflix. The button in the
 * player controls cycles through the entries. [scaleX] and [scaleY] stretch the
 * video surface on top of the Media3 resize mode.
 */
@androidx.annotation.OptIn(UnstableApi::class)
enum class PlayerResize(
    val label: String,
    val resizeMode: Int,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f
) {
    FIT("An Bildschirm anpassen", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    FILL("Ausdehnen", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    ZOOM("Zoomen", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    ZOOM_43("Zoom für 4:3", AspectRatioFrameLayout.RESIZE_MODE_FIT, scaleX = 1.33f),
    STRETCH_VERTICAL("Vertikal strecken", AspectRatioFrameLayout.RESIZE_MODE_FIT, scaleY = 1.25f),
    SUPER_ZOOM("Super-Zoom", AspectRatioFrameLayout.RESIZE_MODE_FIT, scaleX = 1.5f, scaleY = 1.5f);

    fun next(options: List<PlayerResize> = entries): PlayerResize {
        val index = options.indexOf(this)
        return options[(index + 1) % options.size]
    }

    companion object {
        /** The TV keeps the SurfaceView and only uses the three resize modes. */
        val tvModes = listOf(FIT, FILL, ZOOM)

        fun parse(name: String?): PlayerResize =
            entries.firstOrNull { it.name == name } ?: FIT
    }
}
