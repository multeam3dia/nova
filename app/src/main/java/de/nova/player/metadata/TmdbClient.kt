package de.nova.player.metadata

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.source.Trailers
import java.io.IOException
import java.net.ConnectException
import java.net.URLEncoder
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class TmdbPerson(val id: Int, val name: String, val department: String?)

class TmdbClient(private val token: String) : MetadataProvider {
    override val origin = MetadataOrigin.TMDB

    private val base = "https://api.themoviedb.org/3"

    // A v3 API key is 32 hex characters and goes into the query. A v4 read
    // access token is longer and goes into the Authorization header.
    private val isV3Key = token.matches(Regex("[0-9a-fA-F]{32}"))

    private suspend fun get(path: String): JsonObject {
        val url = if (isV3Key) {
            val sep = if (path.contains('?')) '&' else '?'
            "$base$path${sep}api_key=$token"
        } else {
            "$base$path"
        }
        val headers = if (isV3Key) emptyMap() else mapOf("Authorization" to "Bearer $token")
        val cacheKey = "${token.hashCode()}:$path"
        TmdbResponseCache.get(cacheKey)?.let { raw ->
            val cached = runCatching { Net.json.parseToJsonElement(raw).jsonObject }.getOrNull()
            if (cached != null) return cached
            TmdbResponseCache.remove(cacheKey)
        }
        val raw = try {
            Net.apiText(url, headers)
        } catch (e: HttpError) {
            throw HttpError(e.code, "https://api.themoviedb.org")
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (e: IOException) {
            // Keep the friendly network error type, but never pass a URL with
            // the key to the caller or the log.
            throw when (e) {
                is UnknownHostException -> UnknownHostException("api.themoviedb.org")
                is SocketTimeoutException -> SocketTimeoutException("timeout")
                is ConnectException -> ConnectException("api.themoviedb.org")
                is SSLException -> SSLException("api.themoviedb.org")
                else -> IOException("api.themoviedb.org")
            }
        } catch (t: Throwable) {
            throw IOException("api.themoviedb.org")
        }
        val parsed = Net.json.parseToJsonElement(raw).jsonObject
        TmdbResponseCache.put(cacheKey, raw)
        return parsed
    }

    override suspend fun search(title: String, year: Int?, kind: Kind?): List<MetadataCandidate> {
        val types = when (kind) {
            Kind.MOVIE -> listOf("movie")
            Kind.SERIES -> listOf("tv")
            Kind.ANIME, null -> listOf("tv", "movie")
        }
        val found = LinkedHashMap<String, MetadataCandidate>()
        for (type in types) {
            for (query in MetadataMatcher.searchQueries(title)) {
                val de = searchType(type, query, "de-DE", title)
                addFound(found, de, title)
                var best = de.maxOfOrNull { MetadataMatcher.similarity(title, it.title) } ?: 0.0
                if (de.isEmpty() || best < 0.94) {
                    val en = searchType(type, query, "en-US", title)
                    addFound(found, en, title)
                    best = maxOf(best, en.maxOfOrNull { MetadataMatcher.similarity(title, it.title) } ?: 0.0)
                }
                if (best >= 0.94) break
            }
        }
        val ranked = found.values.sortedByDescending { MetadataMatcher.similarity(title, it.title) }
        return coroutineScope {
            ranked.take(5).map { c -> async { enrich(c, title) } }.awaitAll().filterNotNull()
        }
    }

    private fun addFound(
        found: LinkedHashMap<String, MetadataCandidate>,
        list: List<MetadataCandidate>,
        queryTitle: String
    ) {
        for (c in list) {
            val id = c.ids.tmdb ?: continue
            // TMDB uses the same number space for movies and shows.
            val key = "${c.type}:$id"
            val old = found[key]
            if (old == null ||
                MetadataMatcher.similarity(queryTitle, c.title) > MetadataMatcher.similarity(queryTitle, old.title)
            ) {
                found[key] = c
            }
        }
    }

    private fun pickTitle(queryTitle: String, localized: String?, original: String?): String {
        val variants = listOfNotNull(
            localized?.trim()?.takeIf { it.isNotBlank() },
            original?.trim()?.takeIf { it.isNotBlank() }
        )
        if (variants.isEmpty()) return ""
        return variants.maxByOrNull { MetadataMatcher.similarity(queryTitle, it) } ?: variants.first()
    }

    private suspend fun searchType(
        type: String,
        query: String,
        language: String,
        title: String
    ): List<MetadataCandidate> {
        val path = "/search/$type?query=${enc(query)}&language=$language&include_adult=false&page=1"
        val root = get(path)
        val results = root["results"] as? JsonArray ?: return emptyList()
        val out = ArrayList<MetadataCandidate>()
        for (el in results) {
            val obj = el as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.intOrNull ?: continue
            val localized = (if (type == "tv") obj["name"] else obj["title"])?.jsonPrimitive?.contentOrNull?.trim()
            val original = (if (type == "tv") obj["original_name"] else obj["original_title"])?.jsonPrimitive?.contentOrNull?.trim()
            val name = pickTitle(title, localized, original)
            if (name.isBlank()) continue
            val alternatives = listOfNotNull(localized, original)
                .filter { it.isNotBlank() && it != name }.distinct()
            val date = (if (type == "tv") obj["first_air_date"] else obj["release_date"])?.jsonPrimitive?.contentOrNull
            val y = MetadataMatcher.parseYear(date)
            out.add(
                MetadataCandidate(
                    name, y, if (type == "tv") MediaType.SHOW else MediaType.MOVIE,
                    ExternalIds(tmdb = id), alternativeTitles = alternatives
                )
            )
        }
        return out
    }

    private suspend fun enrich(candidate: MetadataCandidate, queryTitle: String? = null): MetadataCandidate? {
        val id = candidate.ids.tmdb ?: return null
        val type = if (candidate.type == MediaType.SHOW) "tv" else "movie"
        val alternatives = ArrayList(candidate.alternativeTitles)
        val bestTitle = (listOf(candidate.title) + candidate.alternativeTitles)
            .maxOfOrNull { MetadataMatcher.similarity(queryTitle.orEmpty(), it) } ?: 0.0
        if (queryTitle != null && bestTitle < 0.94) {
            alternatives.addAll(alternativeTitles(type, id))
        }
        val ext = try {
            get("/$type/$id/external_ids")
        } catch (e: HttpError) {
            if (e.code == 401 || e.code == 403) throw e
            null
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            null
        }
        // TMDB can know a title without an IMDb ID, and a short outage must not
        // discard the candidate. Keep the TMDB identity in both cases.
        val imdb = ext?.get("imdb_id")?.jsonPrimitive?.contentOrNull
            ?.takeIf { MetadataMatcher.isValidImdb(it) }
        val tvdb = ext?.get("tvdb_id")?.jsonPrimitive?.intOrNull
        var episodes: Int? = null
        var genres: List<String> = emptyList()
        var runtime: Int? = null
        var overview: String? = null
        var directors: List<String> = emptyList()
        var actors: List<String> = emptyList()
        var countries: List<String> = emptyList()
        val details = try {
            get("/$type/$id?language=de-DE&append_to_response=credits")
        } catch (e: HttpError) {
            if (e.code == 401 || e.code == 403) throw e
            null
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            null
        }
        if (details != null) {
            if (candidate.type == MediaType.SHOW) {
                episodes = details["number_of_episodes"]?.jsonPrimitive?.intOrNull
            } else {
                runtime = details["runtime"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
            }
            genres = names(details["genres"] as? JsonArray)
            overview = details["overview"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            countries = countries(details["production_countries"] as? JsonArray)
            val credits = details["credits"] as? JsonObject
            val cast = names(credits?.get("cast") as? JsonArray)
            val crewDirectors = people(credits?.get("crew") as? JsonArray, "Director")
            val creators = names(details["created_by"] as? JsonArray)
            directors = (crewDirectors + creators).distinct()
            actors = cast
        }
        return candidate.copy(
            ids = candidate.ids.copy(imdb = imdb, tvdb = tvdb),
            alternativeTitles = alternatives.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            episodeCount = episodes,
            genres = genres.ifEmpty { candidate.genres },
            runtimeMinutes = runtime ?: candidate.runtimeMinutes,
            description = overview ?: candidate.description,
            directors = directors.ifEmpty { candidate.directors },
            actors = actors.ifEmpty { candidate.actors },
            countries = countries.ifEmpty { candidate.countries }
        )
    }

    /** Extra titles from TMDB, used when the main title differs from the site title. */
    private suspend fun alternativeTitles(type: String, id: Int): List<String> {
        val root = try {
            get("/$type/$id/alternative_titles")
        } catch (e: HttpError) {
            if (e.code == 401 || e.code == 403) throw e
            null
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            null
        }
        val results = root?.get("results") as? JsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            (element as? JsonObject)?.get("title")?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotBlank() }
        }
    }

    private fun names(array: JsonArray?): List<String> =
        array?.mapNotNull { element ->
            val name = (element as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull?.trim()
            name?.takeIf { it.isNotBlank() }
        }.orEmpty()

    private fun people(array: JsonArray?, job: String): List<String> =
        array?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            if (obj["job"]?.jsonPrimitive?.contentOrNull != job) return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()
            name?.takeIf { it.isNotBlank() }
        }.orEmpty()

    private fun countries(array: JsonArray?): List<String> =
        array?.flatMap { element ->
            val obj = element as? JsonObject ?: return@flatMap emptyList()
            listOfNotNull(
                obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() },
                obj["iso_3166_1"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            )
        }.orEmpty().distinct()

    /** Finds actors and directors by name, e.g. for the second movie source. */
    suspend fun searchPeople(query: String): List<TmdbPerson> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val root = get("/search/person?query=$encoded&language=de-DE&include_adult=false")
        val results = root["results"] as? JsonArray ?: return emptyList()
        val out = ArrayList<TmdbPerson>()
        for (el in results) {
            val obj = el as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.intOrNull ?: continue
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (name.isEmpty()) continue
            val department = obj["known_for_department"]?.jsonPrimitive?.contentOrNull
                ?.trim()?.takeIf { it.isNotBlank() }
            out.add(TmdbPerson(id, name, department))
        }
        return out
    }

    override suspend fun byTmdb(tmdbId: Int, kind: Kind): MetadataCandidate? {
        if (kind != Kind.MOVIE) return null
        val root = get("/movie/$tmdbId?language=de-DE")
        val localized = root["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val original = root["original_title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val name = localized.ifBlank { original }
        if (name.isBlank()) return null
        val alternatives = listOf(localized, original)
            .filter { it.isNotBlank() && it != name }.distinct()
        val date = root["release_date"]?.jsonPrimitive?.contentOrNull
        val candidate = MetadataCandidate(
            name, MetadataMatcher.parseYear(date), MediaType.MOVIE,
            ExternalIds(tmdb = tmdbId), alternativeTitles = alternatives
        )
        return enrich(candidate)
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
            val localized = (if (type == "tv") obj["name"] else obj["title"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val original = (if (type == "tv") obj["original_name"] else obj["original_title"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = localized.ifBlank { original }
            if (name.isBlank()) continue
            val alternatives = listOf(localized, original)
                .filter { it.isNotBlank() && it != name }.distinct()
            val date = (if (type == "tv") obj["first_air_date"] else obj["release_date"])?.jsonPrimitive?.contentOrNull
            val candidate = MetadataCandidate(
                name, MetadataMatcher.parseYear(date),
                if (type == "tv") MediaType.SHOW else MediaType.MOVIE,
                ExternalIds(tmdb = id), alternativeTitles = alternatives
            )
            return enrich(candidate)
        }
        return null
    }

    /** Episode counts of numbered seasons in TMDB order, for the skip mapping. */
    suspend fun seasonCounts(tvId: Int): List<ServiceSeason> {
        val root = get("/tv/$tvId?language=de-DE")
        val seasons = root["seasons"] as? JsonArray ?: return emptyList()
        val out = ArrayList<ServiceSeason>()
        for (el in seasons) {
            val obj = el as? JsonObject ?: continue
            val number = obj["season_number"]?.jsonPrimitive?.intOrNull ?: continue
            val count = obj["episode_count"]?.jsonPrimitive?.intOrNull ?: continue
            if (number > 0 && count > 0) out.add(ServiceSeason(number, count))
        }
        return out.sortedBy { it.season }
    }

    private fun tmdbType(kind: Kind): String = if (kind == Kind.MOVIE) "movie" else "tv"

    /** Recommendations of one title, with German titles and the original title as alternative. */
    suspend fun recommendations(tmdbId: Int, kind: Kind, limit: Int = 20): List<ExternalTitle> {
        val max = limit.coerceAtLeast(0)
        if (max == 0) return emptyList()
        val type = tmdbType(kind)
        val root = get("/$type/$tmdbId/recommendations?language=de-DE&page=1")
        val results = root["results"] as? JsonArray ?: return emptyList()
        val tv = type == "tv"
        val out = ArrayList<ExternalTitle>()
        for (el in results) {
            if (out.size >= max) break
            val obj = el as? JsonObject ?: continue
            obj["id"]?.jsonPrimitive?.intOrNull ?: continue
            val localized = (if (tv) obj["name"] else obj["title"])
                ?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            val original = (if (tv) obj["original_name"] else obj["original_title"])
                ?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            val name = localized ?: original ?: continue
            val alternatives = listOfNotNull(original?.takeIf { it != name }).distinct()
            val date = (if (tv) obj["first_air_date"] else obj["release_date"])
                ?.jsonPrimitive?.contentOrNull
            out.add(ExternalTitle(name, MetadataMatcher.parseYear(date), alternatives))
        }
        return out
    }

    /** Trailer link of one title, German first, then English; only YouTube videos. */
    suspend fun trailer(tmdbId: Int, kind: Kind): String? {
        val type = tmdbType(kind)
        for (lang in listOf("de-DE", "en-US")) {
            val root = get("/$type/$tmdbId/videos?language=$lang")
            val results = root["results"] as? JsonArray ?: continue
            var bestRank = Int.MAX_VALUE
            var bestLink: String? = null
            for (el in results) {
                val obj = el as? JsonObject ?: continue
                val site = obj["site"]?.jsonPrimitive?.contentOrNull
                if (!site.equals("YouTube", ignoreCase = true)) continue
                val link = Trailers.youtubeWatch(obj["key"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    ?: continue
                val typeName = obj["type"]?.jsonPrimitive?.contentOrNull
                val official = obj["official"]?.jsonPrimitive?.booleanOrNull == true
                val rank = when {
                    typeName == "Trailer" && official -> 1
                    typeName == "Trailer" -> 2
                    typeName == "Teaser" && official -> 3
                    typeName == "Teaser" -> 4
                    else -> continue
                }
                if (rank < bestRank) {
                    bestRank = rank
                    bestLink = link
                }
            }
            if (bestLink != null) return bestLink
        }
        return null
    }

    /** TMDB rating, vote count and age rating of one title in one request. */
    suspend fun ratingAndAge(tmdbId: Int, kind: Kind): RatingAndAge {
        val type = tmdbType(kind)
        val append = if (type == "tv") "content_ratings" else "release_dates"
        val root = get("/$type/$tmdbId?language=de-DE&append_to_response=$append")
        val average = root["vote_average"]?.jsonPrimitive?.doubleOrNull
        val rating = if (average != null && average > 0.0) {
            RatingValue(average, root["vote_count"]?.jsonPrimitive?.intOrNull)
        } else null
        return RatingAndAge(rating, AgeRatings.normalize(certification(type, root)))
    }

    /** TMDB rating and vote count of one title, or null when it has none. */
    suspend fun rating(tmdbId: Int, kind: Kind): RatingValue? =
        ratingAndAge(tmdbId, kind).rating

    /** German age rating first, then the US value as fallback. */
    private fun certification(type: String, root: JsonObject): String? {
        if (type == "tv") {
            val results = (root["content_ratings"] as? JsonObject)
                ?.get("results") as? JsonArray ?: return null
            return pickCertification(results, "rating")
        }
        val results = (root["release_dates"] as? JsonObject)
            ?.get("results") as? JsonArray ?: return null
        for (country in listOf("DE", "US")) {
            val entry = results.firstOrNull {
                (it as? JsonObject)?.get("iso_3166_1")?.jsonPrimitive?.contentOrNull == country
            } as? JsonObject ?: continue
            val dates = entry["release_dates"] as? JsonArray ?: continue
            val rating = dates.mapNotNull { date ->
                (date as? JsonObject)?.get("certification")?.jsonPrimitive?.contentOrNull
                    ?.trim()?.takeIf { it.isNotBlank() && it != "NR" }
            }.firstOrNull()
            if (rating != null) return rating
        }
        return null
    }

    private fun pickCertification(results: JsonArray, field: String): String? {
        for (country in listOf("DE", "US")) {
            val entry = results.firstOrNull {
                (it as? JsonObject)?.get("iso_3166_1")?.jsonPrimitive?.contentOrNull == country
            } as? JsonObject ?: continue
            val rating = entry[field]?.jsonPrimitive?.contentOrNull?.trim()
            if (!rating.isNullOrBlank() && rating != "NR") return rating
        }
        return null
    }

    companion object {
        fun clearCache() = TmdbResponseCache.clear()
    }
}

private object TmdbResponseCache {
    private const val TTL_MS = 10L * 60 * 1000
    private const val MAX_ENTRIES = 256
    private data class Entry(val raw: String, val at: Long)
    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {}

    fun get(key: String, now: Long = System.currentTimeMillis()): String? = synchronized(entries) {
        val entry = entries[key] ?: return null
        if (now - entry.at > TTL_MS) {
            entries.remove(key)
            return null
        }
        entry.raw
    }

    fun put(key: String, raw: String, now: Long = System.currentTimeMillis()) {
        synchronized(entries) {
            entries[key] = Entry(raw, now)
            while (entries.size > MAX_ENTRIES) {
                val it = entries.entries.iterator()
                if (!it.hasNext()) break
                it.next()
                it.remove()
            }
        }
    }

    fun remove(key: String) {
        synchronized(entries) { entries.remove(key) }
    }

    fun clear() {
        synchronized(entries) { entries.clear() }
    }
}
