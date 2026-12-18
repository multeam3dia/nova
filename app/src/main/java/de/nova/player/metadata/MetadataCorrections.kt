package de.nova.player.metadata

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MetadataCorrections(
    private val entries: Map<String, MetadataCorrection> = emptyMap()
) {
    fun get(key: String): MetadataCorrection? = entries[key]

    companion object {
        const val FORMAT = 1

        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

        fun parse(text: String?): MetadataCorrections? {
            if (text.isNullOrBlank()) return null
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            val format = root["format"]?.jsonPrimitive?.intOrNull ?: return null
            if (format != FORMAT) return null
            val titlesEl = root["titles"]
            if (titlesEl == null) return MetadataCorrections()
            val titles = titlesEl as? JsonArray ?: return null
            val map = LinkedHashMap<String, MetadataCorrection>()
            for (el in titles) {
                val obj = el as? JsonObject ?: continue
                val key = obj["key"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (key.isBlank()) continue
                val idsObj = obj["ids"] as? JsonObject ?: continue
                val ids = ExternalIds(
                    imdb = idsObj["imdb"]?.jsonPrimitive?.contentOrNull
                        ?.takeIf { MetadataMatcher.isValidImdb(it) },
                    tmdb = positive(idsObj, "tmdb"),
                    trakt = positive(idsObj, "trakt"),
                    tvdb = positive(idsObj, "tvdb"),
                    mal = positive(idsObj, "mal"),
                    mdblist = idsObj["mdblist"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                )
                if (ids.imdb == null && ids.tmdb == null && ids.trakt == null &&
                    ids.tvdb == null && ids.mal == null && ids.mdblist == null
                ) continue
                val note = obj["note"]?.jsonPrimitive?.contentOrNull
                map[key] = MetadataCorrection(key, ids, note)
            }
            return MetadataCorrections(map)
        }

        private fun positive(obj: JsonObject, key: String): Int? {
            val primitive = obj[key]?.jsonPrimitive ?: return null
            val value = primitive.intOrNull ?: primitive.contentOrNull?.toIntOrNull() ?: return null
            return value.takeIf { it > 0 }
        }

        fun load(assetText: String?, cachedText: String?): MetadataCorrections {
            val asset = parse(assetText)?.entries.orEmpty()
            val cached = parse(cachedText)?.entries.orEmpty()
            return MetadataCorrections(asset + cached)
        }
    }
}
