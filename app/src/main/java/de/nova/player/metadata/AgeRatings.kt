package de.nova.player.metadata

import java.util.Locale

/** Reads, stores and shows age ratings such as "FSK 12" in one form. */
object AgeRatings {
    private val FSK = Regex("""(?i)\bFSK\s*[-:]?\s*(\d{1,2}|NA)\b""")
    private val GERMAN_NUMBER = Regex("""(?i)^(?:FSK|ab|freigegeben\s+ab)?\s*[-:]?\s*(\d{1,2})$""")
    private val LABEL = Regex("""^[A-Za-z0-9][A-Za-z0-9+ -]{0,11}$""")
    private val SEPARATORS = Regex("""[\s_-]+""")
    private val FSK_LEVELS = intArrayOf(0, 6, 12, 16, 18)
    private val EMPTY_LABELS = setOf(
        "NA", "N/A", "NR", "NOTRATED", "UNRATED", "APPROVED", "PASSED", "UNKNOWN"
    )
    // Common foreign film and TV labels, mapped to the nearest German FSK level.
    private val FSK_BY_LABEL = mapOf(
        "G" to "FSK 0",
        "U" to "FSK 0",
        "TVY" to "FSK 0",
        "TVY7" to "FSK 0",
        "TVY7FV" to "FSK 0",
        "TVG" to "FSK 0",
        "PG" to "FSK 6",
        "TVPG" to "FSK 6",
        "PG13" to "FSK 12",
        "12A" to "FSK 12",
        "TV14" to "FSK 12",
        "R" to "FSK 16",
        "TVMA" to "FSK 16",
        "NC17" to "FSK 18",
        "R18" to "FSK 18",
        "X" to "FSK 18"
    )

    /** Reads an age rating from the source text, e.g. "FSK 12". Other text gives null. */
    fun fromSource(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = FSK.find(text) ?: return null
        return fsk(match.groupValues[1])
    }

    /**
     * Brings a provider value into the same form. German numbers become
     * "FSK n". Common US film and TV labels (e.g. "PG-13", "TV-MA") become
     * the nearest FSK level. Other short labels stay as they are.
     */
    fun normalize(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        FSK.find(text)?.let { return fsk(it.groupValues[1]) }
        GERMAN_NUMBER.matchEntire(text)?.let { return fsk(it.groupValues[1]) }
        if (!LABEL.matches(text)) return null
        val key = SEPARATORS.replace(text.uppercase(Locale.ROOT), "")
        if (key in EMPTY_LABELS) return null
        return FSK_BY_LABEL[key] ?: text
    }

    /** Uses the nearest official FSK level, also for numbers from other countries. */
    private fun fsk(raw: String): String? {
        if (raw.equals("NA", ignoreCase = true)) return null
        val number = raw.toIntOrNull()?.takeIf { it in 0..21 } ?: return null
        val level = FSK_LEVELS.minWithOrNull(
            compareBy<Int> { kotlin.math.abs(it - number) }.thenByDescending { it }
        ) ?: return null
        return "FSK $level"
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
