package de.nova.player.metadata

import de.nova.player.core.Kind
import java.text.NumberFormat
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

    fun formatCount(count: Int): String =
        NumberFormat.getIntegerInstance(Locale.GERMANY).format(count)

    /** One short value for the cover, for example "★ 8,3" or "★ 84 %". */
    fun coverBadge(ratings: TitleRatings?, metadataEnabled: Boolean, kind: Kind): String? {
        val r = ratings ?: return null
        if (metadataEnabled) {
            val value = when {
                kind == Kind.ANIME && r.anilist != null -> "${r.anilist} %"
                r.imdb != null && r.imdb.value > 0.0 -> formatScore(r.imdb.value)
                r.source != null -> formatScore(r.source)
                r.tmdb != null && r.tmdb.value > 0.0 -> formatScore(r.tmdb.value)
                else -> null
            }
            if (value != null) return "★ $value"
        }
        return r.source?.let { "★ ${formatScore(it)}" }
    }

    /** Rating line for the title page and the info dialog. TMDB only without IMDb and source rating. */
    fun detailLine(ratings: TitleRatings?, metadataEnabled: Boolean, kind: Kind): String {
        val r = ratings ?: return ""
        val parts = ArrayList<String>()
        if (metadataEnabled) {
            if (kind == Kind.ANIME && r.anilist != null) {
                parts.add("AniList ${r.anilist} %")
            } else if (r.imdb != null && r.imdb.value > 0.0) {
                addNamed(parts, "IMDb", r.imdb)
            } else if (r.source != null) {
                parts.add("★ ${formatScore(r.source)}")
            } else {
                addNamed(parts, "TMDB", r.tmdb)
            }
        }
        if (parts.isEmpty()) {
            r.source?.let { parts.add("★ ${formatScore(it)}") }
        }
        return parts.joinToString(" · ")
    }

    private fun addNamed(parts: MutableList<String>, name: String, value: RatingValue?) {
        if (value == null || value.value <= 0.0) return
        val count = value.count?.takeIf { it > 0 }?.let { " (${formatCount(it)})" }.orEmpty()
        parts.add("$name ${formatScore(value.value)}$count")
    }
}
