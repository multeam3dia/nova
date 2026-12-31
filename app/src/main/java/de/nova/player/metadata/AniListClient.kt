package de.nova.player.metadata

import de.nova.player.core.Net
import de.nova.player.source.Trailers
import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Reads anime recommendations and the trailer link from the public AniList API. */
class AniListClient {
    suspend fun recommendations(malId: Int, limit: Int = 20): List<ExternalTitle> {
        if (limit <= 0) return emptyList()
        val perPage = limit.coerceIn(1, 50)
        val body = buildJsonObject {
            put("query", RECOMMENDATIONS_QUERY)
            putJsonObject("variables") {
                put("idMal", malId)
                put("perPage", perPage)
            }
        }.toString()
        val root = parse(Net.apiPostJson(URL, body))
        if (root["errors"] != null) throw IOException("AniList")
        val media = (root["data"] as? JsonObject)?.get("Media") as? JsonObject
            ?: return emptyList()
        val nodes = (media["recommendations"] as? JsonObject)?.get("nodes") as? JsonArray
            ?: return emptyList()
        val out = ArrayList<ExternalTitle>()
        for (el in nodes) {
            if (out.size >= perPage) break
            val node = el as? JsonObject ?: continue
            val rec = node["mediaRecommendation"] as? JsonObject ?: continue
            val format = rec["format"]?.jsonPrimitive?.contentOrNull
            if (format != null && format !in FORMATS) continue
            val titleObj = rec["title"] as? JsonObject
            val names = listOf("english", "romaji", "native").mapNotNull { key ->
                titleObj?.get(key)?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }.distinct()
            if (names.isEmpty()) continue
            val year = (rec["startDate"] as? JsonObject)?.get("year")
                ?.jsonPrimitive?.intOrNull
            out.add(ExternalTitle(names.first(), year, names.drop(1)))
        }
        return out
    }

    suspend fun trailer(malId: Int): String? {
        val body = buildJsonObject {
            put("query", TRAILER_QUERY)
            putJsonObject("variables") { put("idMal", malId) }
        }.toString()
        val root = parse(Net.apiPostJson(URL, body))
        if (root["errors"] != null) throw IOException("AniList")
        val media = (root["data"] as? JsonObject)?.get("Media") as? JsonObject ?: return null
        val trailer = media["trailer"] as? JsonObject ?: return null
        val site = trailer["site"]?.jsonPrimitive?.contentOrNull
        if (!site.equals("youtube", ignoreCase = true)) return null
        return Trailers.youtubeWatch(trailer["id"]?.jsonPrimitive?.contentOrNull.orEmpty())
    }

    /** Average score of one anime on the 0 to 100 scale, or null when it has none. */
    suspend fun rating(malId: Int): Int? {
        val body = buildJsonObject {
            put("query", RATING_QUERY)
            putJsonObject("variables") { put("idMal", malId) }
        }.toString()
        val root = parse(Net.apiPostJson(URL, body))
        if (root["errors"] != null) throw IOException("AniList")
        val media = (root["data"] as? JsonObject)?.get("Media") as? JsonObject ?: return null
        return media["averageScore"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
    }

    private fun parse(raw: String): JsonObject =
        runCatching { Net.json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: throw IOException("AniList")

    private companion object {
        const val URL = "https://graphql.anilist.co"
        val FORMATS = setOf("TV", "TV_SHORT", "MOVIE", "OVA", "ONA", "SPECIAL")
        const val RATING_QUERY =
            "query (\$idMal: Int) { Media(idMal: \$idMal, type: ANIME) { averageScore } }"
        const val TRAILER_QUERY =
            "query (\$idMal: Int) { Media(idMal: \$idMal, type: ANIME) { trailer { id site } } }"
        val RECOMMENDATIONS_QUERY = """
            query (${'$'}idMal: Int, ${'$'}perPage: Int) {
              Media(idMal: ${'$'}idMal, type: ANIME) {
                recommendations(sort: RATING_DESC, perPage: ${'$'}perPage) {
                  nodes {
                    mediaRecommendation {
                      title { romaji english native }
                      format
                      startDate { year }
                    }
                  }
                }
              }
            }
        """.trimIndent()
    }
}
