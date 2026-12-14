package de.nova.player.core

/** The three catalogs the app shows. The source behind them stays hidden in the UI. */
enum class Kind(val label: String) {
    MOVIE("Filme"),
    SERIES("Serien"),
    ANIME("Anime")
}

enum class SourceId { ANIWORLD, SERIENSTREAM, FILMO }

/** One entry of a list page. */
data class Card(
    val title: String,
    val url: String,
    val poster: String? = null,
    val source: SourceId,
    val kind: Kind,
    val note: String? = null
)

data class Genre(val name: String, val slug: String)

/**
 * One named group of the popular page, e.g. "Top Kinofilme".
 * [moreUrl] is the page with the full list of the group, when the site has one.
 */
data class PopularRow(
    val name: String,
    val cards: List<Card>,
    val moreUrl: String? = null
)

data class Season(
    val label: String,
    val url: String,
    val number: Int? = null
)

data class Details(
    val title: String,
    val url: String,
    val source: SourceId,
    val kind: Kind,
    val poster: String? = null,
    val backdrop: String? = null,
    val description: String? = null,
    val year: String? = null,
    val genres: List<String> = emptyList(),
    val rating: String? = null,
    val extra: String? = null,
    val seasons: List<Season> = emptyList(),
    val single: Boolean = false
)

data class Episode(
    val title: String,
    val url: String,
    val number: Int,
    val season: Int = 0,
    val isMovie: Boolean = false
)

/** One language track of a play page, e.g. "Deutsch · Synchron". */
data class Track(val label: String, val id: String)

/** One hoster link of a play page. */
data class Hoster(
    val name: String,
    val trackLabel: String,
    val url: String
)

/** A resolved, directly playable stream. */
data class Stream(
    val url: String,
    val referer: String? = null,
    val headers: Map<String, String> = emptyMap()
)
