package de.nova.player

import android.app.Application
import de.nova.player.data.ContentCache
import de.nova.player.data.LibraryStore
import de.nova.player.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors

class NovaApp : Application() {

    lateinit var settings: SettingsStore
        private set

    lateinit var cache: ContentCache
        private set

    private val libraries = mutableMapOf<String, LibraryStore>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // One writer thread keeps the cache file in order.
    private val cacheWriter = Executors.newSingleThreadExecutor()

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
        scope.launch { libraryFor(LibraryStore.DEFAULT_PROFILE).load() }
    }

    /** One store per profile. Each profile has its own watchlist and progress. */
    fun libraryFor(profile: String): LibraryStore = synchronized(libraries) {
        libraries.getOrPut(profile) { LibraryStore(this, profile) }
    }
}
