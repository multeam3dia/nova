package de.nova.player.metadata

import de.nova.player.core.Kind
import de.nova.player.core.Net
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

class ImdbSuggestionClient : MetadataProvider {
    override val origin = MetadataOrigin.IMDB

    override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
        val out = LinkedHashMap<String, MetadataCandidate>()
        for (query in MetadataMatcher.searchQueries(title)) {
            val slug = query.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), "_")
            val url = "https://v3.sg.media-imdb.com/suggestion/titles/x/${enc(slug)}.json?includeVideos=0"
            val root = Net.json.parseToJsonElement(Net.apiText(url)).jsonObject
            val list = root["d"] as? JsonArray ?: continue
            for (el in list) {
                val obj = el as? JsonObject ?: continue
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: continue
                if (!MetadataMatcher.isValidImdb(id)) continue
                val name = obj["l"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (name.isBlank()) continue
                val type = when (obj["qid"]?.jsonPrimitive?.contentOrNull) {
                    "movie", "tvMovie", "short", "tvShort", "video" -> MediaType.MOVIE
                    "tvSeries", "tvMiniSeries" -> MediaType.SHOW
                    else -> continue
                }
                val y = obj["y"]?.jsonPrimitive?.intOrNull
                out.putIfAbsent(id, MetadataCandidate(name, y, type, ExternalIds(imdb = id)))
            }
            if (out.values.any { MetadataMatcher.similarity(title, it.title) >= 0.94 }) break
        }
        return out.values.toList()
    }
}
