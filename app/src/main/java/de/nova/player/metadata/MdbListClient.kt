package de.nova.player.metadata

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MdbListClient(private val auth: MdbListAuth) : MetadataProvider {
    override val origin = MetadataOrigin.MDBLIST

    private val base = "https://api.mdblist.com"

    private fun authQuery(): String = when (auth) {
        is MdbListAuth.ApiKey -> "&apikey=${enc(auth.key)}"
        is MdbListAuth.Bearer -> ""
    }

    private fun headers(): Map<String, String> = when (auth) {
        is MdbListAuth.ApiKey -> emptyMap()
        is MdbListAuth.Bearer -> mapOf("Authorization" to "Bearer ${auth.accessToken}")
    }

    private suspend fun get(url: String): String = try {
        Net.apiText(url, headers())
    } catch (e: HttpError) {
        throw HttpError(e.code, "https://api.mdblist.com")
    }

    override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
        val out = LinkedHashMap<String, MetadataCandidate>()
        for (query in MetadataMatcher.searchQueries(title)) {
            val url = "$base/search/any?query=${enc(query)}&limit=10${authQuery()}"
            val root = Net.json.parseToJsonElement(get(url)).jsonObject
            val list = root["search"] as? JsonArray ?: continue
            for (el in list) {
                val obj = el as? JsonObject ?: continue
                val candidate = parseCandidate(obj) ?: continue
                out.putIfAbsent(candidateKey(candidate), candidate)
            }
            if (out.values.any { MetadataMatcher.similarity(title, it.title) >= 0.94 }) break
        }
        return out.values.toList()
    }

    private fun candidateKey(c: MetadataCandidate): String {
        val imdb = c.ids.imdb
        if (MetadataMatcher.isValidImdb(imdb)) return "imdb:$imdb"
        val tmdb = c.ids.tmdb
        if (tmdb != null) return "tmdb:$tmdb"
        return "title:${MetadataMatcher.titleKey(c.title)}|${c.year}|${c.type}"
    }

    override suspend fun byImdb(imdbId: String, kind: Kind): MetadataCandidate? {
        val types = when (kind) {
            Kind.MOVIE -> listOf("movie")
            Kind.SERIES -> listOf("show")
            Kind.ANIME -> listOf("show", "movie")
        }
        for (type in types) {
            val url = "$base/imdb/$type/${enc(imdbId)}" + when (auth) {
                is MdbListAuth.ApiKey -> "?apikey=${enc(auth.key)}"
                is MdbListAuth.Bearer -> ""
            }
            val raw = try {
                get(url)
            } catch (e: HttpError) {
                if (e.code == 404) continue
                throw e
            }
            if (raw.isBlank()) continue
            val obj = runCatching { Net.json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
            val candidate = parseCandidate(obj, fallbackType = if (type == "movie") MediaType.MOVIE else MediaType.SHOW)
            if (candidate != null && MetadataMatcher.isValidImdb(candidate.ids.imdb)) return candidate
        }
        return null
    }

    private fun parseCandidate(obj: JsonObject, fallbackType: MediaType? = null): MetadataCandidate? {
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (title.isBlank()) return null
        val type = when (obj["type"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
            "movie" -> MediaType.MOVIE
            "show" -> MediaType.SHOW
            else -> fallbackType ?: return null
        }
        val ids = obj["ids"] as? JsonObject ?: return null
        val imdb = str(ids, "imdbid", "imdb")?.takeIf { MetadataMatcher.isValidImdb(it) }
        val tmdb = int(ids, "tmdbid", "tmdb")
        val trakt = int(ids, "traktid", "trakt")
        val tvdb = int(ids, "tvdbid", "tvdb")
        val mal = int(ids, "malid", "mal")
        val mdblist = str(ids, "mdblist")
        val kitsu = int(ids, "kitsu", "kitsuid")
        val year = obj["year"]?.jsonPrimitive?.intOrNull
        return MetadataCandidate(
            title, year, type,
            ExternalIds(imdb = imdb, tmdb = tmdb, trakt = trakt, tvdb = tvdb, mal = mal, mdblist = mdblist, kitsu = kitsu)
        )
    }

    private fun str(obj: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val el = obj[key] ?: continue
            val text = el.jsonPrimitive.contentOrNull ?: continue
            if (text.isNotBlank() && text != "null") return text
        }
        return null
    }

    private fun int(obj: JsonObject, vararg keys: String): Int? {
        for (key in keys) {
            val el: JsonElement = obj[key] ?: continue
            val primitive = el.jsonPrimitive
            primitive.intOrNull?.let { return it }
            primitive.contentOrNull?.toIntOrNull()?.let { return it }
        }
        return null
    }
}
