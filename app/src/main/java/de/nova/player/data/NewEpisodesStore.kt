package de.nova.player.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One watchlist title with unseen new episodes. */
@Serializable
data class NewEpisodeInfo(
    val count: Int,
    val season: Int? = null,
    val updatedAt: Long = 0
)

@Serializable
data class NewEpisodesFile(
    val profiles: Map<String, Map<String, NewEpisodeInfo>> = emptyMap(),
    val lastCheck: Map<String, Long> = emptyMap()
)

/**
 * Stores the titles with unseen new episodes per profile, and the time of the
 * last check. The entries stay until the title is opened or leaves the
 * watchlist. The file access is passed in, so a unit test can check it.
 */
class NewEpisodesStore(
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var loaded = false
    private var data = NewEpisodesFile()

    private val _entries =
        MutableStateFlow<Map<String, Map<String, NewEpisodeInfo>>>(emptyMap())
    val entries: StateFlow<Map<String, Map<String, NewEpisodeInfo>>> = _entries.asStateFlow()

    @Synchronized
    private fun load(): NewEpisodesFile {
        if (!loaded) {
            loaded = true
            data = read()?.let { text ->
                runCatching { json.decodeFromString(NewEpisodesFile.serializer(), text) }
                    .getOrNull()
            } ?: NewEpisodesFile()
            _entries.value = data.profiles
        }
        return data
    }

    @Synchronized
    fun forProfile(profile: String): Map<String, NewEpisodeInfo> =
        load().profiles[profile].orEmpty()

    /** Adds new episodes to the entry. An unseen entry keeps its older count. */
    @Synchronized
    fun add(profile: String, url: String, count: Int, season: Int?) {
        if (count <= 0) return
        val file = load()
        val old = file.profiles[profile].orEmpty()
        val prev = old[url]
        val merged = NewEpisodeInfo(
            count = (prev?.count ?: 0) + count,
            season = listOfNotNull(prev?.season, season).maxOrNull(),
            updatedAt = now()
        )
        val nextProfile = old + (url to merged)
        data = file.copy(profiles = file.profiles + (profile to nextProfile))
        publish()
    }

    @Synchronized
    fun remove(profile: String, url: String) {
        val file = load()
        val old = file.profiles[profile].orEmpty()
        if (!old.containsKey(url)) return
        val nextProfile = old - url
        val profiles = if (nextProfile.isEmpty()) file.profiles - profile
        else file.profiles + (profile to nextProfile)
        data = file.copy(profiles = profiles)
        publish()
    }

    /** Drops entries whose title is no longer in the watchlist. */
    @Synchronized
    fun prune(profile: String, keep: Set<String>) {
        val file = load()
        val old = file.profiles[profile].orEmpty()
        val nextProfile = old.filterKeys { it in keep }
        if (nextProfile.size == old.size) return
        val profiles = if (nextProfile.isEmpty()) file.profiles - profile
        else file.profiles + (profile to nextProfile)
        data = file.copy(profiles = profiles)
        publish()
    }

    @Synchronized
    fun lastCheckAt(profile: String): Long? = load().lastCheck[profile]

    @Synchronized
    fun setLastCheckAt(profile: String, at: Long = now()) {
        val file = load()
        data = file.copy(lastCheck = file.lastCheck + (profile to at))
        publish()
    }

    private fun publish() {
        _entries.value = data.profiles
        runCatching { write(json.encodeToString(NewEpisodesFile.serializer(), data)) }
    }
}
