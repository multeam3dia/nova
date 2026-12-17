package de.nova.player.data

/** Size choices for the subtitles in the player. The player gets the size in sp. */
object SubtitleOptions {

    const val DEFAULT = "Normal"
    const val DEFAULT_POSITION = "Unten"
    val sizes = listOf("Sehr klein", "Klein", "Normal", "Groß", "Sehr groß")
    val backgrounds = listOf("An", "Aus")
    val outlines = listOf("An", "Aus")
    val positions = listOf("Unten", "Mitte")

    fun sizeSp(name: String): Float = when (name) {
        "Sehr klein" -> 14f
        "Klein" -> 18f
        "Normal" -> 24f
        "Groß" -> 30f
        "Sehr groß" -> 38f
        else -> 24f
    }

    /** Bottom padding of the subtitle view: a little room or lifted to the middle. */
    fun bottomPadding(name: String): Float = if (name == "Mitte") 0.35f else 0.08f
}
