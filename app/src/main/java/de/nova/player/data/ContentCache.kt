package de.nova.player.data

import de.nova.player.core.Details
import de.nova.player.core.Episode
import de.nova.player.core.SourceId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CachedDetails(val details: Details, val savedAt: Long)

@Serializable
data class CachedEpisodes(val episodes: List<Episode>, val savedAt: Long)

@Serializable
data class CacheFile(
    val details: Map<String, CachedDetails> = emptyMap(),
    val episodes: Map<String, CachedEpisodes> = emptyMap(),
    /** Title URL to the season URLs that stay while downloads exist. */
    val pins: Map<String, List<String>> = emptyMap()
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
        /** First version that reads trailer links. Older details are loaded once again. */
        const val TRAILER_SINCE_MS = 1_798_639_959_000L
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
        if (!fresh(entry.savedAt, maxAgeMs)) return null
        // Older versions saved the short meta text of anime pages, which ends
        // with "...". Load the full description once instead.
        if (hasShortAnimeMeta(entry.details)) return null
        // Details from before trailer links existed have none. Load them once
        // again, so the source trailer appears also without external trailers.
        if (entry.details.trailerUrl == null && entry.savedAt < TRAILER_SINCE_MS) return null
        return entry.details
    }

    private fun hasShortAnimeMeta(details: Details): Boolean {
        val text = details.description ?: return false
        return details.source == SourceId.ANIWORLD &&
            text.startsWith("Schaue ") &&
            text.contains("Alle Episoden") &&
            text.trimEnd().endsWith("...")
    }

    /** Details from the cache, also when they are old. For checks against new episodes. */
    @Synchronized
    fun savedDetails(url: String): Details? = load().details[url]?.details

    @Synchronized
    fun savedDetailsAt(url: String): Long? = load().details[url]?.savedAt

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
            val excess = next.size - MAX_ENTRIES
            next.entries.filter { it.key !in file.pins }
                .sortedBy { it.value.savedAt }
                .take(excess)
                .forEach { next.remove(it.key) }
        }
        val pins = if (url in file.pins) {
            val seasons = file.pins[url].orEmpty() + details.seasons.map { it.url }
            file.pins + (url to seasons.distinct())
        } else file.pins
        data = file.copy(details = next, pins = pins)
        store()
    }

    @Synchronized
    fun putEpisodes(seasonUrl: String, episodes: List<Episode>) {
        val file = load()
        val next = file.episodes.toMutableMap()
        next[seasonUrl] = CachedEpisodes(episodes, now())
        if (next.size > MAX_ENTRIES) {
            val pinned = file.pins.values.flatten().toSet()
            val excess = next.size - MAX_ENTRIES
            next.entries.filter { it.key !in pinned }
                .sortedBy { it.value.savedAt }
                .take(excess)
                .forEach { next.remove(it.key) }
        }
        data = file.copy(episodes = next)
        store()
    }

    /**
     * Holds the cached details and episode lists of [pins] (title URL to
     * season URLs) against removal until the title is no longer listed.
     * Pinned pages still expire for online refresh after the TTL, but stay for
     * offline use. A title that is no longer in [pins] loses its cached details
     * and episode lists at once.
     */
    @Synchronized
    fun setPinnedTitles(pins: Map<String, Collection<String>>) {
        val file = load()
        val next = pins.mapValues { it.value.distinct() }
        if (next == file.pins) return
        val removed = file.pins.keys - next.keys
        if (removed.isEmpty()) {
            data = file.copy(pins = next)
            store()
            return
        }
        val details = file.details.toMutableMap()
        val episodes = file.episodes.toMutableMap()
        for (titleUrl in removed) {
            val seasons = buildSet {
                addAll(file.pins[titleUrl].orEmpty())
                details[titleUrl]?.details?.seasons?.forEach { add(it.url) }
            }
            details.remove(titleUrl)
            seasons.forEach { episodes.remove(it) }
        }
        data = file.copy(details = details, episodes = episodes, pins = next)
        store()
    }

    @Synchronized
    fun clear() {
        loaded = true
        data = CacheFile()
        store()
    }

    @Synchronized
    fun pinnedTitles(): Map<String, List<String>> = load().pins

    private fun store() {
        runCatching { write(json.encodeToString(CacheFile.serializer(), data)) }
    }
}
