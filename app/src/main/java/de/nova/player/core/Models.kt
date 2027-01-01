package de.nova.player.core

import kotlinx.serialization.Serializable

/** The three catalogs the app shows. The source behind them stays hidden in the UI. */
@Serializable
enum class Kind(val label: String, val single: String) {
    MOVIE("Filme", "Film"),
    SERIES("Serien", "Serie"),
    ANIME("Anime", "Anime")
}

@Serializable
enum class SourceId(val neutralLabel: String) {
    ANIWORLD("Animequelle"),
    SERIENSTREAM("Serienquelle"),
    FILMO("Filmquelle 1"),
    HD_FILME("Filmquelle 2")
}

/** One entry of a list page. */
@Serializable
data class Card(
    val title: String,
    val url: String,
    val poster: String? = null,
    val source: SourceId,
    val kind: Kind,
    val note: String? = null,
    val aliases: List<String> = emptyList(),
    val tmdbId: Int? = null
)

/** Link to a person page of another source. */
data class PersonLink(val source: SourceId, val url: String)

/** One person from a search result, e.g. an actor or director. */
data class PersonHit(
    val name: String,
    val url: String,
    val role: String? = null,
    val source: SourceId,
    val kind: Kind,
    val tmdbId: Int? = null,
    val extraLinks: List<PersonLink> = emptyList()
)

/** Titles and people of one search request. */
data class SearchHits(
    val cards: List<Card> = emptyList(),
    val people: List<PersonHit> = emptyList()
)

@Serializable
data class Genre(val name: String, val slug: String)

/**
 * One named group of the popular page, e.g. "Top Kinofilme".
 * [moreUrl] is the page with the full list of the group, when the site has one.
 */
@Serializable
data class PopularRow(
    val name: String,
    val cards: List<Card>,
    val moreUrl: String? = null
)

@Serializable
data class Season(
    val label: String,
    val url: String,
    val number: Int? = null
)

@Serializable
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
    val ageRating: String? = null,
    val extra: String? = null,
    val imdbId: String? = null,
    val seasons: List<Season> = emptyList(),
    val single: Boolean = false,
    val directors: List<String> = emptyList(),
    val actors: List<String> = emptyList(),
    val countries: List<String> = emptyList(),
    val trailerUrl: String? = null,
    val tmdbId: Int? = null
)

@Serializable
data class Episode(
    val title: String,
    val url: String,
    val number: Int,
    val season: Int = 0,
    val isMovie: Boolean = false
)

/** One language track of a play page, e.g. "Deutsch · Synchron". */
@Serializable
data class Track(val label: String, val id: String)

/** One hoster link of a play page. */
@Serializable
data class Hoster(
    val name: String,
    val trackLabel: String,
    val url: String
)

/** A resolved, directly playable stream. */
@Serializable
data class Stream(
    val url: String,
    val referer: String? = null,
    val headers: Map<String, String> = emptyMap()
)
