package de.nova.player.metadata

import de.nova.player.core.Net
import de.nova.player.data.TitleText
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

/** MAL and TVDB IDs from the public Kitsu mapping endpoint. */
internal data class KitsuMapping(
    val mal: Int? = null,
    val tvdb: Int? = null
)

/** Small lookup client for the public Kitsu anime API. */
internal object KitsuClient {
    private const val BASE = "https://kitsu.io/api/edge/anime"
    private const val TTL_MS = 30 * 60 * 1000L
    private const val MISS_TTL_MS = 60 * 1000L
    private const val MAX_ENTRIES = 96
    private const val MIN_PREFIX = 8

    private data class Cached(val results: List<KitsuTitle>, val at: Long)
    private data class CachedMapping(val value: KitsuMapping, val at: Long)
    private val cache = object : LinkedHashMap<String, Cached>(32, 0.75f, true) {}
    private val mappingCache = object : LinkedHashMap<String, CachedMapping>(32, 0.75f, true) {}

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

    /**
     * Resolves one site title to a single Kitsu entry: exact title first, then
     * a long prefix match. Movies are ignored and several possible entries
     * stay unresolved. Without a site year only a unique exact match counts.
     */
    fun resolveTitle(title: String, year: Int?, results: List<KitsuTitle>): KitsuTitle? {
        val query = titleKey(title)
        if (query.isEmpty()) return null
        val series = results.filterNot { it.movie }
        val exact = series.filter { entry ->
            entry.names.any { name -> titleKey(name) == query }
        }
        val prefix = if (query.length >= MIN_PREFIX) {
            series.filter { entry ->
                entry.names.any { name ->
                    val key = titleKey(name)
                    key.length >= MIN_PREFIX &&
                        (key.startsWith(query) || query.startsWith(key))
                }
            }
        } else emptyList()
        when (val first = choose(exact, year)) {
            is Choice.Found -> return first.title
            Choice.Ambiguous -> return null
            Choice.Retry -> Unit
        }
        return (choose(prefix, year) as? Choice.Found)?.title
    }

    /** Reads MAL and TVDB IDs for one Kitsu anime entry. */
    suspend fun mappings(id: String): KitsuMapping {
        val key = id.trim()
        if (key.isEmpty()) return KitsuMapping()
        val now = System.currentTimeMillis()
        synchronized(mappingCache) {
            mappingCache[key]?.let { cached ->
                val ttl = if (cached.value.mal == null && cached.value.tvdb == null) MISS_TTL_MS else TTL_MS
                if (now - cached.at <= ttl) return cached.value
            }
        }
        val url = "$BASE/${enc(key)}/mappings?page%5Blimit%5D=20"
        val raw = Net.apiText(url, mapOf("Accept" to "application/vnd.api+json"))
        val value = parseMappings(raw)
        synchronized(mappingCache) {
            mappingCache[key] = CachedMapping(value, now)
            while (mappingCache.size > MAX_ENTRIES) {
                val it = mappingCache.entries.iterator()
                if (!it.hasNext()) break
                it.next()
                it.remove()
            }
        }
        return value
    }

    private fun titleKey(title: String): String = TitleText.key(TitleText.cleanTitle(title))

    private sealed interface Choice {
        data class Found(val title: KitsuTitle) : Choice
        data object Ambiguous : Choice
        data object Retry : Choice
    }

    private fun choose(pool: List<KitsuTitle>, year: Int?): Choice {
        if (pool.isEmpty()) return Choice.Retry
        val distinct = pool.distinctBy { it.id }
        if (year != null) {
            val sameYear = distinct.filter { it.year == year }
            if (sameYear.size == 1) return Choice.Found(sameYear[0])
            if (sameYear.size > 1) return Choice.Ambiguous
            return Choice.Retry
        }
        return if (distinct.size == 1) Choice.Found(distinct[0]) else Choice.Ambiguous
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

    private fun parseMappings(raw: String): KitsuMapping {
        val root = Net.json.parseToJsonElement(raw).jsonObject
        val data = root["data"] as? JsonArray ?: return KitsuMapping()
        val malIds = LinkedHashSet<Int>()
        val tvdbIds = LinkedHashSet<Int>()
        for (el in data) {
            val attrs = (el as? JsonObject)?.get("attributes") as? JsonObject ?: continue
            val site = attrs["externalSite"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val ext = attrs["externalId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            when (site) {
                "myanimelist/anime" ->
                    ext.toIntOrNull()?.takeIf { it > 0 }?.let(malIds::add)
                "thetvdb/series", "thetvdb" ->
                    ext.substringBefore('/').toIntOrNull()?.takeIf { it > 0 }?.let(tvdbIds::add)
            }
        }
        // Conflicting IDs for the same site are not trusted.
        return KitsuMapping(mal = malIds.singleOrNull(), tvdb = tvdbIds.singleOrNull())
    }

    /** Test seam: drops the cached lookups. */
    fun clearCache() {
        synchronized(cache) { cache.clear() }
        synchronized(mappingCache) { mappingCache.clear() }
    }
}
