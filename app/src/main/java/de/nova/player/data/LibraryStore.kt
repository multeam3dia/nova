package de.nova.player.data

import android.content.Context
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.db.LibraryDao
import de.nova.player.data.db.NovaDatabase
import de.nova.player.data.db.ProgressEntity
import de.nova.player.data.db.WatchEntity
import de.nova.player.source.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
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
    val updatedAt: Long = 0,
    /** True when the user removed the title from "Weiterschauen". */
    val hidden: Boolean = false
) {
    val finished: Boolean get() = durationMs > 0 && positionMs > durationMs * 0.94
    val percent: Float
        get() = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
}

enum class WriteSource { MANUAL, PLAYBACK, REMOTE }

data class LibraryChange(
    val source: WriteSource,
    val saved: List<ProgressEntry> = emptyList(),
    val removed: List<ProgressEntry> = emptyList()
)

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
data class LibrarySnapshot(
    val progress: Map<String, ProgressEntry> = emptyMap(),
    val watchlist: Map<String, WatchEntry> = emptyMap()
)

/** Runs a library load and reports an error, but never swallows cancellation. */
suspend fun runLibraryLoad(load: suspend () -> Unit, onError: (Throwable) -> Unit) {
    try {
        load()
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        onError(t)
    }
}

/** Reads the old JSON file. Kept separate so a test can check it without Android. */
object LegacyLibrary {

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): LibrarySnapshot? =
        runCatching { json.decodeFromString<LibrarySnapshot>(text) }.getOrNull()

    fun encode(snapshot: LibrarySnapshot): String =
        json.encodeToString(LibrarySnapshot.serializer(), snapshot)
}

private fun ProgressEntry.toEntity(profile: String) = ProgressEntity(
    profile = profile,
    episodeKey = key,
    title = title,
    showTitle = showTitle,
    url = url,
    source = source,
    kind = kind,
    poster = poster,
    season = season,
    number = number,
    positionMs = positionMs,
    durationMs = durationMs,
    updatedAt = updatedAt,
    hidden = hidden
)

private fun ProgressEntity.toDomain() = ProgressEntry(
    key = episodeKey,
    title = title,
    showTitle = showTitle,
    url = url,
    source = source,
    kind = kind,
    poster = poster,
    season = season,
    number = number,
    positionMs = positionMs,
    durationMs = durationMs,
    updatedAt = updatedAt,
    hidden = hidden
)

private fun WatchEntry.toEntity(profile: String) = WatchEntity(
    profile = profile,
    url = url,
    title = title,
    poster = poster,
    source = source,
    kind = kind,
    addedAt = addedAt
)

private fun WatchEntity.toDomain() = WatchEntry(
    url = url,
    title = title,
    poster = poster,
    source = source,
    kind = kind,
    addedAt = addedAt
)

/**
 * Resume positions and watchlist live in a Room database. Screens still read two
 * maps, so the rest of the app does not need to know about tables.
 */
class LibraryStore(
    private val context: Context,
    private val profile: String = DEFAULT_PROFILE,
    private val onChange: (LibraryChange) -> Unit = {}
) {

    private val dao: LibraryDao = NovaDatabase.get(context).libraryDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val importLock = Mutex()
    private val progressLock = Mutex()
    private val watchLock = Mutex()

    @Volatile
    private var imported = false

    private val _progress = MutableStateFlow<Map<String, ProgressEntry>>(emptyMap())
    val progress: StateFlow<Map<String, ProgressEntry>> = _progress.asStateFlow()

    private val _watchlist = MutableStateFlow<Map<String, WatchEntry>>(emptyMap())
    val watchlist: StateFlow<Map<String, WatchEntry>> = _watchlist.asStateFlow()

    // False until the first read of the progress table, so a detail screen
    // never picks season 1 while the stored progress is still loading.
    private val _progressLoaded = MutableStateFlow(false)
    val progressLoaded: StateFlow<Boolean> = _progressLoaded.asStateFlow()

    // False until the first read from the database, so a check at app start
    // never runs on an empty watchlist.
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        scope.launch {
            // The old JSON file belongs to the default profile. Import it before
            // the first read, so the first progress value is already complete.
            if (profile == DEFAULT_PROFILE) {
                try {
                    load()
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    Diagnose.record("Altdatei", t)
                }
            }
            launch {
                dao.progress(profile).collect { rows ->
                    _progress.value = rows.associate { it.episodeKey to it.toDomain() }
                    _progressLoaded.value = true
                }
            }
            launch {
                dao.watchlist(profile).collect { rows ->
                    _watchlist.value = rows.associate { it.url to it.toDomain() }
                    _loaded.value = true
                }
            }
        }
    }

    /** Brings the old JSON file into the database, once. */
    suspend fun load() = withContext(Dispatchers.IO) {
        importLock.withLock {
            if (profile != DEFAULT_PROFILE) return@withLock
            if (imported) return@withLock
            imported = true
            val legacy = File(context.filesDir, "library.json")
            if (!legacy.exists()) return@withLock
            val snapshot = LegacyLibrary.parse(legacy.readText()) ?: return@withLock
            if (snapshot.progress.isNotEmpty()) {
                dao.upsertProgress(snapshot.progress.values.map { it.toEntity(profile) })
            }
            if (snapshot.watchlist.isNotEmpty()) {
                dao.upsertWatch(snapshot.watchlist.values.map { it.toEntity(profile) })
            }
            val done = File(context.filesDir, "library.json.migrated")
            legacy.renameTo(done)
        }
    }

    suspend fun saveProgress(
        entry: ProgressEntry,
        source: WriteSource = WriteSource.MANUAL
    ) = withContext(Dispatchers.IO) {
        progressLock.withLock { dao.upsertProgress(entry.toEntity(profile)) }
        if (source == WriteSource.MANUAL) {
            onChange(LibraryChange(source, saved = listOf(entry)))
        }
    }

    /** Saves several progress entries at once, e.g. a whole season as watched. */
    suspend fun saveProgress(
        entries: List<ProgressEntry>,
        source: WriteSource = WriteSource.MANUAL
    ) = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) return@withContext
        progressLock.withLock {
            dao.upsertProgress(entries.map { it.toEntity(profile) })
        }
        if (source == WriteSource.MANUAL) {
            onChange(LibraryChange(source, saved = entries))
        }
    }

    suspend fun progressFor(key: String): ProgressEntry? =
        _progress.value[key] ?: withContext(Dispatchers.IO) {
            dao.progressFor(profile, key)?.toDomain()
        }

    suspend fun toggleWatch(url: String, make: () -> WatchEntry) = withContext(Dispatchers.IO) {
        // The map is updated at once, so the button shows the new state
        // without waiting for the database. One lock keeps fast double taps
        // in order, so the last tap wins and the database matches the map.
        watchLock.withLock {
            val old = _watchlist.value
            if (old.containsKey(url)) {
                _watchlist.value = old - url
                dao.deleteWatch(profile, url)
            } else {
                val entry = make()
                _watchlist.value = old + (url to entry)
                dao.upsertWatch(entry.toEntity(profile))
            }
        }
    }

    /** Removes the entry at once, so the row disappears without a wait. */
    fun removeWatch(url: String) {
        scope.launch {
            watchLock.withLock {
                val old = _watchlist.value
                if (!old.containsKey(url)) return@withLock
                _watchlist.value = old - url
                dao.deleteWatch(profile, url)
            }
        }
    }

    fun removeProgress(key: String, source: WriteSource = WriteSource.MANUAL) {
        val old = _progress.value
        val removed = old[key] ?: return
        _progress.value = old - key
        scope.launch { progressLock.withLock { dao.deleteProgress(profile, key) } }
        if (source == WriteSource.MANUAL) {
            onChange(LibraryChange(source, removed = listOf(removed)))
        }
    }

    /** Removes several progress entries at once, e.g. a season set to unwatched. */
    fun removeProgress(keys: Collection<String>, source: WriteSource = WriteSource.MANUAL) {
        val old = _progress.value
        val removed = keys.distinct().mapNotNull { old[it] }
        if (removed.isEmpty()) return
        _progress.value = old - removed.map { it.key }.toSet()
        scope.launch { progressLock.withLock { dao.deleteProgress(profile, removed.map { it.key }) } }
        if (source == WriteSource.MANUAL) {
            onChange(LibraryChange(source, removed = removed))
        }
    }

    /**
     * Hides finished entries from "Weiterschauen" and keeps the watched
     * history. Playing an entry again writes a new, visible progress entry.
     */
    fun hideProgress(keys: Collection<String>) {
        val unique = keys.distinct().filter { _progress.value[it]?.hidden == false }
        if (unique.isEmpty()) return
        val wanted = unique.toSet()
        _progress.value = _progress.value.mapValues { (key, entry) ->
            if (key in wanted) entry.copy(hidden = true) else entry
        }
        scope.launch { progressLock.withLock { dao.hideProgress(profile, unique) } }
    }

    /**
     * When "Weiterschauen" in "Meine Liste" has more than [limit] titles,
     * the oldest ones leave it and become saved-list titles. Their watched
     * history stays, the progress entries are only hidden.
     */
    suspend fun enforceContinueLimit(limit: Int) = withContext(Dispatchers.IO) {
        progressLock.withLock {
            watchLock.withLock inner@ {
                val current = _progress.value
                val existing = _watchlist.value
                val plan = LibraryLogic.convertContinueOverflow(
                    progress = current,
                    limit = limit,
                    inWatchlist = existing.keys,
                    titleUrlOf = { entry ->
                        runCatching {
                            Sources.byId(LibraryStore.sourceOf(entry.source)).titleUrl(entry.url)
                        }.getOrDefault(entry.url)
                    },
                    now = System.currentTimeMillis()
                )
                if (plan.hideKeys.isEmpty() && plan.add.isEmpty()) return@inner
                if (plan.hideKeys.isNotEmpty()) {
                    dao.hideProgress(profile, plan.hideKeys.toList())
                    _progress.value = current.mapValues { (key, item) ->
                        if (key in plan.hideKeys) item.copy(hidden = true) else item
                    }
                }
                if (plan.add.isNotEmpty()) {
                    dao.upsertWatch(plan.add.map { it.toEntity(profile) })
                    _watchlist.value = existing + plan.add.associateBy { it.url }
                }
            }
        }
    }

    fun isWatched(url: String): Boolean = _watchlist.value.containsKey(url)

    /** The entries of this profile as backup file text, plus the app settings. */
    fun exportBackup(now: Long, settings: BackupSettings? = null): String =
        BackupLogic.encode(_progress.value.values, _watchlist.value.values, now, settings)

    /**
     * Merges the entries of a backup into this profile. A local entry stays
     * when it is newer; only new or newer backup entries are written. Returns
     * the number of progress and watchlist entries that were taken over.
     */
    suspend fun importBackup(backup: LibraryBackup): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            // Old file first, then wait for both lists. A backup must merge with
            // the stored rows, never with the empty start values of the flows.
            load()
            val counts = BackupLogic.afterLoaded(_progressLoaded, _loaded) {
                importLock.withLock {
                    val progress = backup.progress.filter {
                        it.key.isNotBlank() && it.url.isNotBlank()
                    }
                    val watchlist = backup.watchlist.filter {
                        it.url.isNotBlank() && it.title.isNotBlank()
                    }
                    val newerProgress = BackupLogic.mergeProgress(_progress.value, progress)
                    val newerWatch = BackupLogic.mergeWatchlist(_watchlist.value, watchlist)
                    if (newerProgress.isNotEmpty()) {
                        progressLock.withLock {
                            dao.upsertProgress(newerProgress.map { it.toEntity(profile) })
                            _progress.value =
                                _progress.value + newerProgress.associateBy { it.key }
                        }
                    }
                    if (newerWatch.isNotEmpty()) {
                        watchLock.withLock {
                            dao.upsertWatch(newerWatch.map { it.toEntity(profile) })
                            _watchlist.value =
                                _watchlist.value + newerWatch.associateBy { it.url }
                        }
                    }
                    newerProgress.size to newerWatch.size
                }
            } ?: throw IllegalStateException("Die gespeicherten Listen sind noch nicht geladen.")
            counts
        }

    companion object {
        const val DEFAULT_PROFILE = "standard"

        fun sourceName(id: SourceId): String = id.name

        fun kindName(kind: Kind): String = kind.name

        fun sourceOf(name: String): SourceId =
            runCatching { SourceId.valueOf(name) }.getOrDefault(SourceId.ANIWORLD)

        fun kindOf(name: String): Kind =
            runCatching { Kind.valueOf(name) }.getOrDefault(Kind.ANIME)
    }
}
