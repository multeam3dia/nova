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
import de.nova.player.data.NewEpisodesLogic
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** The background service that checks the watchlist for new episodes. */
class NewEpisodesWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NovaApp ?: return Result.success()
        val settings = try {
            app.settings.flow.first()
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            return Result.success()
        }
        if (CheckMode.parse(settings.newEpisodesCheck) != CheckMode.BACKGROUND) {
            return Result.success()
        }
        for (profile in settings.profiles) {
            try {
                val library = app.libraryFor(profile)
                // The watchlist comes from the database. Skip the check when it
                // is not loaded in time, because prune would drop all entries.
                NewEpisodesLogic.afterLoaded(library.loaded, LOAD_TIMEOUT_MS) {
                    app.runCheck(profile)
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                // One profile fails: the next profile still gets its check.
                // The next periodic run tries again.
            }
        }
        return Result.success()
    }

    companion object {
        const val LOAD_TIMEOUT_MS = 15_000L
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
