package de.nova.player

import android.app.Application
import de.nova.player.core.Kind
import de.nova.player.data.ContentCache
import de.nova.player.data.LibraryStore
import de.nova.player.data.NewEpisodesChecker
import de.nova.player.data.NewEpisodesStore
import de.nova.player.data.SettingsStore
import de.nova.player.source.Sources
import de.nova.player.work.NewEpisodesScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    // One writer thread keeps the files in order.
    private val cacheWriter = Executors.newSingleThreadExecutor()
    private val checkLock = Mutex()
    private val startChecked = Collections.synchronizedSet(HashSet<String>())

    override fun onCreate() {
        super.onCreate()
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
}
