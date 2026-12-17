package de.nova.player

import android.app.Application
import android.os.SystemClock
import de.nova.player.core.Kind
import de.nova.player.data.ContentCache
import de.nova.player.data.Diagnose
import de.nova.player.data.LayoutMode
import de.nova.player.data.LibraryStore
import de.nova.player.data.NewEpisodesChecker
import de.nova.player.data.NewEpisodesStore
import de.nova.player.data.SettingsStore
import de.nova.player.data.isTelevision
import de.nova.player.source.Sources
import de.nova.player.update.UpdateCheckResult
import de.nova.player.update.UpdateRelease
import de.nova.player.update.UpdateScheduler
import de.nova.player.update.Updater
import de.nova.player.update.Version
import de.nova.player.work.NewEpisodesScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors

class NovaApp : Application() {

    lateinit var settings: SettingsStore
        private set

    lateinit var cache: ContentCache
        private set

    lateinit var newEpisodes: NewEpisodesStore
        private set

    private val libraries = mutableMapOf<String, LibraryStore>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _pendingUpdate = MutableStateFlow<UpdateRelease?>(null)
    /** A newer release that the app found at start, unless it is skipped or snoozed. */
    val pendingUpdate: StateFlow<UpdateRelease?> = _pendingUpdate.asStateFlow()

    // One writer thread keeps the files in order.
    private val cacheWriter = Executors.newSingleThreadExecutor()
    private val checkLock = Mutex()
    private val updateLock = Mutex()
    private lateinit var updateScheduler: UpdateScheduler
    private val startChecked = Collections.synchronizedSet(HashSet<String>())

    override fun onCreate() {
        super.onCreate()
        Diagnose.init(this)
        settings = SettingsStore(this)
        val cacheFile = File(filesDir, "content_cache.json")
        cache = ContentCache(
            read = {
                runCatching {
                    if (cacheFile.exists()) cacheFile.readText() else null
                }.getOrNull()
            },
            write = { text ->
                cacheWriter.execute {
                    runCatching { cacheFile.writeText(text) }
                }
            }
        )
        val newFile = File(filesDir, "new_episodes.json")
        newEpisodes = NewEpisodesStore(
            read = {
                runCatching {
                    if (newFile.exists()) newFile.readText() else null
                }.getOrNull()
            },
            write = { text ->
                cacheWriter.execute {
                    runCatching { newFile.writeText(text) }
                }
            }
        )
        scope.launch { libraryFor(LibraryStore.DEFAULT_PROFILE).load() }
        // The background service follows the setting at once.
        scope.launch {
            settings.flow
                .map { it.newEpisodesCheck to it.newEpisodesHours }
                .distinctUntilChanged()
                .collect { (mode, hours) ->
                    runCatching { NewEpisodesScheduler.sync(this@NovaApp, mode, hours) }
                }
        }
        // The timer runs in the app process, so a paused screen or the TV
        // screen saver does not stop the periodic update checks.
        updateScheduler = UpdateScheduler(
            scope = scope,
            check = { checkUpdate() },
            isTv = { tvLayout() },
            now = { SystemClock.elapsedRealtime() }
        )
        updateScheduler.start()
    }

    /**
     * Checks GitHub for a newer release. The automatic scheduler calls this
     * at app start and then regularly while the app process lives. A skipped
     * version and "Später" stay quiet. The manual check in the settings always
     * works and does not use this path.
     */
    suspend fun checkUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        updateLock.withLock {
            if (_pendingUpdate.value != null) return@withLock UpdateCheckResult.SKIPPED
            val prefs = try {
                settings.flow.first()
            } catch (t: Throwable) {
                Diagnose.record("Update-Hinweis", t)
                return@withLock UpdateCheckResult.FAILED
            }
            if (System.currentTimeMillis() < prefs.updateSnoozeUntil) {
                return@withLock UpdateCheckResult.SKIPPED
            }
            try {
                val release = Updater.latest(prefs.updateRepo)
                if (!Version.isNewer(release.tag, Updater.currentVersion(this@NovaApp))) {
                    return@withLock UpdateCheckResult.CHECKED
                }
                if (release.tag == prefs.skippedVersion) {
                    return@withLock UpdateCheckResult.CHECKED
                }
                _pendingUpdate.value = release
                UpdateCheckResult.CHECKED
            } catch (t: Throwable) {
                Diagnose.record("Update-Hinweis", t)
                UpdateCheckResult.FAILED
            }
        }
    }

    /** A return to the app or a layout change asks for a check soon. */
    fun checkUpdateOnForeground() {
        updateScheduler.wake()
    }

    /** TV layout: device detection plus the manual layout setting. */
    private suspend fun tvLayout(): Boolean {
        val detected = isTelevision()
        val layout = runCatching { settings.flow.first().layout }.getOrNull()
        return LayoutMode.usesTv(layout, detected)
    }

    /** Hides the banner after the user opened the update area. */
    fun clearUpdateHint() {
        _pendingUpdate.value = null
    }

    /** "Später" hides the hint for 24 hours, "Überspringen" hides this version. */
    fun dismissUpdate(skip: Boolean) {
        val release = _pendingUpdate.value ?: return
        _pendingUpdate.value = null
        scope.launch {
            if (skip) settings.setSkippedVersion(release.tag)
            else settings.setUpdateSnoozeUntil(System.currentTimeMillis() + DAY_MS)
        }
    }

    /** One store per profile. Each profile has its own watchlist and progress. */
    fun libraryFor(profile: String): LibraryStore = synchronized(libraries) {
        libraries.getOrPut(profile) { LibraryStore(this, profile) }
    }

    /** True once per profile and app start, for the check at app start. */
    fun markStartChecked(profile: String): Boolean = startChecked.add(profile)

    /**
     * Checks the watchlist of [profile] for new episodes. Only one check runs
     * at a time, because the background service and the app can both ask.
     */
    suspend fun runCheck(profile: String): Int = checkLock.withLock {
        val library = libraryFor(profile)
        // Without a loaded watchlist prune would delete all entries. Skip the
        // check and do not set the time of the last check.
        if (!library.loaded.value) return@withLock 0
        val watchlist = library.watchlist.value.values
        val changed = NewEpisodesChecker.check(
            profile = profile,
            watchlist = watchlist,
            cache = cache,
            store = newEpisodes,
            fetchDetails = { kind: Kind, url: String -> Sources.of(kind).details(url) },
            fetchEpisodes = { kind: Kind, url: String -> Sources.of(kind).episodes(url) }
        )
        newEpisodes.setLastCheckAt(profile, System.currentTimeMillis())
        changed
    }

    companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
