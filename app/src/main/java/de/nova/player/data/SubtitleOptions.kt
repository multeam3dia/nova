package de.nova.player.data

/** Size choices for the subtitles in the player. The player gets the size in sp. */
object SubtitleOptions {

    const val DEFAULT = "Normal"
    val sizes = listOf("Klein", "Normal", "Groß")
    val backgrounds = listOf("An", "Aus")

    fun sizeSp(name: String): Float = when (name) {
        "Klein" -> 18f
        "Groß" -> 30f
        else -> 24f
    }
}
