package de.nova.player.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import de.nova.player.MainActivity
import de.nova.player.NovaApp
import de.nova.player.data.DownloadLogic
import de.nova.player.data.DownloadState
import de.nova.player.data.DownloadTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps running downloads alive while the app is in the background and shows
 * their progress in the notification shade. The queue itself lives in
 * [de.nova.player.data.OfflineDownloads] and survives a process kill.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var monitor: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(emptyList()),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
        )
        acquireWakeLock()
        if (monitor?.isActive != true) {
            monitor = scope.launch {
                // Renew the wake lock while the service runs, so a long
                // download keeps the CPU awake and a leaked lock ends itself.
                launch {
                    while (isActive) {
                        delay(WAKE_LOCK_RENEW_MS)
                        renewWakeLock()
                    }
                }
                val downloads = (application as NovaApp).downloads
                downloads.tasks.collectLatest { tasks ->
                    val active = DownloadLogic.activeTasks(tasks)
                    if (active.isEmpty()) {
                        // Tasks restored at app start need a moment to appear.
                        delay(STOP_DELAY_MS)
                        if (DownloadLogic.activeTasks(downloads.tasks.value).isEmpty()) {
                            ServiceCompat.stopForeground(
                                this@DownloadService,
                                ServiceCompat.STOP_FOREGROUND_REMOVE
                            )
                            stopSelf()
                        }
                    } else {
                        (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                            ?.notify(NOTIFICATION_ID, buildNotification(active))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        monitor?.cancel()
        monitor = null
        scope.cancel()
        runCatching {
            wakeLock?.let { lock -> if (lock.isHeld) lock.release() }
        }
        wakeLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Fortschritt laufender Downloads"
            setShowBadge(false)
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val power = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = runCatching {
            power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:downloads").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }.getOrNull()
    }

    private fun renewWakeLock() {
        val lock = wakeLock ?: return
        runCatching {
            if (lock.isHeld) lock.release()
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun buildNotification(tasks: List<DownloadTask>) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(
                if (tasks.size > 1) "Downloads (${tasks.size})" else "Download"
            )
            .setContentText(notificationText(tasks))
            .setStyle(NotificationCompat.BigTextStyle().bigText(notificationText(tasks)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openAppIntent())
            .apply {
                val running = tasks.firstOrNull { it.state is DownloadState.Running }
                val percent = (running?.state as? DownloadState.Running)?.percent
                if (running != null) {
                    if (percent != null) {
                        setProgress(100, percent.coerceIn(0, 100), false)
                    } else {
                        setProgress(0, 0, true)
                    }
                }
            }
            .build()

    private fun notificationText(tasks: List<DownloadTask>): String {
        val task = tasks.firstOrNull { it.state is DownloadState.Running }
            ?: tasks.firstOrNull()
            ?: return "Download läuft"
        val title = task.request.showTitle.ifBlank { task.request.title }
        return "$title · ${DownloadLogic.progressText(task.state)}"
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val extra = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE
        } else {
            0
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or extra
        )
    }

    companion object {
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 4201
        private const val STOP_DELAY_MS = 1200L
        private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1000L
        private const val WAKE_LOCK_RENEW_MS = 5 * 60 * 1000L

        fun start(context: Context) {
            val intent = Intent(context, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
