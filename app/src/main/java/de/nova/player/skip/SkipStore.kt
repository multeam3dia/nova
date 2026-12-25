package de.nova.player.skip

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class SkipStore(
    private val read: () -> String?,
    private val write: (String) -> Unit
) {
    @Serializable
    private data class Entry(
        val key: String,
        val stamps: List<SkipStamp>,
        val fetchedAt: Long,
        val source: String? = null
    )

    data class Cached(val stamps: List<SkipStamp>, val source: String?)

    @Serializable
    private data class StorageFile(
        val format: Int = FORMAT,
        val entries: List<Entry> = emptyList()
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var loaded = false
    private val entries = LinkedHashMap<String, Entry>()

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

    fun get(key: String, now: Long): List<SkipStamp>? = getCached(key, now)?.stamps

    @Synchronized
    fun getCached(key: String, now: Long): Cached? {
        load()
        val entry = entries[key] ?: return null
        val ttl = if (entry.stamps.isEmpty()) EMPTY_TTL_MS else NON_EMPTY_TTL_MS
        val age = now - entry.fetchedAt
        return if (age in 0..ttl) Cached(entry.stamps, entry.source) else null
    }

    @Synchronized
    fun put(key: String, stamps: List<SkipStamp>, now: Long, source: String? = null) {
        load()
        entries[key] = Entry(key, stamps, now, source)
        while (entries.size > MAX_RECORDS) {
            val oldest = entries.entries.minByOrNull { it.value.fetchedAt }?.key ?: break
            entries.remove(oldest)
        }
        save()
    }

    companion object {
        private const val FORMAT = 5
        const val NON_EMPTY_TTL_MS = 7L * 24 * 60 * 60 * 1000
        const val EMPTY_TTL_MS = 6L * 60 * 60 * 1000
        const val MAX_RECORDS = 500

        fun key(query: SkipQuery): String =
            "${query.titleKey}|${query.season ?: 0}|${query.episode}" +
                "|${query.malId ?: 0}|${query.malEpisode ?: 0}" +
                "|${query.tmdbSeason ?: 0}:${query.tmdbEpisode ?: 0}" +
                "|${query.tvdbSeason ?: 0}:${query.tvdbEpisode ?: 0}"
    }
}
