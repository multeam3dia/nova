package de.nova.player.data

import de.nova.player.core.Kind
import de.nova.player.core.PopularRow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CachedHome(val rows: List<PopularRow>, val savedAt: Long)

@Serializable
data class HomeCacheFile(val kinds: Map<String, CachedHome> = emptyMap())

/**
 * Keeps the last loaded start page per category, also across app restarts.
 * An offline or slow start shows this state instead of an empty error page.
 * File access is passed in, so a unit test can check it without Android.
 */
class HomeSnapshot(
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var loaded = false
    private var data = HomeCacheFile()

    @Synchronized
    private fun load(): HomeCacheFile {
        if (!loaded) {
            loaded = true
            data = read()?.let { text ->
                runCatching { json.decodeFromString(HomeCacheFile.serializer(), text) }.getOrNull()
            } ?: HomeCacheFile()
        }
        return data
    }

    /** Loads the file off the main thread once, before the first screen needs it. */
    @Synchronized
    fun warm() {
        load()
    }

    /** Last loaded groups of [kind], or null when nothing was saved yet. */
    @Synchronized
    fun rows(kind: Kind): List<PopularRow>? {
        val entry = load().kinds[kind.name] ?: return null
        return entry.rows.takeIf { it.isNotEmpty() }
    }

    @Synchronized
    fun savedAt(kind: Kind): Long? = load().kinds[kind.name]?.savedAt

    /** Categories that have a saved start page. */
    @Synchronized
    fun kinds(): Set<Kind> = load().kinds.keys
        .mapNotNull { name -> Kind.entries.firstOrNull { it.name == name } }
        .toSet()

    @Synchronized
    fun put(kind: Kind, rows: List<PopularRow>) {
        if (rows.isEmpty()) return
        val file = load()
        val next = file.kinds.toMutableMap()
        next[kind.name] = CachedHome(rows, now())
        data = HomeCacheFile(next.toMap())
        store()
    }

    @Synchronized
    fun clear() {
        loaded = true
        data = HomeCacheFile()
        store()
    }

    private fun store() {
        runCatching { write(json.encodeToString(HomeCacheFile.serializer(), data)) }
    }
}
