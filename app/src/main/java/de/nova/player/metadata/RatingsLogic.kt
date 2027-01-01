package de.nova.player.metadata

import de.nova.player.core.Kind
import kotlin.math.roundToInt

/** Formats ratings and picks the values that the title page and cover show. */
object RatingsLogic {
    /** Stored ratings stay valid this long, then they are fetched again. */
    const val TTL_MS = 12L * 60 * 60 * 1000

    private val SOURCE = Regex("""^(\d{1,2})(?:[.,](\d{1,2}))?\s*(?:/\s*10)?$""")

    /** Reads a numeric source rating like "7.5". Text like "FSK 12" gives null. */
    fun parseSource(raw: String?): Double? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = SOURCE.matchEntire(text) ?: return null
        val value = (match.groupValues[1] + "." + match.groupValues[2].ifBlank { "0" })
            .toDoubleOrNull() ?: return null
        return value.takeIf { it in 0.1..10.0 }
    }

    fun hasExternal(ratings: TitleRatings?): Boolean {
        val r = ratings ?: return false
        return validScore(r.imdb?.value) || validScore(r.tmdb?.value) || validAniList(r.anilist)
    }

    /** One value from 0 to 10 with a comma, like "8,3". No formatter allocation. */
    fun formatScore(value: Double): String {
        if (!value.isFinite()) return "0,0"
        val tenths = (value * 10.0).roundToInt().coerceIn(0, 100)
        return "${tenths / 10},${tenths % 10}"
    }

    /** Stored ratings with a source rating or age rating from the details filled in. */
    fun withSource(
        ratings: TitleRatings?,
        key: String,
        rawSource: String?,
        rawAge: String? = null
    ): TitleRatings? {
        val source = parseSource(rawSource)
        val age = AgeRatings.fromSource(rawAge) ?: AgeRatings.fromSource(rawSource)
        if (ratings == null) {
            return if (source == null && age == null) null
            else TitleRatings(key = key, source = source, sourceAge = age)
        }
        val next = ratings.copy(
            source = source ?: ratings.source,
            sourceAge = age ?: ratings.sourceAge
        )
        return if (next != ratings) next else ratings
    }

    /** True for a usable rating from 0.1 to 10. */
    fun validScore(value: Double?): Boolean = value != null && value in 0.1..10.0

    /** True for a usable anime score from 1 to 100. */
    fun validAniList(value: Int?): Boolean = value != null && value in 1..100

    /** External providers in the order they are asked. */
    enum class Provider(val label: String) {
        ANILIST("AniList"),
        IMDB("IMDb"),
        TMDB("TMDB")
    }

    /**
     * External providers in display order. The caller asks the next provider
     * only while the previous one has no value.
     */
    fun providerOrder(
        kind: Kind,
        hasImdbId: Boolean,
        hasMalId: Boolean,
        hasTmdbId: Boolean
    ): List<Provider> {
        val out = ArrayList<Provider>(3)
        if (kind == Kind.ANIME && hasMalId) out.add(Provider.ANILIST)
        if (hasImdbId) out.add(Provider.IMDB)
        if (hasTmdbId) out.add(Provider.TMDB)
        return out
    }

    /**
     * One value from 0 to 10 for cover and detail line. The rating of our own
     * source wins. External values only fill a gap while metadata is on.
     */
    private fun displayValue(ratings: TitleRatings?, metadataEnabled: Boolean, kind: Kind): Double? {
        val r = ratings ?: return null
        val source = r.source
        if (validScore(source)) return source
        if (!metadataEnabled) return null
        val anilist = r.anilist
        if (kind == Kind.ANIME && anilist != null && validAniList(anilist)) return anilist / 10.0
        val imdb = r.imdb?.value
        if (validScore(imdb)) return imdb
        val tmdb = r.tmdb?.value
        if (validScore(tmdb)) return tmdb
        return null
    }

    /** One short value for the cover, for example "★ 8,3". */
    fun coverBadge(ratings: TitleRatings?, metadataEnabled: Boolean, kind: Kind): String? =
        displayValue(ratings, metadataEnabled, kind)?.let { "★ ${formatScore(it)}" }

    /** Rating line for the title page and the info dialog, for example "★ 8,3". */
    fun detailLine(ratings: TitleRatings?, metadataEnabled: Boolean, kind: Kind): String =
        coverBadge(ratings, metadataEnabled, kind).orEmpty()
}
