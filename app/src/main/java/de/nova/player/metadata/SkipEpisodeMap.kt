package de.nova.player.metadata

import de.nova.player.core.Net
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A numbered season and its episode count in a service's episode order. */
@Serializable
data class ServiceSeason(val season: Int, val count: Int)

/** One episode in the order of a skip service. */
data class ServiceEpisode(val season: Int, val episode: Int)

@Serializable
data class SeasonCountsRecord(
    val key: String,
    val seasons: List<ServiceSeason> = emptyList(),
    val fetchedAt: Long = 0
)

/** Episode numbers for TheIntroDB (TMDB order) and IntroDB (TVDB aired order). */
data class MappedSkipEpisodes(
    val tmdb: ServiceEpisode? = null,
    val tvdb: ServiceEpisode? = null
)

/** Small file store for TMDB and TVDB season counts. */
class SkipEpisodeMapStore(
    private val read: () -> String?,
    private val write: (String) -> Unit
) {
    @Serializable
    private data class StorageFile(
        val format: Int = FORMAT,
        val entries: List<SeasonCountsRecord> = emptyList()
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var loaded = false
    private val entries = LinkedHashMap<String, SeasonCountsRecord>()

    private fun load() {
        if (loaded) return
        loaded = true
        val raw = read() ?: return
        val file = runCatching { json.decodeFromString<StorageFile>(raw) }.getOrNull() ?: return
        if (file.format != FORMAT) return
        for (entry in file.entries) entries[entry.key] = entry
    }

    private fun save() {
        write(json.encodeToString(StorageFile.serializer(), StorageFile(entries = entries.values.toList())))
    }

    @Synchronized
    fun get(key: String): SeasonCountsRecord? {
        load()
        return entries[key]
    }

    @Synchronized
    fun put(key: String, seasons: List<ServiceSeason>, now: Long) {
        load()
        entries[key] = SeasonCountsRecord(key, seasons, now)
        while (entries.size > MAX_RECORDS) {
            val oldest = entries.entries.minByOrNull { it.value.fetchedAt }?.key ?: break
            entries.remove(oldest)
        }
        save()
    }

    companion object {
        private const val FORMAT = 1
        const val MAX_RECORDS = 300
    }
}

/**
 * Maps an absolute episode number to the season and episode numbers used by
 * TheIntroDB (TMDB order) and IntroDB (TVDB aired order).
 */
class SkipEpisodeMapper(
    private val store: SkipEpisodeMapStore,
    private val fetchTmdb: suspend (Int) -> List<ServiceSeason>,
    private val fetchTvdb: suspend (Int) -> List<ServiceSeason>,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (Throwable) -> Unit = {}
) {
    suspend fun map(absoluteEpisode: Int, tmdbId: Int?, tvdbId: Int?): MappedSkipEpisodes =
        coroutineScope {
            if (absoluteEpisode <= 0) return@coroutineScope MappedSkipEpisodes()
            val tmdbJob = tmdbId?.let { id ->
                async { seasons("tmdb:$id", id, fetchTmdb) }
            }
            val tvdbJob = tvdbId?.let { id ->
                async { seasons("tvdb:$id", id, fetchTvdb) }
            }
            val tmdb = tmdbJob?.await()?.let { mapAbsolute(absoluteEpisode, it) }
            val tvdb = tvdbJob?.await()?.let { mapAbsolute(absoluteEpisode, it) }
            MappedSkipEpisodes(tmdb, tvdb)
        }

    private suspend fun seasons(
        key: String,
        id: Int,
        fetch: suspend (Int) -> List<ServiceSeason>
    ): List<ServiceSeason>? {
        val ts = now()
        val cached = withContext(Dispatchers.IO) { store.get(key) }
        if (cached != null && ts - cached.fetchedAt in 0..TTL_MS && cached.seasons.isNotEmpty()) {
            return cached.seasons
        }
        val fresh = try {
            fetch(id)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            onError(t)
            null
        }
        if (!fresh.isNullOrEmpty()) {
            withContext(Dispatchers.IO) { store.put(key, fresh, ts) }
            return fresh
        }
        return cached?.seasons?.takeIf { it.isNotEmpty() }
    }

    companion object {
        const val TTL_MS = 7L * 24 * 60 * 60 * 1000

        fun mapAbsolute(absoluteEpisode: Int, seasons: List<ServiceSeason>?): ServiceEpisode? {
            if (absoluteEpisode <= 0 || seasons.isNullOrEmpty()) return null
            var left = absoluteEpisode
            for (season in seasons.sortedBy { it.season }) {
                if (season.count <= 0) continue
                if (left <= season.count) return ServiceEpisode(season.season, left)
                left -= season.count
            }
            return null
        }
    }
}

/**
 * Reads TVDB aired-order episode counts. IntroDB documents that its season and
 * episode numbers follow TVDB aired order, not AniWorld/SerienStream seasons.
 */
suspend fun fetchTvdbSeasons(tvdbId: Int): List<ServiceSeason> {
    val base = "https://api.thetvdb.com/series/$tvdbId/episodes"
    val first = parseTvdbPage(Net.apiText("$base?page=1"))
        ?: return emptyList()
    val pages = first.first.coerceIn(1, MAX_TVDB_PAGES)
    val episodes = HashSet<Pair<Int, Int>>()
    episodes.addAll(first.second)
    if (pages > 1) {
        coroutineScope {
            val semaphore = Semaphore(4)
            val rest = (2..pages).map { page ->
                async {
                    semaphore.withPermit {
                        val parsed = parseTvdbPage(Net.apiText("$base?page=$page"))
                            ?: throw IllegalStateException("TVDB-Seite $page unlesbar")
                        parsed.second
                    }
                }
            }.awaitAll()
            for (list in rest) episodes.addAll(list)
        }
    }
    if (episodes.isEmpty()) return emptyList()
    return episodes
        .groupBy({ it.first }, { it.second })
        .map { (season, numbers) -> ServiceSeason(season, numbers.distinct().size) }
        .filter { it.count > 0 }
        .sortedBy { it.season }
}

private fun parseTvdbPage(raw: String): Pair<Int, List<Pair<Int, Int>>>? {
    val root = runCatching { Net.json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
    val last = root["links"]?.jsonObject?.get("last")?.jsonPrimitive?.intOrNull ?: 1
    val data = root["data"] as? JsonArray ?: return null
    val out = ArrayList<Pair<Int, Int>>()
    for (el in data) {
        val obj = el as? JsonObject ?: continue
        val season = obj.int("airedSeason") ?: continue
        val episode = obj.int("airedEpisodeNumber") ?: continue
        if (season > 0 && episode > 0) out.add(season to episode)
    }
    return last to out
}

private const val MAX_TVDB_PAGES = 30

private fun JsonObject.int(key: String): Int? =
    this[key]?.jsonPrimitive?.intOrNull
        ?: this[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
