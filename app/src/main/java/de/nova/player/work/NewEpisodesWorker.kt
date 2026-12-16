package de.nova.player.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.nova.player.NovaApp
import de.nova.player.data.CheckInterval
import de.nova.player.data.CheckMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** The background service that checks the watchlist for new episodes. */
class NewEpisodesWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NovaApp ?: return Result.success()
        val settings = runCatching { app.settings.flow.first() }.getOrNull()
            ?: return Result.success()
        if (CheckMode.parse(settings.newEpisodesCheck) != CheckMode.BACKGROUND) {
            return Result.success()
        }
        for (profile in settings.profiles) {
            runCatching {
                val library = app.libraryFor(profile)
                // The watchlist comes from the database. Wait for the first read.
                withTimeoutOrNull(15_000) { library.loaded.first { it } }
                app.runCheck(profile)
            }
        }
        return Result.success()
    }
}

/** Keeps the background work in line with the setting. */
object NewEpisodesScheduler {
    const val WORK_NAME = "new_episodes_check"

    fun sync(context: Context, mode: String, hours: Int) = sync(context, mode, hours, null)

    fun sync(context: Context, mode: String, hours: Int, workManager: WorkManager?) {
        val manager = workManager ?: WorkManager.getInstance(context)
        if (CheckMode.parse(mode) != CheckMode.BACKGROUND) {
            manager.cancelUniqueWork(WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<NewEpisodesWorker>(
            CheckInterval.clamp(hours).toLong(),
            TimeUnit.HOURS
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        manager.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
