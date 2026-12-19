package de.nova.player.metadata

import de.nova.player.core.Net
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One anime entry from Kitsu, used to compare titles across the two sites. */
internal data class KitsuTitle(
    val id: String,
    val names: List<String>,
    val year: Int?,
    val movie: Boolean
)

/** Small lookup client for the public Kitsu anime API. */
internal object KitsuClient {
    private const val BASE = "https://kitsu.io/api/edge/anime"
    private const val TTL_MS = 30 * 60 * 1000L
    private const val MISS_TTL_MS = 60 * 1000L
    private const val MAX_ENTRIES = 96

    private data class Cached(val results: List<KitsuTitle>, val at: Long)
    private val cache = object : LinkedHashMap<String, Cached>(32, 0.75f, true) {}

    suspend fun search(title: String): List<KitsuTitle> {
        val key = title.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        synchronized(cache) {
            cache[key]?.let { cached ->
                val ttl = if (cached.results.isEmpty()) MISS_TTL_MS else TTL_MS
                if (now - cached.at <= ttl) return cached.results
            }
        }
        val url = "$BASE?filter%5Btext%5D=${enc(title.trim())}&page%5Blimit%5D=5"
        val raw = Net.apiText(url, mapOf("Accept" to "application/vnd.api+json"))
        val results = parse(raw)
        synchronized(cache) {
            cache[key] = Cached(results, now)
            while (cache.size > MAX_ENTRIES) {
                val it = cache.entries.iterator()
                if (!it.hasNext()) break
                it.next()
                it.remove()
            }
        }
        return results
    }

    private fun parse(raw: String): List<KitsuTitle> {
        val root = Net.json.parseToJsonElement(raw).jsonObject
        val data = root["data"] as? JsonArray ?: return emptyList()
        val out = ArrayList<KitsuTitle>()
        for (el in data) {
            val obj = el as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (id.isEmpty()) continue
            val attrs = obj["attributes"] as? JsonObject ?: continue
            val names = LinkedHashSet<String>()
            attrs["canonicalTitle"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }?.let(names::add)
            (attrs["titles"] as? JsonObject)?.values?.forEach { value ->
                value.jsonPrimitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let(names::add)
            }
            (attrs["abbreviatedTitles"] as? JsonArray)?.forEach { value ->
                value.jsonPrimitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let(names::add)
            }
            if (names.isEmpty()) continue
            val date = attrs["startDate"]?.jsonPrimitive?.contentOrNull
            val year = Regex("(?:19|20)\\d{2}").find(date.orEmpty())?.value?.toIntOrNull()
            val subtype = attrs["subtype"]?.jsonPrimitive?.contentOrNull.orEmpty()
            out.add(KitsuTitle(id, names.toList(), year, subtype.equals("movie", ignoreCase = true)))
        }
        return out
    }

    /** Test seam: drops the cached lookups. */
    fun clearCache() {
        synchronized(cache) { cache.clear() }
    }
}
