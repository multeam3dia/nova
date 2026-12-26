package de.nova.player.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import de.nova.player.NovaApp
import de.nova.player.data.Diagnose

/**
 * Foreground service for phone playback: keeps the sound alive while the
 * screen is locked and shows the media notification. Only the phone player
 * binds to it; Fire TV never starts it.
 */
class PlaybackService : Service(), PhonePlayback.Host {
    private val manager: PhonePlayback
        get() = (application as NovaApp).phonePlayback

    private var wakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val releaseWakeLockRunnable = Runnable { releaseWakeLock() }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = manager.buildNotification()
        if (notification == null) {
            manager.serviceNotStarted()
            stopSelf()
            return START_NOT_STICKY
        }
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    BackgroundPlayback.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(BackgroundPlayback.NOTIFICATION_ID, notification)
            }
        }.isSuccess
        if (!started) {
            Diagnose.log("Player", "Hintergrundwiedergabe: Benachrichtigung konnte nicht starten")
            manager.serviceNotStarted()
            stopSelf()
            return START_NOT_STICKY
        }
        manager.attachHost(this)
        when (intent?.action) {
            ACTION_PLAY -> manager.play()
            ACTION_PAUSE -> manager.pause()
            ACTION_REWIND -> manager.seekBy(-BackgroundPlayback.SEEK_STEP_MS)
            ACTION_FORWARD -> manager.seekBy(BackgroundPlayback.SEEK_STEP_MS)
            ACTION_NEXT -> manager.next()
            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun update(notification: Notification, keepAwake: Boolean) {
        runCatching {
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.notify(BackgroundPlayback.NOTIFICATION_ID, notification)
        }.onFailure {
            Diagnose.log("Player", "Hintergrundwiedergabe: Benachrichtigung nicht aktualisiert")
        }
        mainHandler.removeCallbacks(releaseWakeLockRunnable)
        if (keepAwake) {
            renewWakeLock()
        } else {
            // After a pause or the end, keep the CPU briefly, so the next
            // episode can start without a gap while the screen is locked.
            mainHandler.postDelayed(releaseWakeLockRunnable, WAKE_LOCK_LINGER_MS)
        }
    }

    override fun onDestroy() {
        manager.detachHost(this)
        mainHandler.removeCallbacks(releaseWakeLockRunnable)
        releaseWakeLock()
        wakeLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun renewWakeLock() {
        val lock = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:playback")
            ?.apply { setReferenceCounted(false) }
            ?.also { wakeLock = it }
            ?: return
        runCatching {
            if (lock.isHeld) lock.release()
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        runCatching { if (lock.isHeld) lock.release() }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            BackgroundPlayback.CHANNEL_ID,
            "Wiedergabe",
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = "Steuerung der laufenden Wiedergabe"
        channel.setShowBadge(false)
        (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_SHOW = "de.nova.player.action.SHOW"
        const val ACTION_PLAY = "de.nova.player.action.PLAY"
        const val ACTION_PAUSE = "de.nova.player.action.PAUSE"
        const val ACTION_REWIND = "de.nova.player.action.REWIND"
        const val ACTION_FORWARD = "de.nova.player.action.FORWARD"
        const val ACTION_NEXT = "de.nova.player.action.NEXT"
        private const val WAKE_LOCK_TIMEOUT_MS = 24 * 60 * 60 * 1000L
        private const val WAKE_LOCK_LINGER_MS = 30_000L
    }
}
