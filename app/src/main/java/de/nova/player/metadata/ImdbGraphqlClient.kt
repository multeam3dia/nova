package de.nova.player.metadata

import de.nova.player.core.Net
import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Reads "more like this" suggestions and ratings from the IMDb GraphQL endpoint. */
class ImdbGraphqlClient {
    private val headers = mapOf(
        "Origin" to "https://www.imdb.com",
        "Referer" to "https://www.imdb.com/",
        "x-imdb-client-name" to "imdb-web-next",
        "x-imdb-user-country" to "DE",
        "x-imdb-user-language" to "de-DE"
    )

    /** IMDb rating, vote count and age rating of one title in one request. */
    suspend fun ratingAndAge(imdbId: String): RatingAndAge {
        if (!MetadataMatcher.isValidImdb(imdbId)) return RatingAndAge()
        val query = "query { title(id: \"$imdbId\") { ratingsSummary { aggregateRating " +
            "voteCount } certificate { rating } } }"
        val body = buildJsonObject { put("query", query) }.toString()
        val raw = Net.apiPostJson(ENDPOINT, body, headers)
        val root = runCatching { Net.json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: throw IOException("IMDb")
        if (root["errors"] != null) throw IOException("IMDb")
        val title = (root["data"] as? JsonObject)?.get("title") as? JsonObject
            ?: return RatingAndAge()
        val summary = title["ratingsSummary"] as? JsonObject
        val average = summary?.get("aggregateRating")?.jsonPrimitive?.doubleOrNull
        val rating = average?.takeIf { it > 0.0 }?.let {
            RatingValue(it, summary["voteCount"]?.jsonPrimitive?.intOrNull)
        }
        val certificate = (title["certificate"] as? JsonObject)
            ?.get("rating")?.jsonPrimitive?.contentOrNull
        return RatingAndAge(rating, AgeRatings.normalize(certificate))
    }

    /** IMDb rating and vote count of one title, or null when it has none. */
    suspend fun rating(imdbId: String): RatingValue? = ratingAndAge(imdbId).rating

    suspend fun moreLikeThis(imdbId: String, limit: Int = 20): List<ExternalTitle> {
        if (!MetadataMatcher.isValidImdb(imdbId) || limit <= 0) return emptyList()
        val n = limit.coerceIn(1, 50)
        val query = "query { title(id: \"$imdbId\") { moreLikeThisTitles(first: $n) { " +
            "edges { node { id titleText { text } releaseYear { year } titleType { id } } } } } }"
        val body = buildJsonObject { put("query", query) }.toString()
        val raw = Net.apiPostJson(ENDPOINT, body, headers)
        val root = runCatching { Net.json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: throw IOException("IMDb")
        if (root["errors"] != null) throw IOException("IMDb")
        val title = (root["data"] as? JsonObject)?.get("title") as? JsonObject
            ?: throw IOException("IMDb")
        val edges = (title["moreLikeThisTitles"] as? JsonObject)?.get("edges") as? JsonArray
            ?: return emptyList()
        val out = ArrayList<ExternalTitle>()
        for (el in edges) {
            val node = (el as? JsonObject)?.get("node") as? JsonObject ?: continue
            val text = (node["titleText"] as? JsonObject)?.get("text")
                ?.jsonPrimitive?.contentOrNull?.trim()
            if (text.isNullOrEmpty()) continue
            val typeId = (node["titleType"] as? JsonObject)?.get("id")
                ?.jsonPrimitive?.contentOrNull
            if (typeId != "tvSeries" && typeId != "tvMiniSeries") continue
            val year = (node["releaseYear"] as? JsonObject)?.get("year")
                ?.jsonPrimitive?.intOrNull
            out.add(ExternalTitle(text, year))
        }
        return out
    }

    private companion object {
        const val ENDPOINT = "https://api.graphql.imdb.com/"
    }
}
