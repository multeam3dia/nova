package de.nova.player.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import de.nova.player.core.DnsProviders
import de.nova.player.core.DnsResolver
import de.nova.player.player.FastHosterMemory
import de.nova.player.player.PlayerResize
import de.nova.player.skip.SkipType
import de.nova.player.tracking.AnimeTrackingMode
import de.nova.player.tracking.StoredTokens
import de.nova.player.tracking.TrackingConfig
import de.nova.player.tracking.TrackingService
import de.nova.player.tracking.normalizeTrackingAnimeMode
import de.nova.player.tracking.normalizeTrackingImportService
import de.nova.player.tracking.normalizeTrackingParallelTargets
import de.nova.player.tracking.parseTrackingAnimeMode
import de.nova.player.tracking.parseTrackingImportService
import de.nova.player.tracking.parseTrackingParallelTargets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Context.dataStore by preferencesDataStore(name = "nova_settings")

data class Settings(
    val track: String = "Deutsch",
    val hoster: String = "VOE",
    val autoplayNext: Boolean = true,
    val autoplayNextSeason: Boolean = true,
    val hideWatched: Boolean = false,
    val directDownload: Boolean = false,
    val extraMovieSource: Boolean = true,
    val subtitleSize: String = SubtitleOptions.DEFAULT,
    val subtitleBackground: Boolean = true,
    val subtitleOutline: Boolean = true,
    val subtitlePosition: String = SubtitleOptions.DEFAULT_POSITION,
    val nightAudio: Boolean = false,
    val playerResize: String = PlayerResize.FIT.name,
    val profile: String = LibraryStore.DEFAULT_PROFILE,
    val profiles: List<String> = listOf(LibraryStore.DEFAULT_PROFILE),
    val updateRepo: String = "multeam3dia/nova",
    val skippedVersion: String = "",
    val updateSnoozeUntil: Long = 0,
    val autoUpdateCheck: Boolean = true,
    val updatePreload: Boolean = true,
    /** Search history per scope: 0 = all categories, 1..3 = the categories. */
    val searches: Map<Int, List<String>> = emptyMap(),
    val layout: String = LayoutMode.AUTO.name,
    /** Trailer playback on TV. Empty means the device default: in Nova. */
    val trailerPlaybackTv: String = "",
    /** Trailer playback on a phone. Empty means the device default: external. */
    val trailerPlaybackPhone: String = "",
    /** Order of the main categories on the home screen. */
    val kindOrder: List<String> = HomeOrder.kindNames,
    /** Order of the sections on the home screen. */
    val sectionOrder: List<String> = HomeOrder.sectionKeys,
    val newEpisodesCheck: String = CheckMode.BACKGROUND.name,
    val newEpisodesHours: Int = CheckInterval.DEFAULT_HOURS,
    /** Wait in seconds before the quick info opens on a focused title. */
    val quickInfoDelaySeconds: Int = QuickInfoLogic.DEFAULT_DELAY_SECONDS,
    /** Areas where the quick info opens after the wait. */
    val quickInfoAreas: Set<String> = QuickInfoLogic.defaultAreas,
    /** Areas where buttons show a short description. */
    val buttonHelpAreas: Set<String> = ButtonHelpLogic.defaultAreas,
    /** Stored name of the saved-title list: Merkliste or Favoritenliste. */
    val savedListName: String = WatchlistLabel.DEFAULT.name,
    /** Maximum titles in "Weiterschauen" in "Meine Liste". */
    val continueLimitList: Int = ContinueLimit.DEFAULT_LIST,
    /** Maximum titles in the "Weiterschauen" row on "Beliebt". */
    val continueLimitPopular: Int = ContinueLimit.DEFAULT_POPULAR,
    val tmdbToken: String = "",
    val mdbListKey: String = "",
    val mdbListAccessToken: String = "",
    val mdbListRefreshToken: String = "",
    val mdbListExpiresAt: Long = 0,
    val skipServicesEnabled: Boolean = false,
    val skipAutoEnabled: Boolean = false,
    val skipAutoCountdownSeconds: Int = 5,
    val skipAutoTypes: Set<String> = SkipType.entries.map { it.name }.toSet(),
    val animeSkipClientId: String = "",
    val externalMetadataEnabled: Boolean = false,
    val dnsProvider: String = DnsProviders.SYSTEM,
    val trackingEnabled: Boolean = false,
    val trackingImportService: String = "",
    val trackingAnimeMode: String = AnimeTrackingMode.SIMKL_MDBLIST.name,
    val trackingParallelEnabled: Boolean = false,
    val trackingParallelTargets: String = "",
    val trackingAutoSync: Boolean = true,
    val trackingPlaybackProgress: Boolean = true,
    val trackingSimklAccessToken: String = "",
    val trackingSimklRefreshToken: String = "",
    val trackingSimklExpiresAt: Long = 0,
    val trackingMalAccessToken: String = "",
    val trackingMalRefreshToken: String = "",
    val trackingMalExpiresAt: Long = 0,
    val trackingMdbListAccessToken: String = "",
    val trackingMdbListRefreshToken: String = "",
    val trackingMdbListExpiresAt: Long = 0,
    val trackingMdbListKey: String = "",
    /** External suggestions for the open title. Off = genre-based row. */
    val externalRecommendationsEnabled: Boolean = false,
    /** Optional external trailer lookup on the trailer button. Off = source trailer only. */
    val externalTrailersEnabled: Boolean = false,
    /** Loads source ratings already while tile covers are shown; external values need [externalMetadataEnabled]. Off by default. */
    val ratingsInTilesEnabled: Boolean = false,
    /** Loads source age ratings already while tile covers are shown; external values need [externalMetadataEnabled]. Off by default. */
    val ageRatingsInTilesEnabled: Boolean = false
) {
    val trackingConnectedServices: Set<TrackingService>
        get() = buildSet {
            if (trackingSimklAccessToken.isNotBlank() || trackingSimklRefreshToken.isNotBlank()) {
                add(TrackingService.SIMKL)
            }
            if (trackingMdbListAccessToken.isNotBlank() || trackingMdbListRefreshToken.isNotBlank() ||
                trackingMdbListKey.isNotBlank()
            ) {
                add(TrackingService.MDBLIST)
            }
            if (trackingMalAccessToken.isNotBlank() || trackingMalRefreshToken.isNotBlank()) {
                add(TrackingService.MAL)
            }
        }

    fun trackingConfig(): TrackingConfig = TrackingConfig(
        enabled = trackingEnabled,
        autoSync = trackingAutoSync,
        connected = trackingConnectedServices,
        importService = parseTrackingImportService(trackingImportService),
        animeMode = parseTrackingAnimeMode(trackingAnimeMode),
        parallelEnabled = trackingParallelEnabled,
        parallelTargets = parseTrackingParallelTargets(trackingParallelTargets)
    )

    /** Current name of the saved-title list. */
    val savedList: WatchlistLabel
        get() = WatchlistLabel.parse(savedListName)

    /**
     * Metadata ID lookups run when external metadata is chosen directly or
     * needed by enabled skip services or tracking. External ratings, people
     * search and their display use [externalMetadataEnabled] only.
     */
    val metadataServicesEnabled: Boolean
        get() = externalMetadataEnabled || skipServicesEnabled ||
            (trackingEnabled && trackingConnectedServices.isNotEmpty())
}

/** Values the settings screen offers and a backup may restore. */
object SettingsChoices {
    val tracks = listOf("Deutsch", "Untertitel", "Englisch")
    val hosters = listOf("VOE", "Filemoon", "Vidmoly", "Doodstream")
}

class SettingsStore(private val context: Context) {

    // Writes that must finish even when the screen that started them is gone.
    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val keyTrack = stringPreferencesKey("track")
    private val keyHoster = stringPreferencesKey("hoster")
    private val keyAutoplay = booleanPreferencesKey("autoplay_next")
    private val keyAutoplaySeason = booleanPreferencesKey("autoplay_next_season")
    private val keyHideWatched = booleanPreferencesKey("hide_watched")
    private val keyDirectDownload = booleanPreferencesKey("direct_download")
    private val keyExtraMovieSource = booleanPreferencesKey("extra_movie_source")
    private val keySubtitleSize = stringPreferencesKey("subtitle_size")
    private val keySubtitleBackground = booleanPreferencesKey("subtitle_background")
    private val keySubtitleOutline = booleanPreferencesKey("subtitle_outline")
    private val keySubtitlePosition = stringPreferencesKey("subtitle_position")
    private val keyNightAudio = booleanPreferencesKey("night_audio")
    private val keyPlayerResize = stringPreferencesKey("player_resize")
    private val keyProfile = stringPreferencesKey("profile")
    private val keyProfiles = stringPreferencesKey("profiles")
    private val keyRepo = stringPreferencesKey("update_repo")
    private val keySkipped = stringPreferencesKey("update_skipped")
    private val keySnooze = stringPreferencesKey("update_snooze_until")
    private val keyAutoUpdate = booleanPreferencesKey("update_auto_check")
    private val keyUpdatePreload = booleanPreferencesKey("update_preload")
    private val keyLastResult = stringPreferencesKey("update_last_result")
    private val keyLastCheck = longPreferencesKey("update_last_auto_check")
    private val keySeenVersion = stringPreferencesKey("update_seen_version")
    private fun keySearches(scope: Int) = stringPreferencesKey("searches_$scope")
    private val keyLayout = stringPreferencesKey("layout")
    private val keyTrailerPlaybackTv = stringPreferencesKey("trailer_playback_tv")
    private val keyTrailerPlaybackPhone = stringPreferencesKey("trailer_playback_phone")
    // Single value from version 0.9.151, kept as fallback for that device.
    private val keyTrailerPlaybackLegacy = stringPreferencesKey("trailer_playback")
    private val keyKindOrder = stringPreferencesKey("home_kind_order")
    private val keySectionOrder = stringPreferencesKey("home_section_order")
    private val keyCheck = stringPreferencesKey("new_episodes_check")
    private val keyCheckHours = intPreferencesKey("new_episodes_hours")
    private val keyQuickInfoDelay = intPreferencesKey("quick_info_delay_seconds")
    private val keyQuickInfoAreas = stringPreferencesKey("quick_info_areas")
    private val keyButtonHelp = booleanPreferencesKey("button_help")
    private val keyButtonHelpAreas = stringPreferencesKey("button_help_areas")
    private val keySavedListName = stringPreferencesKey("saved_list_name")
    private val keyContinueLimitList = intPreferencesKey("continue_limit_list")
    private val keyContinueLimitPopular = intPreferencesKey("continue_limit_popular")
    private val keyGenreUsage = stringPreferencesKey("genre_usage")
    private val keyFastHosters = stringPreferencesKey("fast_hosters")
    private val keyTmdbToken = stringPreferencesKey("tmdb_token")
    private val keyMdbListKey = stringPreferencesKey("mdblist_key")
    private val keyMdbListAccess = stringPreferencesKey("mdblist_access_token")
    private val keyMdbListRefresh = stringPreferencesKey("mdblist_refresh_token")
    private val keyMdbListExpires = stringPreferencesKey("mdblist_expires_at")
    private val keySkipAuto = booleanPreferencesKey("skip_auto_enabled")
    private val keySkipCountdown = intPreferencesKey("skip_auto_countdown")
    private val keySkipTypes = stringPreferencesKey("skip_auto_types")
    private val keyAnimeSkip = stringPreferencesKey("animeskip_client_id")
    private val keySkipServices = booleanPreferencesKey("skip_services_enabled")
    private val keyExternalMetadata = booleanPreferencesKey("external_metadata_enabled")
    private val keyExternalRecommendations = booleanPreferencesKey("external_recommendations_enabled")
    private val keyExternalTrailers = booleanPreferencesKey("external_trailers_enabled")
    private val keyRatingsInTiles = booleanPreferencesKey("ratings_in_tiles_enabled")
    private val keyAgeRatingsInTiles = booleanPreferencesKey("age_ratings_in_tiles_enabled")
    private val keyDnsProvider = stringPreferencesKey("dns_provider")
    private val skipTypeNames = SkipType.entries.map { it.name }.toSet()

    private fun keyTrackingEnabled(profile: String) =
        booleanPreferencesKey("tracking_enabled_$profile")
    private fun keyTrackingImportService(profile: String) =
        stringPreferencesKey("tracking_import_service_$profile")
    private fun keyTrackingAnimeMode(profile: String) =
        stringPreferencesKey("tracking_anime_mode_$profile")
    private fun keyTrackingParallelEnabled(profile: String) =
        booleanPreferencesKey("tracking_parallel_enabled_$profile")
    private fun keyTrackingParallelTargets(profile: String) =
        stringPreferencesKey("tracking_parallel_targets_$profile")
    private fun keyTrackingAutoSync(profile: String) =
        booleanPreferencesKey("tracking_auto_sync_$profile")
    private fun keyTrackingPlaybackProgress(profile: String) =
        booleanPreferencesKey("tracking_playback_progress_$profile")
    private fun keyTrackingSimklAccess(profile: String) =
        stringPreferencesKey("tracking_simkl_access_token_$profile")
    private fun keyTrackingSimklRefresh(profile: String) =
        stringPreferencesKey("tracking_simkl_refresh_token_$profile")
    private fun keyTrackingSimklExpires(profile: String) =
        longPreferencesKey("tracking_simkl_expires_at_$profile")
    private fun keyTrackingMalAccess(profile: String) =
        stringPreferencesKey("tracking_mal_access_token_$profile")
    private fun keyTrackingMalRefresh(profile: String) =
        stringPreferencesKey("tracking_mal_refresh_token_$profile")
    private fun keyTrackingMalExpires(profile: String) =
        longPreferencesKey("tracking_mal_expires_at_$profile")
    private fun keyTrackingMdbListAccess(profile: String) =
        stringPreferencesKey("tracking_mdblist_access_token_$profile")
    private fun keyTrackingMdbListRefresh(profile: String) =
        stringPreferencesKey("tracking_mdblist_refresh_token_$profile")
    private fun keyTrackingMdbListExpires(profile: String) =
        longPreferencesKey("tracking_mdblist_expires_at_$profile")
    private fun keyTrackingMdbListKey(profile: String) =
        stringPreferencesKey("tracking_mdblist_key_$profile")

    val flow: Flow<Settings> = context.dataStore.data.map { prefs ->
        val profiles = Profiles.decode(prefs[keyProfiles])
        val currentProfile = prefs[keyProfile]?.takeIf { it in profiles }
            ?: LibraryStore.DEFAULT_PROFILE
        Settings(
            track = prefs[keyTrack]?.takeIf { it in SettingsChoices.tracks } ?: "Deutsch",
            hoster = prefs[keyHoster]?.takeIf { it in SettingsChoices.hosters } ?: "VOE",
            autoplayNext = prefs[keyAutoplay] ?: true,
            autoplayNextSeason = prefs[keyAutoplaySeason] ?: true,
            hideWatched = prefs[keyHideWatched] ?: false,
            directDownload = prefs[keyDirectDownload] ?: false,
            extraMovieSource = prefs[keyExtraMovieSource] ?: true,
            subtitleSize = prefs[keySubtitleSize]
                ?.takeIf { it in SubtitleOptions.sizes } ?: SubtitleOptions.DEFAULT,
            subtitleBackground = prefs[keySubtitleBackground] ?: true,
            subtitleOutline = prefs[keySubtitleOutline] ?: true,
            subtitlePosition = prefs[keySubtitlePosition]
                ?.takeIf { it in SubtitleOptions.positions }
                ?: SubtitleOptions.DEFAULT_POSITION,
            nightAudio = prefs[keyNightAudio] ?: false,
            playerResize = PlayerResize.parse(prefs[keyPlayerResize]).name,
            profile = currentProfile,
            profiles = profiles,
            updateRepo = prefs[keyRepo] ?: "multeam3dia/nova",
            skippedVersion = prefs[keySkipped].orEmpty(),
            updateSnoozeUntil = prefs[keySnooze]?.toLongOrNull() ?: 0L,
            autoUpdateCheck = prefs[keyAutoUpdate] ?: true,
            updatePreload = prefs[keyUpdatePreload] ?: true,
            searches = (0..3).mapNotNull { i ->
                val list = SearchHistory.decode(prefs[keySearches(i)])
                if (list.isEmpty()) null else i to list
            }.toMap(),
            layout = LayoutMode.parse(prefs[keyLayout]).name,
            trailerPlaybackTv = TrailerPlayback.parse(
                prefs[keyTrailerPlaybackTv] ?: prefs[keyTrailerPlaybackLegacy]
            )?.name.orEmpty(),
            trailerPlaybackPhone = TrailerPlayback.parse(
                prefs[keyTrailerPlaybackPhone] ?: prefs[keyTrailerPlaybackLegacy]
            )?.name.orEmpty(),
            kindOrder = HomeOrder.decode(prefs[keyKindOrder], HomeOrder.kindNames),
            sectionOrder = HomeOrder.decode(prefs[keySectionOrder], HomeOrder.sectionKeys),
            newEpisodesCheck = CheckMode.parse(prefs[keyCheck]).name,
            newEpisodesHours = CheckInterval.clamp(
                prefs[keyCheckHours] ?: CheckInterval.DEFAULT_HOURS
            ),
            quickInfoDelaySeconds = QuickInfoLogic.parseDelay(prefs[keyQuickInfoDelay]),
            quickInfoAreas = QuickInfoLogic.parseAreas(prefs[keyQuickInfoAreas]),
            buttonHelpAreas = if (prefs[keyButtonHelpAreas] != null) {
                ButtonHelpLogic.parseAreas(prefs[keyButtonHelpAreas])
            } else {
                ButtonHelpLogic.parseLegacy(prefs[keyButtonHelp])
            },
            savedListName = WatchlistLabel.parse(prefs[keySavedListName]).name,
            continueLimitList = ContinueLimit.parse(
                prefs[keyContinueLimitList], ContinueLimit.DEFAULT_LIST
            ),
            continueLimitPopular = ContinueLimit.parse(
                prefs[keyContinueLimitPopular], ContinueLimit.DEFAULT_POPULAR
            ),
            tmdbToken = prefs[keyTmdbToken].orEmpty(),
            mdbListKey = prefs[keyMdbListKey].orEmpty(),
            mdbListAccessToken = prefs[keyMdbListAccess].orEmpty(),
            mdbListRefreshToken = prefs[keyMdbListRefresh].orEmpty(),
            mdbListExpiresAt = prefs[keyMdbListExpires]?.toLongOrNull() ?: 0L,
            skipServicesEnabled = prefs[keySkipServices] ?: false,
            skipAutoEnabled = prefs[keySkipAuto] ?: false,
            skipAutoCountdownSeconds = (prefs[keySkipCountdown] ?: 5).coerceIn(0, 10),
            skipAutoTypes = prefs[keySkipTypes]?.let { raw ->
                raw.split(",").map { it.trim() }.filter { it in skipTypeNames }.toSet()
            } ?: skipTypeNames,
            animeSkipClientId = prefs[keyAnimeSkip].orEmpty(),
            externalMetadataEnabled = prefs[keyExternalMetadata] ?: false,
            externalRecommendationsEnabled = prefs[keyExternalRecommendations] ?: false,
            externalTrailersEnabled = prefs[keyExternalTrailers] ?: false,
            ratingsInTilesEnabled = prefs[keyRatingsInTiles] ?: false,
            ageRatingsInTilesEnabled = prefs[keyAgeRatingsInTiles] ?: false,
            dnsProvider = DnsProviders.parse(prefs[keyDnsProvider]),
            trackingEnabled = prefs[keyTrackingEnabled(currentProfile)] ?: false,
            trackingImportService = normalizeTrackingImportService(
                prefs[keyTrackingImportService(currentProfile)].orEmpty()
            ),
            trackingAnimeMode = normalizeTrackingAnimeMode(
                prefs[keyTrackingAnimeMode(currentProfile)].orEmpty()
            ),
            trackingParallelEnabled = prefs[keyTrackingParallelEnabled(currentProfile)] ?: false,
            trackingParallelTargets = normalizeTrackingParallelTargets(
                prefs[keyTrackingParallelTargets(currentProfile)].orEmpty()
            ),
            trackingAutoSync = prefs[keyTrackingAutoSync(currentProfile)] ?: true,
            trackingPlaybackProgress = prefs[keyTrackingPlaybackProgress(currentProfile)] ?: true,
            trackingSimklAccessToken = prefs[keyTrackingSimklAccess(currentProfile)].orEmpty(),
            trackingSimklRefreshToken = prefs[keyTrackingSimklRefresh(currentProfile)].orEmpty(),
            trackingSimklExpiresAt = prefs[keyTrackingSimklExpires(currentProfile)] ?: 0L,
            trackingMalAccessToken = prefs[keyTrackingMalAccess(currentProfile)].orEmpty(),
            trackingMalRefreshToken = prefs[keyTrackingMalRefresh(currentProfile)].orEmpty(),
            trackingMalExpiresAt = prefs[keyTrackingMalExpires(currentProfile)] ?: 0L,
            trackingMdbListAccessToken = prefs[keyTrackingMdbListAccess(currentProfile)].orEmpty(),
            trackingMdbListRefreshToken = prefs[keyTrackingMdbListRefresh(currentProfile)].orEmpty(),
            trackingMdbListExpiresAt = prefs[keyTrackingMdbListExpires(currentProfile)] ?: 0L,
            trackingMdbListKey = prefs[keyTrackingMdbListKey(currentProfile)].orEmpty()
        )
    }

    suspend fun setTrack(value: String) {
        context.dataStore.edit { it[keyTrack] = value }
    }

    suspend fun setHoster(value: String) {
        context.dataStore.edit { it[keyHoster] = value }
    }

    suspend fun setAutoplayNext(value: Boolean) {
        context.dataStore.edit { it[keyAutoplay] = value }
    }

    suspend fun setAutoplayNextSeason(value: Boolean) {
        context.dataStore.edit { it[keyAutoplaySeason] = value }
    }

    suspend fun setHideWatched(value: Boolean) {
        context.dataStore.edit { it[keyHideWatched] = value }
    }

    suspend fun setDirectDownload(value: Boolean) {
        context.dataStore.edit { it[keyDirectDownload] = value }
    }

    suspend fun setExtraMovieSource(value: Boolean) {
        context.dataStore.edit { it[keyExtraMovieSource] = value }
    }

    suspend fun setSubtitleSize(value: String) {
        context.dataStore.edit { it[keySubtitleSize] = value }
    }

    suspend fun setSubtitleBackground(value: Boolean) {
        context.dataStore.edit { it[keySubtitleBackground] = value }
    }

    suspend fun setSubtitleOutline(value: Boolean) {
        context.dataStore.edit { it[keySubtitleOutline] = value }
    }

    suspend fun setSubtitlePosition(value: String) {
        if (value !in SubtitleOptions.positions) return
        context.dataStore.edit { it[keySubtitlePosition] = value }
    }

    suspend fun setNightAudio(value: Boolean) {
        context.dataStore.edit { it[keyNightAudio] = value }
    }

    suspend fun setPlayerResize(value: String) {
        context.dataStore.edit { it[keyPlayerResize] = PlayerResize.parse(value).name }
    }

    /**
     * Takes over the settings of a backup file. Only values that are present
     * and valid are written; everything else stays as it is. Returns how many
     * settings were taken over.
     */
    suspend fun applyBackup(backup: BackupSettings): Int {
        var applied = 0
        context.dataStore.edit { prefs ->
            applied = 0
            backup.track?.trim()?.takeIf { it in SettingsChoices.tracks }?.let {
                prefs[keyTrack] = it
                applied++
            }
            backup.hoster?.trim()?.takeIf { it in SettingsChoices.hosters }?.let {
                prefs[keyHoster] = it
                applied++
            }
            backup.autoplayNext?.let {
                prefs[keyAutoplay] = it
                applied++
            }
            backup.autoplayNextSeason?.let {
                prefs[keyAutoplaySeason] = it
                applied++
            }
            backup.hideWatched?.let {
                prefs[keyHideWatched] = it
                applied++
            }
            backup.directDownload?.let {
                prefs[keyDirectDownload] = it
                applied++
            }
            backup.extraMovieSource?.let {
                prefs[keyExtraMovieSource] = it
                applied++
            }
            backup.subtitleSize?.takeIf { it in SubtitleOptions.sizes }?.let {
                prefs[keySubtitleSize] = it
                applied++
            }
            backup.subtitleBackground?.let {
                prefs[keySubtitleBackground] = it
                applied++
            }
            backup.subtitleOutline?.let {
                prefs[keySubtitleOutline] = it
                applied++
            }
            backup.subtitlePosition?.takeIf { it in SubtitleOptions.positions }?.let {
                prefs[keySubtitlePosition] = it
                applied++
            }
            backup.nightAudio?.let {
                prefs[keyNightAudio] = it
                applied++
            }
            backup.playerResize?.let { raw ->
                PlayerResize.entries.firstOrNull { it.name == raw }?.let {
                    prefs[keyPlayerResize] = it.name
                    applied++
                }
            }
            backup.newEpisodesCheck?.let { raw ->
                CheckMode.entries.firstOrNull { it.name == raw }?.let {
                    prefs[keyCheck] = it.name
                    applied++
                }
            }
            backup.newEpisodesHours?.let {
                prefs[keyCheckHours] = CheckInterval.clamp(it)
                applied++
            }
            backup.quickInfoDelaySeconds?.let {
                prefs[keyQuickInfoDelay] = QuickInfoLogic.parseDelay(it)
                applied++
            }
            backup.quickInfoAreas?.let {
                prefs[keyQuickInfoAreas] = QuickInfoLogic.encodeAreas(
                    QuickInfoLogic.parseAreas(if (it.isBlank()) "" else it)
                )
                applied++
            }
            backup.buttonHelpAreas?.let {
                prefs[keyButtonHelpAreas] = ButtonHelpLogic.encodeAreas(
                    ButtonHelpLogic.parseAreas(it)
                )
                applied++
            }
            if (backup.buttonHelpAreas == null) {
                backup.buttonHelp?.let {
                    prefs[keyButtonHelpAreas] = ButtonHelpLogic.encodeAreas(
                        ButtonHelpLogic.parseLegacy(it)
                    )
                    applied++
                }
            }
            backup.savedListName?.let { raw ->
                WatchlistLabel.valid(raw)?.let {
                    prefs[keySavedListName] = it.name
                    applied++
                }
            }
            backup.continueLimitList?.takeIf { it in ContinueLimit.choices }?.let {
                prefs[keyContinueLimitList] = it
                applied++
            }
            backup.continueLimitPopular?.takeIf { it in ContinueLimit.choices }?.let {
                prefs[keyContinueLimitPopular] = it
                applied++
            }
            backup.skipServicesEnabled?.let {
                prefs[keySkipServices] = it
                applied++
            }
            backup.skipAutoEnabled?.let {
                prefs[keySkipAuto] = it
                applied++
            }
            backup.skipAutoCountdownSeconds?.let {
                prefs[keySkipCountdown] = it.coerceIn(0, 10)
                applied++
            }
            backup.skipAutoTypes?.let { raw ->
                val valid = raw.split(",").map { it.trim() }.filter { it in skipTypeNames }.toSet()
                prefs[keySkipTypes] = SkipType.entries
                    .filter { it.name in valid }
                    .joinToString(",") { it.name }
                applied++
            }
            backup.externalMetadataEnabled?.let {
                prefs[keyExternalMetadata] = it
                applied++
            }
            backup.externalRecommendationsEnabled?.let {
                prefs[keyExternalRecommendations] = it
                applied++
            }
            backup.externalTrailersEnabled?.let {
                prefs[keyExternalTrailers] = it
                applied++
            }
            backup.ratingsInTilesEnabled?.let {
                prefs[keyRatingsInTiles] = it
                applied++
            }
            backup.ageRatingsInTilesEnabled?.let {
                prefs[keyAgeRatingsInTiles] = it
                applied++
            }
            // Only the choice of this device type: a phone backup never
            // changes the TV setting and the other way round.
            val tvDevice = LayoutMode.usesTv(prefs[keyLayout], context.isTelevision())
            val trailerKey = if (tvDevice) keyTrailerPlaybackTv else keyTrailerPlaybackPhone
            (if (tvDevice) backup.trailerPlaybackTv else backup.trailerPlaybackPhone)
                ?.let { raw ->
                    TrailerPlayback.parse(raw)?.let {
                        prefs[trailerKey] = it.name
                        applied++
                    }
                }
            backup.dnsProvider?.trim()?.takeIf { DnsProviders.isValid(it) }?.let {
                prefs[keyDnsProvider] = it
                applied++
            }
            val profile = currentProfile(prefs)
            backup.trackingEnabled?.let {
                prefs[keyTrackingEnabled(profile)] = it
                applied++
            }
            backup.trackingImportService?.let { raw ->
                val value = raw.trim()
                if (value == "" || value == TrackingService.SIMKL.name || value == TrackingService.MDBLIST.name) {
                    val key = keyTrackingImportService(profile)
                    if (value == "") prefs.remove(key) else prefs[key] = value
                    applied++
                }
            }
            backup.trackingAnimeMode?.let { raw ->
                val value = raw.trim()
                if (value == AnimeTrackingMode.SIMKL_MDBLIST.name || value == AnimeTrackingMode.MAL.name) {
                    prefs[keyTrackingAnimeMode(profile)] = value
                    applied++
                }
            }
            backup.trackingParallelEnabled?.let {
                prefs[keyTrackingParallelEnabled(profile)] = it
                applied++
            }
            backup.trackingParallelTargets?.let { raw ->
                val valid = raw.split(",")
                    .map { it.trim() }
                    .mapNotNull { name ->
                        TrackingService.entries.firstOrNull { it.name == name }
                    }
                    .distinct()
                if (valid.isNotEmpty() || raw.isBlank()) {
                    val key = keyTrackingParallelTargets(profile)
                    val clean = TrackingService.entries
                        .filter { it in valid }
                        .joinToString(",") { it.name }
                    if (clean.isEmpty()) prefs.remove(key) else prefs[key] = clean
                    applied++
                }
            }
            backup.trackingAutoSync?.let {
                prefs[keyTrackingAutoSync(profile)] = it
                applied++
            }
            backup.trackingPlaybackProgress?.let {
                prefs[keyTrackingPlaybackProgress(profile)] = it
                applied++
            }
        }
        return applied
    }

    /** Switches to an existing profile. An unknown name is ignored. */
    suspend fun setProfile(id: String) {
        context.dataStore.edit { prefs ->
            val list = Profiles.decode(prefs[keyProfiles])
            if (id in list) prefs[keyProfile] = id
        }
    }

    /** Adds a profile and switches to it. Returns false when the name is not usable. */
    suspend fun addProfile(raw: String): Boolean {
        var added = false
        context.dataStore.edit { prefs ->
            val list = Profiles.decode(prefs[keyProfiles])
            val name = Profiles.newName(list, raw)
            if (name != null) {
                prefs[keyProfiles] = Profiles.encode(list + name)
                prefs[keyProfile] = name
                added = true
            }
        }
        return added
    }

    suspend fun setUpdateRepo(value: String) {
        context.dataStore.edit { it[keyRepo] = value }
    }

    /** The user does not want a hint for this version again. */
    suspend fun setSkippedVersion(value: String) {
        context.dataStore.edit { it[keySkipped] = value }
    }

    /** No update hint before this time. */
    suspend fun setUpdateSnoozeUntil(time: Long) {
        context.dataStore.edit { it[keySnooze] = time.toString() }
    }

    /** Turns automatic update checks on or off. The manual check always works. */
    suspend fun setAutoUpdateCheck(value: Boolean) {
        context.dataStore.edit { it[keyAutoUpdate] = value }
    }

    /** Allows the silent download of new update APKs on a connection without data limit. */
    suspend fun setUpdatePreload(value: Boolean) {
        context.dataStore.edit { it[keyUpdatePreload] = value }
    }

    /** A manual check wins: pause and skipped version no longer block hints. */
    suspend fun clearUpdateBlocks() {
        context.dataStore.edit { prefs ->
            prefs.remove(keySnooze)
            prefs.remove(keySkipped)
        }
    }

    suspend fun setUpdateLastResult(text: String) {
        context.dataStore.edit { it[keyLastResult] = text.take(240) }
    }

    suspend fun updateLastResult(): String =
        context.dataStore.data.first()[keyLastResult].orEmpty()

    /**
     * A new app version starts fresh: a "Später" or skipped version left over
     * from the previous version must not hide the next update forever.
     */
    suspend fun prepareUpdateVersion(version: String) {
        context.dataStore.edit { prefs ->
            if (prefs[keySeenVersion] != version) {
                prefs.remove(keySnooze)
                prefs.remove(keySkipped)
                prefs[keySeenVersion] = version
            }
        }
    }

    /** Wall-clock time of the last automatic check attempt, 0 if none. */
    suspend fun lastAutoUpdateCheck(): Long =
        context.dataStore.data.first()[keyLastCheck] ?: 0L

    suspend fun setLastAutoUpdateCheck(time: Long) {
        context.dataStore.edit { it[keyLastCheck] = time }
    }

    suspend fun addSearch(scope: Int, text: String) {
        context.dataStore.edit { prefs ->
            val key = keySearches(scope)
            val old = SearchHistory.decode(prefs[key])
            prefs[key] = SearchHistory.encode(SearchHistory.add(old, text))
        }
    }

    suspend fun clearSearches(scope: Int) {
        context.dataStore.edit { it.remove(keySearches(scope)) }
    }

    suspend fun setLayout(value: String) {
        context.dataStore.edit { it[keyLayout] = LayoutMode.parse(value).name }
    }

    /** Saves the trailer playback choice for TV or phone, whichever is given. */
    suspend fun setTrailerPlayback(value: String, tv: Boolean) {
        val mode = TrailerPlayback.parse(value) ?: return
        val key = if (tv) keyTrailerPlaybackTv else keyTrailerPlaybackPhone
        context.dataStore.edit { it[key] = mode.name }
    }

    suspend fun setKindOrder(order: List<String>) {
        val clean = HomeOrder.normalize(order, HomeOrder.kindNames)
        context.dataStore.edit { it[keyKindOrder] = HomeOrder.encode(clean) }
    }

    suspend fun setSectionOrder(order: List<String>) {
        val clean = HomeOrder.normalize(order, HomeOrder.sectionKeys)
        context.dataStore.edit { it[keySectionOrder] = HomeOrder.encode(clean) }
    }

    suspend fun setNewEpisodesCheck(value: String) {
        context.dataStore.edit { it[keyCheck] = CheckMode.parse(value).name }
    }

    suspend fun setNewEpisodesHours(value: Int) {
        context.dataStore.edit { it[keyCheckHours] = CheckInterval.clamp(value) }
    }

    suspend fun setQuickInfoDelaySeconds(value: Int) {
        context.dataStore.edit { it[keyQuickInfoDelay] = QuickInfoLogic.parseDelay(value) }
    }

    suspend fun setQuickInfoAreas(areas: Set<String>) {
        context.dataStore.edit {
            it[keyQuickInfoAreas] = QuickInfoLogic.encodeAreas(areas)
        }
    }

    suspend fun setButtonHelpAreas(areas: Set<String>) {
        context.dataStore.edit {
            it[keyButtonHelpAreas] = ButtonHelpLogic.encodeAreas(areas)
            it.remove(keyButtonHelp)
        }
    }

    suspend fun setSavedListName(value: String) {
        context.dataStore.edit { it[keySavedListName] = WatchlistLabel.parse(value).name }
    }

    suspend fun setContinueLimitList(value: Int) {
        if (value !in ContinueLimit.choices) return
        context.dataStore.edit { it[keyContinueLimitList] = value }
    }

    suspend fun setContinueLimitPopular(value: Int) {
        if (value !in ContinueLimit.choices) return
        context.dataStore.edit { it[keyContinueLimitPopular] = value }
    }

    suspend fun setTmdbToken(value: String) {
        context.dataStore.edit { it[keyTmdbToken] = value.trim().take(500) }
    }

    suspend fun setMdbListKey(value: String) {
        context.dataStore.edit { it[keyMdbListKey] = value.trim().take(200) }
    }

    suspend fun setMdbListTokens(accessToken: String, refreshToken: String, expiresAt: Long) {
        context.dataStore.edit {
            it[keyMdbListAccess] = accessToken
            it[keyMdbListRefresh] = refreshToken
            it[keyMdbListExpires] = expiresAt.toString()
        }
    }

    suspend fun clearMdbListTokens() {
        context.dataStore.edit {
            it.remove(keyMdbListAccess)
            it.remove(keyMdbListRefresh)
            it.remove(keyMdbListExpires)
        }
    }

    suspend fun setTrackingEnabled(value: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[keyTrackingEnabled(currentProfile(prefs))] = value
        }
    }

    suspend fun setTrackingImportService(value: String) {
        val valid = parseTrackingImportService(value)?.name
        context.dataStore.edit { prefs ->
            val key = keyTrackingImportService(currentProfile(prefs))
            if (valid == null) prefs.remove(key) else prefs[key] = valid
        }
    }

    suspend fun setTrackingAnimeMode(value: String) {
        val valid = AnimeTrackingMode.entries.firstOrNull { it.name == value.trim() }
        context.dataStore.edit { prefs ->
            val key = keyTrackingAnimeMode(currentProfile(prefs))
            if (valid == null) prefs.remove(key) else prefs[key] = valid.name
        }
    }

    suspend fun setTrackingParallelEnabled(value: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[keyTrackingParallelEnabled(currentProfile(prefs))] = value
        }
    }

    suspend fun setTrackingParallelTargets(value: String) {
        val clean = normalizeTrackingParallelTargets(value)
        context.dataStore.edit { prefs ->
            val key = keyTrackingParallelTargets(currentProfile(prefs))
            if (clean.isEmpty()) prefs.remove(key) else prefs[key] = clean
        }
    }

    suspend fun setTrackingAutoSync(value: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[keyTrackingAutoSync(currentProfile(prefs))] = value
        }
    }

    suspend fun setTrackingPlaybackProgress(value: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[keyTrackingPlaybackProgress(currentProfile(prefs))] = value
        }
    }

    suspend fun trackingTokens(profile: String, service: TrackingService): StoredTokens? {
        val prefs = context.dataStore.data.first()
        val (accessKey, refreshKey, expiresKey) = trackingTokenKeys(profile, service)
        val access = prefs[accessKey].orEmpty()
        val refresh = prefs[refreshKey].orEmpty()
        if (access.isBlank() && refresh.isBlank()) return null
        return StoredTokens(access, refresh, prefs[expiresKey] ?: 0L)
    }

    suspend fun saveTrackingTokens(profile: String, service: TrackingService, tokens: StoredTokens) {
        context.dataStore.edit { prefs ->
            val (accessKey, refreshKey, expiresKey) = trackingTokenKeys(profile, service)
            if (tokens.accessToken.isBlank() && tokens.refreshToken.isBlank()) {
                prefs.remove(accessKey)
                prefs.remove(refreshKey)
                prefs.remove(expiresKey)
            } else {
                prefs[accessKey] = tokens.accessToken
                prefs[refreshKey] = tokens.refreshToken
                prefs[expiresKey] = tokens.expiresAt
            }
        }
    }

    suspend fun clearTrackingTokens(profile: String, service: TrackingService) {
        context.dataStore.edit { prefs ->
            val (accessKey, refreshKey, expiresKey) = trackingTokenKeys(profile, service)
            prefs.remove(accessKey)
            prefs.remove(refreshKey)
            prefs.remove(expiresKey)
        }
    }

    suspend fun trackingMdbListKey(profile: String): String? =
        context.dataStore.data.first()[keyTrackingMdbListKey(profile)]
            ?.trim()
            ?.takeIf { it.isNotBlank() }

    suspend fun saveTrackingMdbListKey(profile: String, key: String) {
        val clean = key.trim().take(200)
        context.dataStore.edit { prefs ->
            val prefKey = keyTrackingMdbListKey(profile)
            if (clean.isEmpty()) prefs.remove(prefKey) else prefs[prefKey] = clean
        }
    }

    /** Explicit user action: copy metadata OAuth tokens into tracking, never the API key. */
    suspend fun copyMdbListOAuthToTracking(profile: String): Boolean {
        var copied = false
        context.dataStore.edit { prefs ->
            val access = prefs[keyMdbListAccess].orEmpty()
            val refresh = prefs[keyMdbListRefresh].orEmpty()
            if (access.isBlank() && refresh.isBlank()) {
                copied = false
                return@edit
            }
            val (accessKey, refreshKey, expiresKey) = trackingTokenKeys(profile, TrackingService.MDBLIST)
            if (access.isNotBlank()) prefs[accessKey] = access else prefs.remove(accessKey)
            if (refresh.isNotBlank()) prefs[refreshKey] = refresh else prefs.remove(refreshKey)
            prefs[expiresKey] = prefs[keyMdbListExpires]?.toLongOrNull() ?: 0L
            copied = true
        }
        return copied
    }

    suspend fun trackingConfigFor(profile: String): TrackingConfig {
        val prefs = context.dataStore.data.first()
        return trackingConfigFrom(prefs, profile)
    }

    suspend fun trackingPlaybackProgressFor(profile: String): Boolean =
        context.dataStore.data.first()[keyTrackingPlaybackProgress(profile)] ?: true

    suspend fun setSkipServicesEnabled(value: Boolean) {
        context.dataStore.edit { it[keySkipServices] = value }
    }

    suspend fun setSkipAutoEnabled(value: Boolean) {
        context.dataStore.edit { it[keySkipAuto] = value }
    }

    suspend fun setSkipAutoCountdownSeconds(value: Int) {
        context.dataStore.edit { it[keySkipCountdown] = value.coerceIn(0, 10) }
    }

    suspend fun setSkipAutoTypes(types: Set<String>) {
        context.dataStore.edit {
            it[keySkipTypes] = skipTypeNames.filter { name -> name in types }.joinToString(",")
        }
    }

    suspend fun setAnimeSkipClientId(value: String) {
        context.dataStore.edit { it[keyAnimeSkip] = value.trim().take(200) }
    }

    suspend fun setExternalMetadataEnabled(value: Boolean) {
        context.dataStore.edit { it[keyExternalMetadata] = value }
    }

    suspend fun setExternalRecommendationsEnabled(value: Boolean) {
        context.dataStore.edit { it[keyExternalRecommendations] = value }
    }

    suspend fun setExternalTrailersEnabled(value: Boolean) {
        context.dataStore.edit { it[keyExternalTrailers] = value }
    }

    suspend fun setRatingsInTilesEnabled(value: Boolean) {
        context.dataStore.edit { it[keyRatingsInTiles] = value }
    }

    suspend fun setAgeRatingsInTilesEnabled(value: Boolean) {
        context.dataStore.edit { it[keyAgeRatingsInTiles] = value }
    }

    suspend fun setDnsProvider(value: String) {
        if (!DnsProviders.isValid(value)) return
        context.dataStore.edit { it[keyDnsProvider] = value }
        // Apply right away, so a retry after the dialog uses the new DNS.
        DnsResolver.setProvider(value)
    }

    /** Confirmed genre choices of one profile and category. */
    private fun currentProfile(prefs: Preferences): String {
        val profiles = Profiles.decode(prefs[keyProfiles])
        return prefs[keyProfile]?.takeIf { it in profiles } ?: LibraryStore.DEFAULT_PROFILE
    }

    private fun trackingTokenKeys(
        profile: String,
        service: TrackingService
    ): Triple<Preferences.Key<String>, Preferences.Key<String>, Preferences.Key<Long>> = when (service) {
        TrackingService.SIMKL -> Triple(
            keyTrackingSimklAccess(profile),
            keyTrackingSimklRefresh(profile),
            keyTrackingSimklExpires(profile)
        )
        TrackingService.MAL -> Triple(
            keyTrackingMalAccess(profile),
            keyTrackingMalRefresh(profile),
            keyTrackingMalExpires(profile)
        )
        TrackingService.MDBLIST -> Triple(
            keyTrackingMdbListAccess(profile),
            keyTrackingMdbListRefresh(profile),
            keyTrackingMdbListExpires(profile)
        )
    }

    private fun trackingConnectedServicesFrom(prefs: Preferences, profile: String): Set<TrackingService> =
        buildSet {
            val (simklAccess, simklRefresh, _) = trackingTokenKeys(profile, TrackingService.SIMKL)
            if (!prefs[simklAccess].isNullOrBlank() || !prefs[simklRefresh].isNullOrBlank()) {
                add(TrackingService.SIMKL)
            }
            val (mdbListAccess, mdbListRefresh, _) = trackingTokenKeys(profile, TrackingService.MDBLIST)
            if (!prefs[mdbListAccess].isNullOrBlank() || !prefs[mdbListRefresh].isNullOrBlank() ||
                !prefs[keyTrackingMdbListKey(profile)].isNullOrBlank()
            ) {
                add(TrackingService.MDBLIST)
            }
            val (malAccess, malRefresh, _) = trackingTokenKeys(profile, TrackingService.MAL)
            if (!prefs[malAccess].isNullOrBlank() || !prefs[malRefresh].isNullOrBlank()) {
                add(TrackingService.MAL)
            }
        }

    private fun trackingConfigFrom(prefs: Preferences, profile: String): TrackingConfig = TrackingConfig(
        enabled = prefs[keyTrackingEnabled(profile)] ?: false,
        autoSync = prefs[keyTrackingAutoSync(profile)] ?: true,
        connected = trackingConnectedServicesFrom(prefs, profile),
        importService = parseTrackingImportService(prefs[keyTrackingImportService(profile)].orEmpty()),
        animeMode = parseTrackingAnimeMode(prefs[keyTrackingAnimeMode(profile)].orEmpty()),
        parallelEnabled = prefs[keyTrackingParallelEnabled(profile)] ?: false,
        parallelTargets = parseTrackingParallelTargets(prefs[keyTrackingParallelTargets(profile)].orEmpty())
    )

    suspend fun genreCounts(profile: String, kind: String): Map<String, Int> =
        GenreUsage.counts(
            GenreUsage.decode(context.dataStore.data.first()[keyGenreUsage]),
            profile,
            kind
        )

    suspend fun addGenreUse(profile: String, kind: String, slug: String) {
        context.dataStore.edit { prefs ->
            val old = GenreUsage.decode(prefs[keyGenreUsage])
            prefs[keyGenreUsage] = GenreUsage.encode(GenreUsage.increment(old, profile, kind, slug))
        }
    }

    /**
     * Counts a confirmed genre choice in the background, so leaving the view
     * right away does not cancel the write.
     */
    fun recordGenreUse(profile: String, kind: String, slug: String) {
        writeScope.launch { runCatching { addGenreUse(profile, kind, slug) } }
    }

    // One at a time, so a quick record and forget cannot overwrite each other.
    private val fastHosterMutex = Mutex()

    /** Fastest working provider of a title, remembered for the next start. */
    suspend fun fastHoster(titleKey: String): String =
        FastHosterMemory.hoster(
            FastHosterMemory.decode(context.dataStore.data.first()[keyFastHosters]),
            titleKey
        )

    suspend fun rememberFastHoster(titleKey: String, hoster: String) {
        if (titleKey.isBlank() || hoster.isBlank()) return
        context.dataStore.edit { prefs ->
            val old = FastHosterMemory.decode(prefs[keyFastHosters])
            val next = FastHosterMemory.remember(old, titleKey, hoster)
            if (next != old) prefs[keyFastHosters] = FastHosterMemory.encode(next)
        }
    }

    /** Saves the fast provider in the background, so a start never waits for it. */
    fun recordFastHoster(titleKey: String, hoster: String) {
        if (titleKey.isBlank() || hoster.isBlank()) return
        writeScope.launch {
            fastHosterMutex.withLock { runCatching { rememberFastHoster(titleKey, hoster) } }
        }
    }

    suspend fun forgetFastHoster(titleKey: String) {
        if (titleKey.isBlank()) return
        context.dataStore.edit { prefs ->
            val old = FastHosterMemory.decode(prefs[keyFastHosters])
            val next = FastHosterMemory.forget(old, titleKey)
            if (next != old) prefs[keyFastHosters] = FastHosterMemory.encode(next)
        }
    }

    /** Drops a slow remembered provider in the background. */
    fun removeFastHoster(titleKey: String) {
        if (titleKey.isBlank()) return
        writeScope.launch {
            fastHosterMutex.withLock { runCatching { forgetFastHoster(titleKey) } }
        }
    }
}
