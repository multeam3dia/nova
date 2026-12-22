package de.nova.player.tracking

import de.nova.player.data.SettingsStore
import kotlinx.coroutines.CancellationException

interface TrackingTokenStore {
    suspend fun load(profile: String, service: TrackingService): StoredTokens?
    suspend fun save(profile: String, service: TrackingService, tokens: StoredTokens)
    suspend fun clear(profile: String, service: TrackingService)
    suspend fun loadMdbListKey(profile: String): String?
    suspend fun saveMdbListKey(profile: String, key: String)
}

class SettingsTrackingTokenStore(private val settings: SettingsStore) : TrackingTokenStore {
    override suspend fun load(profile: String, service: TrackingService): StoredTokens? =
        settings.trackingTokens(profile, service)

    override suspend fun save(profile: String, service: TrackingService, tokens: StoredTokens) =
        settings.saveTrackingTokens(profile, service, tokens)

    override suspend fun clear(profile: String, service: TrackingService) =
        settings.clearTrackingTokens(profile, service)

    override suspend fun loadMdbListKey(profile: String): String? =
        settings.trackingMdbListKey(profile)

    override suspend fun saveMdbListKey(profile: String, key: String) =
        settings.saveTrackingMdbListKey(profile, key)
}

fun interface TokenRefresher {
    suspend fun refresh(refreshToken: String): StoredTokens
}

object TrackingAccessPolicy {
    @Suppress("UNUSED_PARAMETER")
    fun mdbListKey(trackingKey: String?, metadataKey: String?, embeddedKey: String?): String? =
        trackingKey?.trim()?.takeIf { it.isNotBlank() }
}

class TrackingAuthManager(
    private val store: TrackingTokenStore,
    private val refreshers: Map<TrackingService, TokenRefresher> = emptyMap(),
    private val now: () -> Long = { System.currentTimeMillis() },
    private val skewMs: Long = 60_000L
) {
    suspend fun auth(profile: String, service: TrackingService): TrackerAuth? = when (service) {
        TrackingService.MDBLIST -> mdbListAuth(profile)
        TrackingService.SIMKL, TrackingService.MAL -> bearerAuth(profile, service)
    }

    private suspend fun bearerAuth(profile: String, service: TrackingService): TrackerAuth? {
        val tokens = store.load(profile, service) ?: return null
        if (isValid(tokens)) return TrackerAuth.Bearer(tokens.accessToken)
        if (tokens.refreshToken.isBlank()) return null
        return tryRefresh(profile, service, tokens)
    }

    private suspend fun mdbListAuth(profile: String): TrackerAuth? {
        val tokens = store.load(profile, TrackingService.MDBLIST)
        if (tokens != null) {
            if (isValid(tokens)) return TrackerAuth.Bearer(tokens.accessToken)
            if (tokens.refreshToken.isNotBlank()) {
                tryRefresh(profile, TrackingService.MDBLIST, tokens)?.let { return it }
            }
        }
        val ownKey = TrackingAccessPolicy.mdbListKey(store.loadMdbListKey(profile), null, null)
        return ownKey?.let { TrackerAuth.MdbListKey(it) }
    }

    private fun isValid(tokens: StoredTokens): Boolean =
        tokens.accessToken.isNotBlank() && tokens.expiresAt > now() + skewMs

    private suspend fun tryRefresh(
        profile: String,
        service: TrackingService,
        tokens: StoredTokens
    ): TrackerAuth? {
        val refresher = refreshers[service] ?: return null
        return try {
            val fresh = refresher.refresh(tokens.refreshToken)
            if (fresh.accessToken.isBlank()) return null
            store.save(profile, service, keepRefresh(fresh, tokens))
            TrackerAuth.Bearer(fresh.accessToken)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun refresh(profile: String, service: TrackingService): TrackerAuth? {
        val tokens = store.load(profile, service)
        val refresher = refreshers[service]
        if (tokens == null || tokens.refreshToken.isBlank() || refresher == null) return null
        return try {
            val fresh = refresher.refresh(tokens.refreshToken)
            if (fresh.accessToken.isBlank()) return null
            store.save(profile, service, keepRefresh(fresh, tokens))
            TrackerAuth.Bearer(fresh.accessToken)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    private fun keepRefresh(fresh: StoredTokens, old: StoredTokens): StoredTokens =
        if (fresh.refreshToken.isBlank()) fresh.copy(refreshToken = old.refreshToken) else fresh
}
