package de.nova.player.metadata

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class TmdbClient(private val token: String) : MetadataProvider {
    override val origin = MetadataOrigin.TMDB

    private val base = "https://api.themoviedb.org/3"

    private suspend fun get(path: String): JsonObject {
        val url = "$base$path"
        val raw = try {
            Net.apiText(url, mapOf("Authorization" to "Bearer $token"))
        } catch (e: HttpError) {
            throw HttpError(e.code, "https://api.themoviedb.org")
        }
        return Net.json.parseToJsonElement(raw).jsonObject
    }

    override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
        val types = when (kind) {
            Kind.MOVIE -> listOf("movie")
            Kind.SERIES -> listOf("tv")
            Kind.ANIME, null -> listOf("tv", "movie")
        }
        val found = LinkedHashMap<Int, MetadataCandidate>()
        for (type in types) {
            val results = searchType(type, title, "de-DE")
            val best = results.maxOfOrNull { MetadataMatcher.similarity(title, it.title) } ?: 0.0
            val chosen = if (results.isEmpty() || best < 0.78) searchType(type, title, "en-US") else results
            for (c in chosen) {
                val id = c.ids.tmdb ?: continue
                found.putIfAbsent(id, c)
            }
        }
        val out = ArrayList<MetadataCandidate>()
        for (c in found.values.take(10)) {
            enrich(c)?.let { out.add(it) }
        }
        return out
    }

    private suspend fun searchType(type: String, title: String, language: String): List<MetadataCandidate> {
        val path = "/search/$type?query=${enc(title)}&language=$language&include_adult=false&page=1"
        val root = get(path)
        val results = root["results"] as? JsonArray ?: return emptyList()
        val out = ArrayList<MetadataCandidate>()
        for (el in results) {
            val obj = el as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.intOrNull ?: continue
            val name = (if (type == "tv") obj["name"] else obj["title"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (name.isBlank()) continue
            val date = (if (type == "tv") obj["first_air_date"] else obj["release_date"])?.jsonPrimitive?.contentOrNull
            val y = MetadataMatcher.parseYear(date)
            out.add(
                MetadataCandidate(
                    name, y, if (type == "tv") MediaType.SHOW else MediaType.MOVIE,
                    ExternalIds(tmdb = id)
                )
            )
        }
        return out
    }

    private suspend fun enrich(candidate: MetadataCandidate): MetadataCandidate? {
        val id = candidate.ids.tmdb ?: return null
        val type = if (candidate.type == MediaType.SHOW) "tv" else "movie"
        val ext = try {
            get("/$type/$id/external_ids")
        } catch (e: HttpError) {
            if (e.code == 401 || e.code == 403) throw e
            return null
        } catch (t: Throwable) {
            return null
        }
        val imdb = ext["imdb_id"]?.jsonPrimitive?.contentOrNull?.takeIf { MetadataMatcher.isValidImdb(it) } ?: return null
        val tvdb = ext["tvdb_id"]?.jsonPrimitive?.intOrNull
        var episodes: Int? = null
        if (candidate.type == MediaType.SHOW) {
            episodes = try {
                get("/tv/$id?language=de-DE")["number_of_episodes"]?.jsonPrimitive?.intOrNull
            } catch (e: HttpError) {
                if (e.code == 401 || e.code == 403) throw e
                null
            } catch (t: Throwable) {
                null
            }
        }
        return candidate.copy(
            ids = candidate.ids.copy(imdb = imdb, tvdb = tvdb),
            episodeCount = episodes
        )
    }

    override suspend fun byImdb(imdbId: String, kind: Kind): MetadataCandidate? {
        val root = get("/find/${enc(imdbId)}?external_source=imdb_id&language=de-DE")
        val tv = root["tv_results"] as? JsonArray
        val movie = root["movie_results"] as? JsonArray
        val order = when (kind) {
            Kind.MOVIE -> listOf("movie" to movie)
            Kind.SERIES -> listOf("tv" to tv)
            Kind.ANIME -> listOf("tv" to tv, "movie" to movie)
        }
        for ((type, array) in order) {
            val obj = array?.firstOrNull() as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.intOrNull ?: continue
            val name = (if (type == "tv") obj["name"] else obj["title"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (name.isBlank()) continue
            val date = (if (type == "tv") obj["first_air_date"] else obj["release_date"])?.jsonPrimitive?.contentOrNull
            val candidate = MetadataCandidate(
                name, MetadataMatcher.parseYear(date),
                if (type == "tv") MediaType.SHOW else MediaType.MOVIE,
                ExternalIds(tmdb = id)
            )
            return enrich(candidate)
        }
        return null
    }
}
