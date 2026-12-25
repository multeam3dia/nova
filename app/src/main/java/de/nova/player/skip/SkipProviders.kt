package de.nova.player.skip

import de.nova.player.core.HttpError
import de.nova.player.core.Kind
import de.nova.player.core.Net
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

class AniSkipProvider : SkipProvider {
    override val name = "AniSkip"
    override val supportedKinds = setOf(Kind.ANIME)

    private data class Candidate(val stamp: SkipStamp, val lengthSec: Double?)

    override suspend fun fetch(query: SkipQuery): List<SkipStamp> {
        if (query.kind != Kind.ANIME) return emptyList()
        val malId = query.malId ?: return emptyList()
        val episode = query.malEpisode ?: query.absoluteEpisode ?: query.episode
        val actualSec = query.durationMs / 1000.0
        // First ask across every release, then keep the entry closest to our
        // video length. When an entry does not fit or none fits, ask AniSkip
        // for our length too and merge both sets per type.
        val all = request(malId, episode, 0L)
        if (all.isEmpty()) return emptyList()
        val first = selectMatching(all, actualSec)
        val outside = all.any {
            val length = it.lengthSec
            length == null || length <= 0 || abs(length - actualSec) > LENGTH_TOLERANCE_SEC
        }
        if (first.isNotEmpty() && !outside) return clean(first)
        // Some entries came from another release, or none matched. Ask the API
        // with our own length and merge both sets per type by closest length.
        val fallback = request(malId, episode, (query.durationMs / 1000).coerceAtLeast(1L))
        return clean(selectMatching(all + fallback, actualSec))
    }

    private suspend fun request(malId: Int, episode: Int, lengthSec: Long): List<Candidate> {
        val url = "https://api.aniskip.com/v2/skip-times/$malId/$episode?" +
            "types[]=op&types[]=ed&types[]=mixed-op&types[]=mixed-ed&types[]=recap&episodeLength=$lengthSec"
        val raw = try {
            Net.apiText(url)
        } catch (e: HttpError) {
            if (e.code == 404) return emptyList()
            throw e
        }
        val root = Net.json.parseToJsonElement(raw).jsonObject
        if (root.bool("found") == false) return emptyList()
        val results = root["results"] as? JsonArray ?: return emptyList()
        val out = ArrayList<Candidate>()
        for (el in results) {
            val obj = el as? JsonObject ?: continue
            val interval = obj["interval"] as? JsonObject ?: continue
            val start = interval.double("startTime")?.let { (it * 1000.0).roundToLong() } ?: continue
            val end = interval.double("endTime")?.let { (it * 1000.0).roundToLong() } ?: continue
            val type = when (obj.str("skipType")) {
                "op" -> SkipType.OPENING
                "ed" -> SkipType.ENDING
                "recap" -> SkipType.RECAP
                "mixed-op" -> SkipType.MIXED_OPENING
                "mixed-ed" -> SkipType.MIXED_ENDING
                else -> continue
            }
            val stamp = validStamp(type, start, end) ?: continue
            out.add(Candidate(stamp, obj.double("episodeLength")))
        }
        return out
    }

    private fun selectMatching(candidates: List<Candidate>, actualSec: Double): List<SkipStamp> {
        val known = candidates.filter {
            val length = it.lengthSec
            length != null && length > 0 && abs(length - actualSec) <= LENGTH_TOLERANCE_SEC
        }
        val pool = if (known.isNotEmpty()) known else candidates.filter { it.lengthSec == null }
        return pool.groupBy { it.stamp.type }.values.mapNotNull { group ->
            group.minByOrNull { candidate ->
                candidate.lengthSec?.let { abs(it - actualSec) } ?: Double.MAX_VALUE
            }?.stamp
        }
    }

    companion object {
        /** AniSkip's own episodeLength search window is about ±20 seconds. */
        const val LENGTH_TOLERANCE_SEC = 20.0
    }
}

class TheIntroDbProvider : SkipProvider {
    override val name = "TheIntroDB"
    override val supportedKinds = setOf(Kind.MOVIE, Kind.SERIES, Kind.ANIME)

    override suspend fun fetch(query: SkipQuery): List<SkipStamp> {
        val idPart = when {
            query.tmdbId != null -> "tmdb_id=${query.tmdbId}"
            !query.imdbId.isNullOrBlank() -> "imdb_id=${enc(query.imdbId)}"
            else -> return emptyList()
        }
        val seasonPart = if (query.kind != Kind.MOVIE) {
            val season = if (query.tmdbId != null) {
                query.tmdbSeason ?: query.season
            } else query.season ?: return emptyList()
            val episode = if (query.tmdbId != null) {
                query.tmdbEpisode ?: query.episode
            } else query.episode
            "&season=$season&episode=$episode"
        } else ""
        val durationPart = if (query.durationMs > 0) "&duration_ms=${query.durationMs}" else ""
        val url = "https://api.theintrodb.org/v4/media?$idPart$seasonPart$durationPart"
        val raw = try {
            Net.apiText(url)
        } catch (e: HttpError) {
            if (e.code == 404) return emptyList()
            throw e
        }
        val root = Net.json.parseToJsonElement(raw).jsonObject
        val out = ArrayList<SkipStamp>()
        addSegments(root["intro"], SkipType.INTRO, out)
        addSegments(root["credits"], SkipType.CREDITS, out)
        addSegments(root["recap"], SkipType.RECAP, out)
        addSegments(root["preview"], SkipType.PREVIEW, out)
        return clean(out)
    }
}

class IntroDbProvider : SkipProvider {
    override val name = "IntroDB"
    override val supportedKinds = setOf(Kind.SERIES, Kind.ANIME)

    override suspend fun fetch(query: SkipQuery): List<SkipStamp> {
        val imdb = query.imdbId?.takeIf { it.isNotBlank() } ?: return emptyList()
        val season = query.tvdbSeason ?: query.season ?: return emptyList()
        val episode = query.tvdbEpisode ?: query.episode
        val url = "https://api.introdb.app/segments?imdb_id=${enc(imdb)}&season=$season&episode=$episode"
        val root = Net.json.parseToJsonElement(Net.apiText(url)).jsonObject
        val out = ArrayList<SkipStamp>()
        addSegments(root["intro"], SkipType.INTRO, out, skipLowConfidence = true)
        addSegments(root["recap"], SkipType.RECAP, out, skipLowConfidence = true)
        addSegments(root["outro"], SkipType.ENDING, out, skipLowConfidence = true)
        return clean(out)
    }
}

class AnimeSkipProvider(
    private val clientId: suspend () -> String
) : SkipProvider {
    override val name = "AnimeSkip"
    override val supportedKinds = setOf(Kind.ANIME)

    private data class Timestamp(val at: Double, val type: SkipType)
    private data class ShowEpisode(
        val number: String?,
        val absoluteNumber: String?,
        val season: String?,
        val timestamps: List<Timestamp>
    )
    private data class Show(
        val name: String?,
        val originalName: String?,
        val episodes: List<ShowEpisode>
    )
    private data class CachedShow(val at: Long, val show: Show?)

    private val cache = HashMap<String, CachedShow>()

    override suspend fun fetch(query: SkipQuery): List<SkipStamp> {
        if (query.kind != Kind.ANIME) return emptyList()
        val id = clientId().trim()
        if (id.isEmpty()) return emptyList()
        val normalized = asciiName(query.title)
        val now = System.currentTimeMillis()
        val cached = synchronized(cache) {
            cache[normalized]?.takeIf { now - it.at < SHOW_CACHE_MS }
        }
        val show = if (cached != null) {
            cached.show
        } else {
            val gql = "query { searchShows(search: ${JsonPrimitive(query.title)}, limit: 1) { " +
                "name originalName seasonCount episodeCount baseDuration " +
                "episodes { number absoluteNumber season baseDuration timestamps { at type { name } } } } }"
            val body = buildJsonObject { put("query", gql) }.toString()
            val raw = Net.apiPostJson(
                "https://api.anime-skip.com/graphql",
                body,
                mapOf("X-Client-ID" to id, "Accept" to "*/*")
            )
            val root = Net.json.parseToJsonElement(raw).jsonObject
            val data = root["data"] as? JsonObject
            val shows = data?.get("searchShows") as? JsonArray
            if (data == null || shows == null || root["errors"] != null) {
                error("AnimeSkip Antwort ungültig")
            }
            val match = shows
                .mapNotNull { it as? JsonObject }
                .firstOrNull { show ->
                    asciiName(show.str("name").orEmpty()) == normalized ||
                        asciiName(show.str("originalName").orEmpty()) == normalized
                }
                ?.let(::parseShow)
            synchronized(cache) {
                if (cache.size >= MAX_CACHED_SHOWS && normalized !in cache) {
                    cache.entries.removeAll { now - it.value.at >= SHOW_CACHE_MS }
                    if (cache.size >= MAX_CACHED_SHOWS) {
                        cache.entries.minByOrNull { it.value.at }?.let { cache.remove(it.key) }
                    }
                }
                cache[normalized] = CachedShow(now, match)
            }
            match
        } ?: return emptyList()

        val targetAbs = query.absoluteEpisode ?: query.episode
        val episode = show.episodes.firstOrNull {
            it.absoluteNumber?.toIntOrNull() == targetAbs
        } ?: show.episodes.firstOrNull {
            it.number?.toIntOrNull() == query.episode &&
                (query.season == null || it.season == null || it.season.toIntOrNull() == query.season)
        } ?: return emptyList()

        val out = ArrayList<SkipStamp>()
        for (i in episode.timestamps.indices) {
            val ts = episode.timestamps[i]
            val start = (ts.at * 1000.0).roundToLong()
            val end = if (i + 1 < episode.timestamps.size) {
                (episode.timestamps[i + 1].at * 1000.0).roundToLong()
            } else query.durationMs
            validStamp(ts.type, start, end)?.let { out.add(it) }
        }
        return clean(out)
    }

    private fun parseShow(obj: JsonObject): Show {
        val episodes = (obj["episodes"] as? JsonArray).orEmpty().mapNotNull ep@{ el ->
            val ep = el as? JsonObject ?: return@ep null
            val timestamps = (ep["timestamps"] as? JsonArray).orEmpty().mapNotNull ts@{ tsEl ->
                val ts = tsEl as? JsonObject ?: return@ts null
                val at = ts.double("at") ?: return@ts null
                val typeName = (ts["type"] as? JsonObject)?.str("name") ?: return@ts null
                val type = mapTimestampType(typeName) ?: return@ts null
                Timestamp(at, type)
            }.sortedBy { it.at }
            ShowEpisode(
                number = ep.str("number"),
                absoluteNumber = ep.str("absoluteNumber"),
                season = ep.str("season"),
                timestamps = timestamps
            )
        }
        return Show(obj.str("name"), obj.str("originalName"), episodes)
    }

    private fun mapTimestampType(name: String): SkipType? = when (name.trim().lowercase(Locale.ROOT)) {
        "intro", "new intro" -> SkipType.INTRO
        "recap" -> SkipType.RECAP
        "credits" -> SkipType.CREDITS
        "preview" -> SkipType.PREVIEW
        "mixed credits" -> SkipType.MIXED_ENDING
        else -> null
    }

    private fun asciiName(text: String): String =
        text.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }

    companion object {
        private const val SHOW_CACHE_MS = 60L * 60 * 1000
        private const val MAX_CACHED_SHOWS = 96
    }
}

private fun enc(value: String): String =
    java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

private fun clean(stamps: List<SkipStamp>): List<SkipStamp> =
    stamps.filter { it.startMs >= 0 && it.endMs > it.startMs }.sortedBy { it.startMs }

private fun validStamp(type: SkipType, start: Long, end: Long): SkipStamp? =
    if (start >= 0 && end > start) SkipStamp(type, start, end) else null

private fun addSegments(
    value: JsonElement?,
    type: SkipType,
    out: MutableList<SkipStamp>,
    skipLowConfidence: Boolean = false
) {
    val objects: List<JsonObject> = when (value) {
        is JsonObject -> listOf(value)
        is JsonArray -> value.filterIsInstance<JsonObject>()
        else -> return
    }
    for (obj in objects) {
        if (skipLowConfidence) {
            val confidence = obj.double("confidence")
            if (confidence != null && confidence < 0.5) continue
        }
        val start = obj.long("start_ms") ?: obj.double("start_sec")?.let { (it * 1000.0).roundToLong() } ?: continue
        val end = obj.long("end_ms") ?: obj.double("end_sec")?.let { (it * 1000.0).roundToLong() } ?: continue
        validStamp(type, start, end)?.let { out.add(it) }
    }
}

private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull

private fun JsonObject.bool(key: String): Boolean? =
    this[key]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()

private fun JsonObject.double(key: String): Double? {
    val p = this[key]?.jsonPrimitive ?: return null
    return p.doubleOrNull ?: p.contentOrNull?.toDoubleOrNull()
}

private fun JsonObject.long(key: String): Long? {
    val p = this[key]?.jsonPrimitive ?: return null
    return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
}

