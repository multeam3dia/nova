package de.nova.player.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** App settings that travel with a backup. A missing value keeps the local one. */
@Serializable
data class BackupSettings(
    val track: String? = null,
    val hoster: String? = null,
    val autoplayNext: Boolean? = null,
    val autoplayNextSeason: Boolean? = null,
    val hideWatched: Boolean? = null,
    val directDownload: Boolean? = null,
    val extraMovieSource: Boolean? = null,
    val subtitleSize: String? = null,
    val subtitleBackground: Boolean? = null,
    val subtitleOutline: Boolean? = null,
    val subtitlePosition: String? = null,
    val nightAudio: Boolean? = null,
    val playerResize: String? = null,
    val newEpisodesCheck: String? = null,
    val newEpisodesHours: Int? = null,
    val quickInfoDelaySeconds: Int? = null,
    val quickInfoAreas: String? = null,
    val buttonHelp: Boolean? = null,
    val buttonHelpAreas: String? = null,
    val savedListName: String? = null,
    val continueLimitList: Int? = null,
    val continueLimitPopular: Int? = null,
    val skipServicesEnabled: Boolean? = null,
    val skipAutoEnabled: Boolean? = null,
    val skipAutoCountdownSeconds: Int? = null,
    val skipAutoTypes: String? = null,
    val externalMetadataEnabled: Boolean? = null,
    val externalRecommendationsEnabled: Boolean? = null,
    val externalTrailersEnabled: Boolean? = null,
    val ratingsInTilesEnabled: Boolean? = null,
    val ageRatingsInTilesEnabled: Boolean? = null,
    val trailerPlaybackTv: String? = null,
    val trailerPlaybackPhone: String? = null,
    val dnsProvider: String? = null,
    val trackingEnabled: Boolean? = null,
    val trackingImportService: String? = null,
    val trackingAnimeMode: String? = null,
    val trackingParallelEnabled: Boolean? = null,
    val trackingParallelTargets: String? = null,
    val trackingAutoSync: Boolean? = null,
    val trackingPlaybackProgress: Boolean? = null
)

@Serializable
data class LibraryBackup(
    val format: Int,
    val exportedAt: Long = 0,
    val progress: List<ProgressEntry> = emptyList(),
    val watchlist: List<WatchEntry> = emptyList(),
    val settings: BackupSettings? = null
)

/** Reads and writes the backup file with watchlist and progress. */
object BackupLogic {

    const val FORMAT = 1
    const val MIME = "application/json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(
        progress: Collection<ProgressEntry>,
        watchlist: Collection<WatchEntry>,
        now: Long,
        settings: BackupSettings? = null
    ): String = json.encodeToString(
        LibraryBackup.serializer(),
        LibraryBackup(
            format = FORMAT,
            exportedAt = now,
            progress = progress.sortedBy { it.key },
            watchlist = watchlist.sortedBy { it.url },
            settings = settings
        )
    )

    /**
     * The values of [settings] that a backup carries. The trailer playback
     * choice travels only for the device that made the backup, so a phone
     * backup never changes the TV setting and the other way round.
     */
    fun settingsOf(settings: Settings, isTv: Boolean): BackupSettings = BackupSettings(
        track = settings.track,
        hoster = settings.hoster,
        autoplayNext = settings.autoplayNext,
        autoplayNextSeason = settings.autoplayNextSeason,
        hideWatched = settings.hideWatched,
        directDownload = settings.directDownload,
        extraMovieSource = settings.extraMovieSource,
        subtitleSize = settings.subtitleSize,
        subtitleBackground = settings.subtitleBackground,
        subtitleOutline = settings.subtitleOutline,
        subtitlePosition = settings.subtitlePosition,
        nightAudio = settings.nightAudio,
        playerResize = settings.playerResize,
        newEpisodesCheck = settings.newEpisodesCheck,
        newEpisodesHours = settings.newEpisodesHours,
        quickInfoDelaySeconds = settings.quickInfoDelaySeconds,
        quickInfoAreas = QuickInfoLogic.encodeAreas(settings.quickInfoAreas),
        buttonHelpAreas = ButtonHelpLogic.encodeAreas(settings.buttonHelpAreas),
        savedListName = settings.savedListName,
        continueLimitList = settings.continueLimitList,
        continueLimitPopular = settings.continueLimitPopular,
        skipServicesEnabled = settings.skipServicesEnabled,
        skipAutoEnabled = settings.skipAutoEnabled,
        skipAutoCountdownSeconds = settings.skipAutoCountdownSeconds,
        skipAutoTypes = de.nova.player.skip.SkipType.entries
            .filter { it.name in settings.skipAutoTypes }
            .joinToString(",") { it.name },
        externalMetadataEnabled = settings.externalMetadataEnabled,
        externalRecommendationsEnabled = settings.externalRecommendationsEnabled,
        externalTrailersEnabled = settings.externalTrailersEnabled,
        ratingsInTilesEnabled = settings.ratingsInTilesEnabled,
        ageRatingsInTilesEnabled = settings.ageRatingsInTilesEnabled,
        trailerPlaybackTv = if (isTv) settings.trailerPlaybackTv.takeIf { it.isNotBlank() } else null,
        trailerPlaybackPhone = if (isTv) null else settings.trailerPlaybackPhone.takeIf { it.isNotBlank() },
        dnsProvider = settings.dnsProvider,
        trackingEnabled = settings.trackingEnabled,
        trackingImportService = settings.trackingImportService,
        trackingAnimeMode = settings.trackingAnimeMode,
        trackingParallelEnabled = settings.trackingParallelEnabled,
        trackingParallelTargets = settings.trackingParallelTargets,
        trackingAutoSync = settings.trackingAutoSync,
        trackingPlaybackProgress = settings.trackingPlaybackProgress
    )

    /** Upper limit for waiting on the stored lists during a backup import. */
    private const val LOAD_TIMEOUT_MS = 15_000L

    /**
     * Runs [block] only after both stored lists are loaded. A backup import
     * must merge with the stored data, never with the empty start values.
     * [timeoutMs] covers only the wait for the lists, not [block] itself.
     * Returns null when the lists do not load within [timeoutMs].
     */
    suspend fun <T> afterLoaded(
        progressLoaded: Flow<Boolean>,
        watchLoaded: Flow<Boolean>,
        timeoutMs: Long = LOAD_TIMEOUT_MS,
        block: suspend () -> T
    ): T? {
        withTimeoutOrNull(timeoutMs) {
            progressLoaded.first { it }
            watchLoaded.first { it }
        } ?: return null
        return block()
    }

    /**
     * Progress entries from a backup that are new or newer than the local
     * entry. An older or equal entry never replaces the local one.
     */
    fun mergeProgress(
        local: Map<String, ProgressEntry>,
        incoming: Collection<ProgressEntry>
    ): List<ProgressEntry> = incoming
        .groupBy { it.key }
        .mapNotNull { (key, entries) ->
            val best = entries.maxByOrNull { it.updatedAt } ?: return@mapNotNull null
            val old = local[key]
            if (old == null || best.updatedAt > old.updatedAt) best else null
        }

    /** Watchlist entries from a backup that are new or newer than the local one. */
    fun mergeWatchlist(
        local: Map<String, WatchEntry>,
        incoming: Collection<WatchEntry>
    ): List<WatchEntry> = incoming
        .groupBy { it.url }
        .mapNotNull { (url, entries) ->
            val best = entries.maxByOrNull { it.addedAt } ?: return@mapNotNull null
            val old = local[url]
            if (old == null || best.addedAt > old.addedAt) best else null
        }

    /**
     * Reads a backup file. Entries without a link or title are dropped. The old
     * library.json format is accepted too, so an old file still works.
     */
    fun parse(text: String): LibraryBackup? {
        val backup = runCatching {
            json.decodeFromString(LibraryBackup.serializer(), text)
        }.getOrNull()
        if (backup != null) {
            if (backup.format != FORMAT) return null
            return backup.copy(
                progress = backup.progress.filter { it.key.isNotBlank() && it.url.isNotBlank() },
                watchlist = backup.watchlist.filter { it.url.isNotBlank() && it.title.isNotBlank() }
            )
        }
        val legacy = LegacyLibrary.parse(text) ?: return null
        val progress = legacy.progress.values.filter { it.key.isNotBlank() && it.url.isNotBlank() }
        val watchlist = legacy.watchlist.values.filter { it.url.isNotBlank() && it.title.isNotBlank() }
        // The old format has no version field. An empty object is not a backup.
        if (progress.isEmpty() && watchlist.isEmpty()) return null
        return LibraryBackup(
            format = FORMAT,
            exportedAt = 0,
            progress = progress,
            watchlist = watchlist
        )
    }

    /** Size limit for reading a backup file. Bigger files are rejected. */
    const val MAX_BYTES = 5 * 1024 * 1024

    /**
     * Reads a backup file as UTF-8 text. Stops at [maxBytes] and returns null
     * when the file is bigger, so a huge file never fills the memory.
     */
    fun readLimited(input: java.io.InputStream, maxBytes: Int = MAX_BYTES): String? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toString("UTF-8")
    }

    /** A file name the user can find again, e.g. nova-sicherung-2026-12-15.json. */
    fun fileName(now: Long): String {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(now))
        return "nova-sicherung-$day.json"
    }
}
