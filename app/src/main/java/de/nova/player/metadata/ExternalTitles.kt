package de.nova.player.metadata

/** One title from an external recommendation provider. */
data class ExternalTitle(
    val title: String,
    val year: Int? = null,
    val alternativeTitles: List<String> = emptyList()
)
