package de.nova.player.data

import de.nova.player.core.Card
import de.nova.player.core.Details

/** Texts and timings for the quick info shown over a title in the lists. */
object TitleInfoLogic {
    /** How long a title keeps the focus before its info opens by itself. */
    const val FOCUS_DELAY_MS = 4_000L

    /**
     * How long the select button on a remote must be held. It is longer than
     * the 700 ms in MainActivity, so the release after a long press never
     * counts as a normal click too.
     */
    const val TV_HOLD_MS = 720L

    /** Full title of the details, or the list title while they are loading. */
    fun title(card: Card, details: Details?): String =
        details?.title?.takeIf { it.isNotBlank() } ?: card.title

    /** Year, rating and extra info, like the line on the title page. */
    fun meta(details: Details?): String = cleanList(
        listOfNotNull(details?.year, details?.rating, details?.extra)
    ).joinToString(" · ")

    /** Genres of the title, separated with commas. */
    fun genres(details: Details?): String =
        cleanList(details?.genres.orEmpty()).joinToString(", ")

    /** Cast of the title, one line. */
    fun cast(details: Details?): String =
        cleanList(details?.actors.orEmpty()).joinToString(", ")

    /** Directors of the title, one line. */
    fun directors(details: Details?): String =
        cleanList(details?.directors.orEmpty()).joinToString(", ")

    /** Poster of the details, with the list cover as fallback. */
    fun poster(card: Card, details: Details?): String? =
        details?.poster?.takeIf { it.isNotBlank() } ?: card.poster?.takeIf { it.isNotBlank() }

    private fun cleanList(values: List<String>): List<String> =
        values.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}
