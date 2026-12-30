package de.nova.player.metadata

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.core.Season
import de.nova.player.core.SourceId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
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

/** One AniSkip rule: main anime episodes [fromStart]..[fromEnd] map to another MAL entry. */
@Serializable
data class MalRelationRule(
    val fromStart: Int,
    val fromEnd: Int,
    val malId: Int,
    val toStart: Int,
    val toEnd: Int
)

/** A numbered source season with its first absolute episode number and episode count. */
@Serializable
data class AnimeSeasonMap(
    val season: Int,
    val url: String,
    val count: Int,
    val start: Int,
    val fetchedAt: Long = 0
)

@Serializable
data class AnimeEpisodeRecord(
    val titleUrl: String,
    val source: SourceId,
    val malId: Int,
    val seasons: List<AnimeSeasonMap> = emptyList(),
    val rules: List<MalRelationRule> = emptyList(),
    val rulesAt: Long = 0,
    val rulesVersion: Int = 0
)

/** An episode of a source season resolved to the MAL entry and its episode number. */
data class MappedMalEpisode(
    val malId: Int,
    val episode: Int,
    val absoluteEpisode: Int,
    val season: Int,
    val number: Int,
    val ruleApplied: Boolean
)

/** Small file store for episode maps, separate from the metadata cache. */
class AnimeEpisodeMapStore(
    private val read: () -> String?,
    private val write: (String) -> Unit
) {
    @Serializable
    private data class StorageFile(
        val format: Int = FORMAT,
        val entries: List<AnimeEpisodeRecord> = emptyList()
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var loaded = false
    private val entries = LinkedHashMap<String, AnimeEpisodeRecord>()

    private fun load() {
        if (loaded) return
        loaded = true
        val raw = read() ?: return
        val file = runCatching { json.decodeFromString<StorageFile>(raw) }.getOrNull() ?: return
        if (file.format != FORMAT) return
        for (entry in file.entries) entries[entry.titleUrl] = entry
    }

    private fun save() {
        write(json.encodeToString(StorageFile.serializer(), StorageFile(entries = entries.values.toList())))
    }

    @Synchronized
    fun get(titleUrl: String): AnimeEpisodeRecord? {
        load()
        return entries[titleUrl]
    }

    /** Saves one season count at once, so a cancelled mapping keeps finished seasons. */
    @Synchronized
    fun putSeason(titleUrl: String, source: SourceId, malId: Int, season: AnimeSeasonMap) {
        load()
        val old = entries[titleUrl]?.takeIf { it.source == source && it.malId == malId }
            ?: AnimeEpisodeRecord(titleUrl, source, malId)
        val seasons = (old.seasons.filter { it.season != season.season } + season)
            .sortedBy { it.season }
        entries[titleUrl] = old.copy(seasons = seasons)
        save()
    }

    @Synchronized
    fun put(record: AnimeEpisodeRecord) {
        load()
        entries[record.titleUrl] = record
        while (entries.size > MAX_RECORDS) {
            val oldest = entries.keys.firstOrNull() ?: break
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
 * Maps a source episode (AniWorld or Serienstream anime) to the MAL episode number.
 *
 * AniWorld and Serienstream restart episode numbers in every season. MAL usually
 * counts all episodes of one entry in a row. The mapper sums the episode counts
 * of the earlier seasons and applies AniSkip's MAL relation rules for anime
 * whose later seasons have their own MAL entry.
 */
class AnimeEpisodeMapper(
    private val store: AnimeEpisodeMapStore,
    private val loadDetails: suspend (SourceId, String) -> Details?,
    private val loadEpisodes: suspend (SourceId, String) -> List<Episode>?,
    private val loadRules: suspend (Int) -> List<MalRelationRule> = ::fetchMalRelationRules,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (Throwable) -> Unit = {},
    private val trace: (String) -> Unit = {}
) {
    private val locks = HashMap<String, Mutex>()

    private suspend fun lockFor(key: String): Mutex = synchronized(locks) {
        locks.getOrPut(key) { Mutex() }
    }

    suspend fun map(
        titleUrl: String,
        source: SourceId,
        malId: Int?,
        season: Int,
        number: Int
    ): MappedMalEpisode? {
        if (malId == null || season <= 0 || number <= 0) return null
        return lockFor(titleUrl).withLock {
            val ts = now()
            var record = withContext(Dispatchers.IO) { store.get(titleUrl) }
                ?.takeIf { it.source == source && it.malId == malId }
                ?: AnimeEpisodeRecord(titleUrl, source, malId)
            val slug = titleUrl.substringAfterLast('/')
            val details = try {
                loadDetails(source, titleUrl)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                onError(t)
                null
            } ?: run {
                trace("Titel-Slug=$slug, Quelle=$source, S$season/E$number: Details fehlen")
                return@withLock null
            }
            val numbered = details.seasons
                .filter { it.number != null && it.number > 0 }
                .sortedBy { it.number }
            if (numbered.none { it.number == season }) {
                trace(
                    "Titel-Slug=$slug, Quelle=$source, S$season/E$number: " +
                        "Staffel fehlt (vorhanden: ${numbered.joinToString(",") { it.number.toString() }})"
                )
                return@withLock null
            }

            val known = record.seasons.associateBy { it.season }.toMutableMap()
            val missing = numbered.filter { s ->
                val n = s.number ?: return@filter false
                if (n >= season) return@filter false
                val cached = known[n]
                cached == null || cached.count <= 0 || ts - cached.fetchedAt > COUNTS_TTL_MS
            }
            if (missing.isNotEmpty()) {
                val fetched = fetchCounts(source, missing) { n, url, count ->
                    withContext(Dispatchers.IO) {
                        store.putSeason(
                            titleUrl, source, malId,
                            AnimeSeasonMap(n, url, count, start = 0, fetchedAt = ts)
                        )
                    }
                }
                for ((n, pair) in fetched) {
                    known[n] = AnimeSeasonMap(n, pair.first, pair.second, 0, ts)
                }
            }

            var before = 0
            val mappedSeasons = ArrayList<AnimeSeasonMap>()
            for (s in numbered) {
                val n = s.number ?: continue
                if (n > season) break
                if (n < season) {
                    val info = known[n] ?: return@withLock null
                    if (info.count <= 0) return@withLock null
                    mappedSeasons.add(info.copy(url = s.url, start = before + 1))
                    before += info.count
                } else {
                    val cached = known[n]
                    mappedSeasons.add(
                        AnimeSeasonMap(n, s.url, cached?.count ?: 0, before + 1, cached?.fetchedAt ?: 0)
                    )
                }
            }
            val targetMap = mappedSeasons.firstOrNull { it.season == season } ?: return@withLock null
            val merged = (known.values.filter { it.season > season } + mappedSeasons)
                .sortedBy { it.season }
            if (merged != record.seasons) {
                record = record.copy(seasons = merged)
                withContext(Dispatchers.IO) { store.put(record) }
            }

            val absolute = targetMap.start + number - 1
            val rules = if (record.rulesAt > 0 && ts - record.rulesAt <= RULES_TTL_MS &&
                record.rulesVersion == RULES_VERSION
            ) {
                record.rules
            } else {
                val fresh = try {
                    loadRules(malId)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    onError(t)
                    null
                }
                if (fresh != null) {
                    record = record.copy(rules = fresh, rulesAt = ts, rulesVersion = RULES_VERSION)
                    withContext(Dispatchers.IO) { store.put(record) }
                    fresh
                } else record.rules
            }
            val rule = rules.firstOrNull { absolute in it.fromStart..it.fromEnd }
            val result = if (rule != null) {
                var mappedEpisode = rule.toStart + (absolute - rule.fromStart)
                if (rule.toEnd > 0) mappedEpisode = mappedEpisode.coerceAtMost(rule.toEnd)
                MappedMalEpisode(
                    malId = rule.malId,
                    episode = mappedEpisode,
                    absoluteEpisode = absolute,
                    season = season,
                    number = number,
                    ruleApplied = true
                )
            } else {
                MappedMalEpisode(malId, absolute, absolute, season, number, ruleApplied = false)
            }
            val ruleText = rule?.let {
                "ja (MAL ${it.malId}, ${it.fromStart}–${it.fromEnd} → ${it.toStart}–${it.toEnd})"
            } ?: "nein"
            trace(
                "Titel-Slug=$slug, Quelle=$source, S$season/E$number, absolut=$absolute, " +
                    "Staffeln=[${mappedSeasons.joinToString(",") { "${it.season}:${it.count}" }}], " +
                    "MAL=$malId, Regel=$ruleText, Ziel=MAL ${result.malId} Folge ${result.episode}"
            )
            result
        }
    }

    /**
     * Absolute episode number from the source's own season counts, without a
     * MAL ID. Used as fallback for the skip-service mapping.
     */
    suspend fun absoluteEpisode(
        titleUrl: String,
        source: SourceId,
        season: Int,
        number: Int
    ): Int? {
        if (season <= 0 || number <= 0) return null
        val slug = titleUrl.substringAfterLast('/')
        val details = try {
            loadDetails(source, titleUrl)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            onError(t)
            null
        } ?: run {
            trace("Titel-Slug=$slug, Quelle=$source, S$season/E$number: Details fehlen (absolute Folge)")
            return null
        }
        val numbered = details.seasons
            .filter { it.number != null && it.number > 0 }
            .sortedBy { it.number }
        if (numbered.none { it.number == season }) {
            trace(
                "Titel-Slug=$slug, Quelle=$source, S$season/E$number: " +
                    "Staffel fehlt (absolute Folge, vorhanden: ${numbered.joinToString(",") { it.number.toString() }})"
            )
            return null
        }
        var before = 0
        val counts = ArrayList<String>()
        for (s in numbered) {
            val n = s.number ?: continue
            if (n >= season) break
            val list = try {
                loadEpisodes(source, s.url)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                onError(t)
                null
            } ?: run {
                trace("Titel-Slug=$slug, Quelle=$source, S$season/E$number: Staffel $n nicht ladbar (absolute Folge)")
                return null
            }
            if (list.isEmpty()) {
                trace("Titel-Slug=$slug, Quelle=$source, S$season/E$number: Staffel $n leer (absolute Folge)")
                return null
            }
            counts.add("$n:${list.size}")
            before += list.size
        }
        val absolute = before + number
        trace(
            "Titel-Slug=$slug, Quelle=$source, S$season/E$number, absolut=$absolute, " +
                "Staffeln=[${counts.joinToString(",")}], MAL=fehlt, ohne MAL-Zuordnung"
        )
        return absolute
    }

    private suspend fun fetchCounts(
        source: SourceId,
        seasons: List<Season>,
        onCount: suspend (Int, String, Int) -> Unit
    ): Map<Int, Pair<String, Int>> {
        return coroutineScope {
            val semaphore = Semaphore(4)
            val jobs = seasons.map { season ->
                async<Pair<Int, Pair<String, Int>>?> {
                    val n = season.number ?: return@async null
                    semaphore.withPermit {
                        val list = try {
                            loadEpisodes(source, season.url)
                        } catch (c: CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            onError(t)
                            null
                        }
                        val count = list?.size ?: 0
                        if (count > 0) {
                            onCount(n, season.url, count)
                            n to (season.url to count)
                        } else null
                    }
                }
            }
            jobs.awaitAll().filterNotNull().toMap()
        }
    }

    companion object {
        const val RULES_TTL_MS = 7L * 24 * 60 * 60 * 1000
        const val COUNTS_TTL_MS = 7L * 24 * 60 * 60 * 1000
        // Version 1 reads open-ended rules. Older cached rule lists are stale.
        const val RULES_VERSION = 1
    }
}

/** Reads AniSkip's relation rules that map main MAL episodes to other MAL entries. */
suspend fun fetchMalRelationRules(malId: Int): List<MalRelationRule> {
    val raw = try {
        Net.apiText("https://api.aniskip.com/v2/relation-rules/$malId")
    } catch (e: HttpError) {
        if (e.code == 404) return emptyList()
        throw e
    }
    val root = runCatching { Net.json.parseToJsonElement(raw).jsonObject }.getOrNull()
        ?: return emptyList()
    if (root["found"]?.jsonPrimitive?.contentOrNull == "false") return emptyList()
    val rules = root["rules"] as? JsonArray ?: return emptyList()
    val out = ArrayList<MalRelationRule>()
    for (el in rules) {
        val obj = el as? JsonObject ?: continue
        val from = obj["from"] as? JsonObject ?: continue
        val to = obj["to"] as? JsonObject ?: continue
        val fromStart = from.int("start") ?: continue
        // Open-ended rules only carry a start. They cover the rest of the main entry.
        val fromEnd = from.int("end") ?: Int.MAX_VALUE
        val targetMal = to.int("malId") ?: continue
        val toStart = to.int("start") ?: continue
        val toEnd = to.int("end") ?: Int.MAX_VALUE
        if (fromStart <= 0 || fromEnd < fromStart || targetMal <= 0 || toStart <= 0 || toEnd < toStart) continue
        out.add(MalRelationRule(fromStart, fromEnd, targetMal, toStart, toEnd))
    }
    return out.sortedBy { it.fromStart }
}

private fun JsonObject.int(key: String): Int? =
    this[key]?.jsonPrimitive?.intOrNull
        ?: this[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
