package de.nova.player.tracking

import de.nova.player.core.Episode
import de.nova.player.core.Kind
import de.nova.player.core.SourceId
import de.nova.player.data.SettingsStore
import de.nova.player.metadata.MdbListOAuth
import de.nova.player.work.TrackingWorkDecision
import de.nova.player.work.TrackingWorkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

class TrackingCoordinator(
    private val settings: SettingsStore,
    private val store: TrackingStore,
    private val manager: TrackingManager,
    private val authStore: TrackingTokenStore,
    private val providers: Map<TrackingService, TrackerProvider>,
    private val simklOAuth: SimklOAuth?,
    private val mdbListOAuth: MdbListOAuth?,
    private val malOAuth: MalOAuth?,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val applyScheduler: suspend (TrackingWorkDecision) -> Unit = {}
) {

    private val pendingMal = mutableMapOf<String, MalAuthRequest>()
    private val _bindingSync = MutableStateFlow<BindingSyncState?>(null)
    val bindingSync: StateFlow<BindingSyncState?> = _bindingSync.asStateFlow()
    private var bindingSyncSeq = 0L

    suspend fun config(profile: String): TrackingConfig = settings.trackingConfigFor(profile)

    suspend fun plan(profile: String): TrackingPlan = TrackingSelection.plan(config(profile))

    fun bindingFlow(profile: String): Flow<List<TrackingBinding>> = store.bindingFlow(profile)

    fun conflicts(profile: String): Flow<List<TrackingConflict>> = store.conflicts(profile)

    fun reports(profile: String): Flow<List<ServiceReport>> = store.reports(profile)

    fun pendingCount(profile: String): Flow<Int> = store.pendingCount(profile)

    fun needsBinding(profile: String): Flow<List<TrackingOutboxRow>> = store.needsBinding(profile)

    suspend fun sync(profile: String): TrackingReport {
        if (!plan(profile).active) return TrackingReport(now())
        return manager.sync(profile)
    }

    @Synchronized
    fun startBindingSync(
        profile: String,
        service: TrackingService,
        titleKey: String,
        openBefore: Int
    ): Long {
        val id = ++bindingSyncSeq
        _bindingSync.value = BindingSyncState(
            id = id, profile = profile, service = service, titleKey = titleKey,
            running = true, openBefore = openBefore
        )
        return id
    }

    @Synchronized
    fun finishBindingSync(
        id: Long,
        profile: String,
        service: TrackingService,
        titleKey: String,
        openBefore: Int,
        openAfter: Int,
        report: TrackingReport?,
        error: String?
    ) {
        if (_bindingSync.value?.id != id) return
        _bindingSync.value = BindingSyncState(
            id = id, profile = profile, service = service, titleKey = titleKey,
            running = false, openBefore = openBefore, openAfter = openAfter,
            report = report, error = error
        )
    }

    @Synchronized
    fun clearBindingSync(id: Long) {
        if (_bindingSync.value?.id == id) _bindingSync.value = null
    }

    suspend fun syncNow(profile: String): TrackingReport {
        if (!plan(profile).active) return TrackingReport(now())
        return manager.sync(profile)
    }

    suspend fun search(
        service: TrackingService,
        query: String,
        kind: TrackKind
    ): List<RemoteItem> {
        if (query.isBlank()) return emptyList()
        val profile = settings.flow.first().profile
        return manager.searchForBinding(profile, service, query, kind)
    }

    suspend fun bind(
        profile: String,
        service: TrackingService,
        titleKey: String,
        kind: Kind,
        title: String,
        source: SourceId,
        remote: RemoteItem
    ): Boolean = manager.bindManually(
        profile, service, titleKey, kind, title, source, remote
    )

    suspend fun applyRemoteToEpisodes(
        profile: String,
        titleKey: String,
        kind: Kind,
        title: String,
        source: SourceId,
        episodes: List<Episode>,
        refreshRemote: Boolean = false
    ): Int = manager.applyRemoteToEpisodes(
        profile, titleKey, kind, title, source, episodes, refreshRemote
    )

    suspend fun resolveConflict(profile: String, conflictId: Long, chooseLocal: Boolean) {
        manager.resolveConflict(profile, conflictId, chooseLocal)
    }

    suspend fun resumePercent(profile: String, episodeKey: String): Int? =
        store.resumePercent(profile, episodeKey)

    suspend fun consumeResume(profile: String, episodeKey: String) {
        store.consumeResume(profile, episodeKey)
    }

    suspend fun disconnect(profile: String, service: TrackingService) {
        val token = try {
            authStore.load(profile, service)?.accessToken?.takeIf { it.isNotBlank() }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
        if (token != null) {
            try {
                when (service) {
                    TrackingService.SIMKL -> simklOAuth?.revoke(token)
                    TrackingService.MDBLIST -> mdbListOAuth?.revoke(token)
                    TrackingService.MAL -> Unit
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
        }
        if (service == TrackingService.MAL) {
            synchronized(pendingMal) { pendingMal.remove(profile) }
        }
        val scheduler = applyScheduler
        TrackingDisconnect(
            clearTokens = { p, s -> authStore.clear(p, s) },
            clearKey = { p -> authStore.saveMdbListKey(p, "") },
            clearService = { p, s -> store.clearService(p, s) },
            config = { settings.trackingConfigFor(profile) },
            decision = {
                TrackingWorkPolicy.decision(it.enabled, it.autoSync, TrackingSelection.plan(it))
            },
            applyScheduler = { scheduler(it) }
        ).run(profile, service)
    }

    suspend fun copyMdbListOAuth(profile: String): Boolean =
        settings.copyMdbListOAuthToTracking(profile)

    suspend fun saveMdbListKey(profile: String, key: String) {
        settings.saveTrackingMdbListKey(profile, key)
    }

    fun serviceConfigured(service: TrackingService): Boolean = providers.containsKey(service)

    fun deviceLoginConfigured(service: TrackingService): Boolean =
        serviceConfigured(service) && when (service) {
            TrackingService.SIMKL -> simklOAuth != null
            TrackingService.MDBLIST -> mdbListOAuth != null
            TrackingService.MAL -> false
        }

    suspend fun connected(profile: String, service: TrackingService): Boolean =
        config(profile).connected.contains(service)

    suspend fun startSimklDevice(): SimklOAuth.DeviceCode? {
        if (!serviceConfigured(TrackingService.SIMKL)) return null
        val oauth = simklOAuth ?: return null
        return try {
            oauth.startDevice()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun pollSimkl(deviceCode: String, interval: Int): SimklOAuth.PollResult? {
        if (!serviceConfigured(TrackingService.SIMKL)) return null
        val oauth = simklOAuth ?: return null
        return try {
            oauth.poll(deviceCode, interval)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun saveSimklTokens(profile: String, tokens: SimklOAuth.Tokens) {
        authStore.save(
            profile,
            TrackingService.SIMKL,
            StoredTokens(tokens.accessToken, tokens.refreshToken, tokens.expiresAt)
        )
    }

    suspend fun startMdbListDevice(): MdbListOAuth.DeviceCode? {
        if (!serviceConfigured(TrackingService.MDBLIST)) return null
        val oauth = mdbListOAuth ?: return null
        return try {
            oauth.start()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun pollMdbList(deviceCode: String, interval: Int): MdbListOAuth.PollResult? {
        if (!serviceConfigured(TrackingService.MDBLIST)) return null
        val oauth = mdbListOAuth ?: return null
        return try {
            oauth.poll(deviceCode, interval)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun saveMdbListTokens(profile: String, tokens: MdbListOAuth.Tokens) {
        authStore.save(
            profile,
            TrackingService.MDBLIST,
            StoredTokens(tokens.accessToken, tokens.refreshToken, tokens.expiresAt)
        )
    }

    suspend fun startMalAuth(profile: String): MalAuthRequest? {
        if (!serviceConfigured(TrackingService.MAL)) return null
        val oauth = malOAuth ?: return null
        return try {
            val request = oauth.request()
            synchronized(pendingMal) { pendingMal[profile] = request }
            request
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun completeMalAuth(profile: String, pasted: String): Boolean {
        if (!serviceConfigured(TrackingService.MAL)) return false
        val oauth = malOAuth ?: return false
        val request = synchronized(pendingMal) { pendingMal[profile] } ?: return false
        return try {
            val tokens = oauth.exchange(pasted, request) ?: return false
            authStore.save(profile, TrackingService.MAL, tokens)
            synchronized(pendingMal) {
                if (pendingMal[profile] === request) pendingMal.remove(profile)
            }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            false
        }
    }
}
