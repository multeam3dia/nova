package de.nova.player.metadata

import de.nova.player.core.Kind
import java.util.Locale

/** Formats ratings and picks the values that the title page and cover show. */
object RatingsLogic {
    /** Stored ratings stay valid this long, then they are fetched again. */
    const val TTL_MS = 12L * 60 * 60 * 1000

    private val SOURCE = Regex("""^(\d{1,2})(?:[.,](\d{1,2}))?\s*(?:/\s*10)?$""")

    /** Reads a numeric source rating like "7.5". Text like "FSK 12" gives null. */
    fun parseSource(raw: String?): Double? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = SOURCE.find(text) ?: return null
        val value = (match.groupValues[1] + "." + match.groupValues[2].ifBlank { "0" })
            .toDoubleOrNull() ?: return null
        return value.takeIf { it in 0.1..10.0 }
    }

    fun hasExternal(ratings: TitleRatings?): Boolean =
        ratings != null && (ratings.imdb != null || ratings.tmdb != null || ratings.anilist != null)

    fun formatScore(value: Double): String = String.format(Locale.GERMANY, "%.1f", value)

    /**
     * One value from 0 to 10 for cover and detail line. The rating of our own
     * source wins. External values only fill a gap while metadata is on.
     */
    private fun displayValue(ratings: TitleRatings?, metadataEnabled: Boolean, kind: Kind): Double? {
        val r = ratings ?: return null
        r.source?.let { return it }
        if (!metadataEnabled) return null
        return when {
            kind == Kind.ANIME && r.anilist != null && r.anilist > 0 -> r.anilist / 10.0
            r.imdb != null && r.imdb.value > 0.0 -> r.imdb.value
            r.tmdb != null && r.tmdb.value > 0.0 -> r.tmdb.value
            else -> null
        }
    }

    /** One short value for the cover, for example "★ 8,3". */
    fun coverBadge(ratings: TitleRatings?, metadataEnabled: Boolean, kind: Kind): String? =
        displayValue(ratings, metadataEnabled, kind)?.let { "★ ${formatScore(it)}" }

    /** Rating line for the title page and the info dialog, for example "★ 8,3". */
    fun detailLine(ratings: TitleRatings?, metadataEnabled: Boolean, kind: Kind): String =
        coverBadge(ratings, metadataEnabled, kind).orEmpty()
}
