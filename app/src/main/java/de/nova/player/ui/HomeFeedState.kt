package de.nova.player.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.nova.player.core.Card

/** Extra pages of "Mehr laden" for one popular group. */
internal data class PopularFeed(
    val extra: List<Card> = emptyList(),
    val page: Int = 0,
    val done: Boolean = false
)

/** Loaded pages of one letter in A–Z. */
internal data class AlphabetFeed(
    val items: List<Card> = emptyList(),
    val page: Int = 1,
    val allLoaded: Boolean = false
)

/** Extra pages of "Mehr laden" for one genre. */
internal data class GenreFeed(
    val extra: List<Card> = emptyList(),
    val page: Int = 1,
    val done: Boolean = false
)

/**
 * Keeps the extra pages of "Mehr laden" while the user opens a title page and
 * comes back, and while the user switches between groups, letters or genres.
 * The home screen clears this state on a section or category change, so the
 * entries only close on purpose.
 */
internal class HomeFeedState {
    // Last viewed group, letter and genre, so returning from a title page
    // restores the same choice.
    var popularGroup by mutableStateOf<String?>(null)
    var genreSlug by mutableStateOf<String?>(null)

    // Loaded pages per group, letter and genre. A switch keeps the old entry,
    // so going back shows the same extra pages again.
    private var popularFeeds by mutableStateOf<Map<String, PopularFeed>>(emptyMap())
    private var alphabetFeeds by mutableStateOf<Map<String, AlphabetFeed>>(emptyMap())
    private var genreFeeds by mutableStateOf<Map<String, GenreFeed>>(emptyMap())

    fun popular(name: String): PopularFeed = popularFeeds[name] ?: PopularFeed()

    fun putPopular(name: String, value: PopularFeed) {
        popularFeeds = popularFeeds + (name to value)
    }

    fun alphabet(letter: String): AlphabetFeed = alphabetFeeds[letter] ?: AlphabetFeed()

    fun putAlphabet(letter: String, value: AlphabetFeed) {
        alphabetFeeds = alphabetFeeds + (letter to value)
    }

    fun genre(slug: String): GenreFeed = genreFeeds[slug] ?: GenreFeed()

    fun putGenre(slug: String, value: GenreFeed) {
        genreFeeds = genreFeeds + (slug to value)
    }

    fun clear() {
        popularGroup = null
        genreSlug = null
        popularFeeds = emptyMap()
        alphabetFeeds = emptyMap()
        genreFeeds = emptyMap()
    }
}
