package de.nova.player.data

import android.content.Context
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class ProgressEntry(
    val key: String,
    val title: String,
    val showTitle: String,
    val url: String,
    val source: String,
    val kind: String,
    val poster: String? = null,
    val season: Int = 0,
    val number: Int = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAt: Long = 0
) {
    val finished: Boolean get() = durationMs > 0 && positionMs > durationMs * 0.94
    val percent: Float
        get() = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
}

@Serializable
data class WatchEntry(
    val url: String,
    val title: String,
    val poster: String? = null,
    val source: String,
    val kind: String,
    val addedAt: Long = 0
)

@Serializable
private data class Snapshot(
    val progress: Map<String, ProgressEntry> = emptyMap(),
    val watchlist: Map<String, WatchEntry> = emptyMap()
)

/**
 * Keeps resume positions and the watchlist in one small JSON file. It stays
 * readable and survives app updates without a database migration.
 */
class LibraryStore(context: Context) {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val file = File(context.filesDir, "library.json")
    private val mutex = Mutex()

    private val _progress = MutableStateFlow<Map<String, ProgressEntry>>(emptyMap())
    val progress: StateFlow<Map<String, ProgressEntry>> = _progress.asStateFlow()

    private val _watchlist = MutableStateFlow<Map<String, WatchEntry>>(emptyMap())
    val watchlist: StateFlow<Map<String, WatchEntry>> = _watchlist.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!file.exists()) return@withLock
            val snapshot = runCatching {
                json.decodeFromString<Snapshot>(file.readText())
            }.getOrNull() ?: return@withLock
            _progress.value = snapshot.progress
            _watchlist.value = snapshot.watchlist
        }
    }

    suspend fun saveProgress(entry: ProgressEntry) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val merged = _progress.value.toMutableMap()
            merged[entry.key] = entry
            _progress.value = merged
            persist()
        }
    }

    suspend fun progressFor(key: String): ProgressEntry? = _progress.value[key]

    suspend fun removeProgress(key: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!_progress.value.containsKey(key)) return@withLock
            _progress.value = _progress.value - key
            persist()
        }
    }

    suspend fun toggleWatch(url: String, make: () -> WatchEntry) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = _watchlist.value
            _watchlist.value = if (current.containsKey(url)) current - url
            else current + (url to make())
            persist()
        }
    }

    fun isWatched(url: String): Boolean = _watchlist.value.containsKey(url)

    private fun persist() {
        val snapshot = Snapshot(_progress.value, _watchlist.value)
        runCatching { file.writeText(json.encodeToString(snapshot)) }
    }

    companion object {
        fun sourceName(id: SourceId): String = id.name

        fun kindName(kind: Kind): String = kind.name

        fun sourceOf(name: String): SourceId =
            runCatching { SourceId.valueOf(name) }.getOrDefault(SourceId.ANIWORLD)

        fun kindOf(name: String): Kind =
            runCatching { Kind.valueOf(name) }.getOrDefault(Kind.ANIME)
    }
}
