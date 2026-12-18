package de.nova.player.data

import de.nova.player.core.Season
import java.text.Collator
import java.util.Locale

/**
 * Order of the season chips: numbered seasons first in their order, then
 * named or multi-part seasons, then specials and films.
 */
object SeasonOrder {

    private val numberLabel = Regex("""(?i)^\s*(?:staffel|season)\s*(\d+)\s*$""")
    private val specialWord = Regex(
        """(?i)(?:^|[^a-zäöü])(filme?|specials?|ova|ona|movies?)(?:[^a-zäöü]|$)"""
    )

    fun sort(seasons: Collection<Season>): List<Season> {
        val order = Collator.getInstance(Locale.GERMAN).apply {
            strength = Collator.SECONDARY
        }
        return seasons.sortedWith { a, b ->
            val groupA = group(a)
            val groupB = group(b)
            if (groupA != groupB) return@sortedWith groupA.compareTo(groupB)
            if (groupA == 0) {
                val byNumber = (number(a) ?: 0).compareTo(number(b) ?: 0)
                if (byNumber != 0) return@sortedWith byNumber
            }
            val byLabel = order.compare(a.label, b.label)
            if (byLabel != 0) byLabel else a.url.compareTo(b.url)
        }
    }

    /** 0 = numbered season, 1 = named season, 2 = specials and films. */
    private fun group(season: Season): Int = when {
        isSpecial(season) -> 2
        number(season) != null -> 0
        else -> 1
    }

    private fun number(season: Season): Int? =
        season.number?.takeIf { it > 0 }
            ?: numberLabel.find(season.label)?.groupValues?.get(1)?.toIntOrNull()

    /** True for a numbered season of the series, not for specials, films or named lists. */
    fun isNumbered(season: Season): Boolean = !isSpecial(season) && number(season) != null

    private fun isSpecial(season: Season): Boolean =
        season.number == 0 ||
            specialWord.containsMatchIn(season.label) ||
            specialWord.containsMatchIn(season.url.substringAfterLast('/'))
}
