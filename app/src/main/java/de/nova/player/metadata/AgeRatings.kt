package de.nova.player.metadata

import java.util.Locale

/** Reads, stores and shows age ratings such as "FSK 12" in one form. */
object AgeRatings {
    private val FSK = Regex("""(?i)\bFSK\s*[-:]?\s*(\d{1,2}|NA)\b""")
    private val GERMAN_NUMBER = Regex("""(?i)^(?:FSK|ab|freigegeben\s+ab)?\s*[-:]?\s*(\d{1,2})$""")
    private val LABEL = Regex("""^[A-Za-z0-9][A-Za-z0-9+ -]{0,11}$""")

    /** Reads an age rating from the source text, e.g. "FSK 12". Other text gives null. */
    fun fromSource(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = FSK.find(text) ?: return null
        return fsk(match.groupValues[1])
    }

    /**
     * Brings a provider value into the same form. German numbers become
     * "FSK n". Other short labels like "PG-13" stay as they are.
     */
    fun normalize(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        FSK.find(text)?.let { return fsk(it.groupValues[1]) }
        GERMAN_NUMBER.matchEntire(text)?.let { return fsk(it.groupValues[1]) }
        if (!LABEL.matches(text)) return null
        val upper = text.uppercase(Locale.ROOT)
        return if (upper == "NA" || upper == "N/A" || upper == "NR" || upper == "NOT RATED") {
            null
        } else text
    }

    private fun fsk(raw: String): String? {
        if (raw.equals("NA", ignoreCase = true)) return null
        val number = raw.toIntOrNull()?.takeIf { it in 0..21 } ?: return null
        return "FSK $number"
    }

    fun valid(value: String?): Boolean = !value.isNullOrBlank()

    /** True when an external age rating is usable. */
    fun hasExternal(ratings: TitleRatings?): Boolean {
        val r = ratings ?: return false
        return valid(r.imdbAge) || valid(r.tmdbAge)
    }

    /**
     * Age rating for title page and quick info. The rating of our own source
     * wins. External values only fill a gap while metadata is on.
     */
    fun display(ratings: TitleRatings?, metadataEnabled: Boolean): String? {
        val r = ratings ?: return null
        normalize(r.sourceAge)?.let { return it }
        if (!metadataEnabled) return null
        return normalize(r.imdbAge) ?: normalize(r.tmdbAge)
    }

    /** Cover badge text, for example "FSK 12". */
    fun coverBadge(ratings: TitleRatings?, metadataEnabled: Boolean): String? =
        display(ratings, metadataEnabled)

    /** Line for title page and info dialog, or an empty text. */
    fun detailLine(ratings: TitleRatings?, metadataEnabled: Boolean): String =
        display(ratings, metadataEnabled).orEmpty()
}
