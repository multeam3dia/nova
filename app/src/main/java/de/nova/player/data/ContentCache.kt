package de.nova.player.data

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.Kind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CachedDetails(val details: Details, val savedAt: Long)

@Serializable
data class CachedEpisodes(val episodes: List<Episode>, val savedAt: Long)

@Serializable
data class CacheFile(
    val details: Map<String, CachedDetails> = emptyMap(),
    val episodes: Map<String, CachedEpisodes> = emptyMap()
)

/**
 * Keeps title details and episode lists for a while, also across app restarts.
 * The file access is passed in, so a unit test can check the cache without Android.
 */
class ContentCache(
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var loaded = false
    private var data = CacheFile()

    companion object {
        /** Details and episode lists change rarely, so six hours are fine. */
        const val TTL_MS = 6 * 60 * 60 * 1000L
        const val MAX_ENTRIES = 200
    }

    @Synchronized
    private fun load(): CacheFile {
        if (!loaded) {
            loaded = true
            data = read()?.let { text ->
                runCatching { json.decodeFromString(CacheFile.serializer(), text) }.getOrNull()
            } ?: CacheFile()
        }
        return data
    }

    private fun fresh(savedAt: Long, maxAgeMs: Long): Boolean {
        val age = now() - savedAt
        return age in 0..maxAgeMs
    }

    /** Details from the cache, or null when they are missing or too old. */
    @Synchronized
    fun details(url: String, maxAgeMs: Long = TTL_MS): Details? {
        val entry = load().details[url] ?: return null
        return entry.details.takeIf { fresh(entry.savedAt, maxAgeMs) }
    }

    /** Details from the cache, also when they are old. For checks against new episodes. */
    @Synchronized
    fun savedDetails(url: String): Details? = load().details[url]?.details

    @Synchronized
    fun savedDetailsAt(url: String): Long? = load().details[url]?.savedAt

    /** IMDb IDs of all saved details of one catalog. */
    @Synchronized
    fun savedImdbIds(kind: Kind): Set<String> {
        val out = HashSet<String>()
        for (entry in load().details.values) {
            val details = entry.details
            if (details.kind != kind) continue
            val imdb = details.imdbId
            if (!imdb.isNullOrBlank()) out.add(imdb)
        }
        return out
    }

    /** Episode list from the cache, or null when it is missing or too old. */
    @Synchronized
    fun episodes(seasonUrl: String, maxAgeMs: Long = TTL_MS): List<Episode>? {
        val entry = load().episodes[seasonUrl] ?: return null
        return entry.episodes.takeIf { fresh(entry.savedAt, maxAgeMs) }
    }

    /** Episode list from the cache, also when it is old. */
    @Synchronized
    fun savedEpisodes(seasonUrl: String): List<Episode>? = load().episodes[seasonUrl]?.episodes

    @Synchronized
    fun savedEpisodesAt(seasonUrl: String): Long? = load().episodes[seasonUrl]?.savedAt

    /** True when the cached list of [seasonUrl] is missing or older than [maxAgeMs]. */
    @Synchronized
    fun savedEpisodesOlderThan(seasonUrl: String, maxAgeMs: Long): Boolean {
        val savedAt = load().episodes[seasonUrl]?.savedAt ?: return true
        return now() - savedAt >= maxAgeMs
    }

    @Synchronized
    fun putDetails(url: String, details: Details) {
        val file = load()
        val next = file.details.toMutableMap()
        next[url] = CachedDetails(details, now())
        if (next.size > MAX_ENTRIES) {
            next.entries.sortedBy { it.value.savedAt }
                .take(next.size - MAX_ENTRIES)
                .forEach { next.remove(it.key) }
        }
        data = file.copy(details = next)
        store()
    }

    @Synchronized
    fun putEpisodes(seasonUrl: String, episodes: List<Episode>) {
        val file = load()
        val next = file.episodes.toMutableMap()
        next[seasonUrl] = CachedEpisodes(episodes, now())
        if (next.size > MAX_ENTRIES) {
            next.entries.sortedBy { it.value.savedAt }
                .take(next.size - MAX_ENTRIES)
                .forEach { next.remove(it.key) }
        }
        data = file.copy(episodes = next)
        store()
    }

    @Synchronized
    fun clear() {
        loaded = true
        data = CacheFile()
        store()
    }

    private fun store() {
        runCatching { write(json.encodeToString(CacheFile.serializer(), data)) }
    }
}
