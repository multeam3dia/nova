package de.nova.player

import android.app.Application
import de.nova.player.data.LibraryStore
import de.nova.player.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NovaApp : Application() {

    lateinit var library: LibraryStore
        private set

    lateinit var settings: SettingsStore
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        library = LibraryStore(this)
        settings = SettingsStore(this)
        scope.launch { library.load() }
    }
}
