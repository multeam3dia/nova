package de.nova.player.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.nova.player.NovaApp
import de.nova.player.tracking.TrackingConfig
import de.nova.player.tracking.TrackingPlan
import de.nova.player.tracking.TrackingSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

enum class TrackingWorkDecision { CANCEL, MANUAL_ONLY, SCHEDULE }

object TrackingWorkPolicy {
    fun shouldSync(
        trackingEnabled: Boolean,
        autoSync: Boolean,
        plan: TrackingPlan
    ): Boolean = trackingEnabled && autoSync && plan.active

    fun decision(
        enabled: Boolean,
        autoSync: Boolean,
        plan: TrackingPlan
    ): TrackingWorkDecision = when {
        !enabled || !plan.active -> TrackingWorkDecision.CANCEL
        !autoSync -> TrackingWorkDecision.MANUAL_ONLY
        else -> TrackingWorkDecision.SCHEDULE
    }

    fun shouldSchedule(
        enabled: Boolean,
        autoSync: Boolean,
        plan: TrackingPlan
    ): Boolean = decision(enabled, autoSync, plan) == TrackingWorkDecision.SCHEDULE

    fun decision(configs: List<TrackingConfig>): TrackingWorkDecision {
        val decisions = configs.map {
            decision(it.enabled, it.autoSync, TrackingSelection.plan(it))
        }
        return when {
            decisions.any { it == TrackingWorkDecision.SCHEDULE } -> TrackingWorkDecision.SCHEDULE
            decisions.all { it == TrackingWorkDecision.CANCEL } -> TrackingWorkDecision.CANCEL
            else -> TrackingWorkDecision.MANUAL_ONLY
        }
    }

    /** Syncs every profile with active auto-sync. One failure does not stop the rest. */
    suspend fun syncActiveProfiles(
        profiles: List<String>,
        configFor: suspend (String) -> TrackingConfig,
        sync: suspend (String) -> Unit
    ) {
        for (profile in profiles) {
            try {
                val cfg = configFor(profile)
                val plan = TrackingSelection.plan(cfg)
                if (shouldSync(cfg.enabled, cfg.autoSync, plan)) {
                    sync(profile)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // One profile fails: the next profile still gets its sync.
            }
        }
    }
}

class TrackingWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NovaApp ?: return Result.success()
        val current = try {
            app.settings.flow.first()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            return Result.success()
        }
        TrackingWorkPolicy.syncActiveProfiles(
            profiles = current.profiles,
            configFor = { profile -> app.settings.trackingConfigFor(profile) },
            sync = { profile -> app.tracking.sync(profile) }
        )
        return Result.success()
    }
}

object TrackingScheduler {
    const val WORK_NAME = "tracking_sync"
    const val NOW_WORK_NAME = "tracking_sync_now"
    private const val PERIOD_HOURS = 6L
    private const val INITIAL_DELAY_MINUTES = 2L

    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun sync(context: Context, configs: List<TrackingConfig>, workManager: WorkManager? = null) {
        val decision = TrackingWorkPolicy.decision(configs)
        val manager = workManager ?: WorkManager.getInstance(context)
        when (decision) {
            TrackingWorkDecision.CANCEL, TrackingWorkDecision.MANUAL_ONLY -> {
                manager.cancelUniqueWork(WORK_NAME)
                manager.cancelUniqueWork(NOW_WORK_NAME)
            }
            TrackingWorkDecision.SCHEDULE -> {
                val request = PeriodicWorkRequestBuilder<TrackingWorker>(
                    PERIOD_HOURS,
                    TimeUnit.HOURS
                )
                    .setConstraints(networkConstraints())
                    .build()
                manager.enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
            }
        }
    }

    fun requestSync(context: Context) {
        val manager = WorkManager.getInstance(context)
        val request = OneTimeWorkRequestBuilder<TrackingWorker>()
            .setInitialDelay(INITIAL_DELAY_MINUTES, TimeUnit.MINUTES)
            .setConstraints(networkConstraints())
            .build()
        manager.enqueueUniqueWork(NOW_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /** Drops a waiting one-time sync, e.g. after a direct sync on reconnect. */
    fun cancelPendingSync(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(NOW_WORK_NAME)
    }
}
