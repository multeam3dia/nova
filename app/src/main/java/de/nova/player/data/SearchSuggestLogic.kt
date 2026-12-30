package de.nova.player.data

import de.nova.player.core.Card

/** Picks title suggestions for the search field from a search result. */
object SearchSuggestLogic {
    const val MIN_CHARS = 2
    const val LIMIT = 6
    const val DELAY_MS = 350L

    fun enabled(query: String): Boolean = query.trim().length >= MIN_CHARS

    /** True while the field shows a text whose results are not shown yet. */
    fun show(query: String, searchedText: String?): Boolean {
        val clean = query.trim()
        if (clean.length < MIN_CHARS) return false
        return !searchedText.orEmpty().trim().equals(clean, ignoreCase = true)
    }

    /**
     * Titles of [cards] that fit [query]: starting titles first, then titles
     * with a matching word, then titles that contain the query. The same title
     * stays once. Titles without the query are dropped, so an off-topic result
     * never becomes a suggestion.
     */
    fun titles(cards: List<Card>, query: String, limit: Int = LIMIT): List<Card> {
        val needle = SearchLogic.titleKey(query)
        if (needle.isEmpty() || limit <= 0) return emptyList()
        val ranked = cards.mapNotNull { card ->
            val title = card.title.trim()
            if (title.isEmpty()) return@mapNotNull null
            val key = SearchLogic.titleKey(title)
            val rank = when {
                key == needle -> 0
                key.startsWith(needle) -> 1
                TitleText.words(title).any { it == needle } -> 2
                key.contains(needle) -> 3
                else -> return@mapNotNull null
            }
            rank to card
        }.sortedBy { it.first }
        val seen = HashSet<String>()
        val out = ArrayList<Card>()
        for ((_, card) in ranked) {
            val key = SearchLogic.titleKey(card.title)
            if (!seen.add(key)) continue
            out.add(card)
            if (out.size >= limit) break
        }
        return out
    }
}
