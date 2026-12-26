package de.nova.player.player

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.media.app.NotificationCompat as MediaCompat
import androidx.media3.common.Player
import coil.Coil
import coil.request.ImageRequest
import de.nova.player.MainActivity
import de.nova.player.R
import de.nova.player.data.Diagnose
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Phone media controls: one session for the running player, plus the
 * notification that keeps playback in the foreground while the screen is
 * locked. Fire TV never touches this class.
 */
class PhonePlayback(context: Context) {
    /** The running notification service. It receives every new notification. */
    interface Host {
        /** [keepAwake] is true while playing, while the next episode loads and between players. */
        fun update(notification: Notification, keepAwake: Boolean)
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var session: MediaSessionCompat? = null
    private var boundPlayer: Player? = null
    private var host: Host? = null
    private var serviceStarted = false
    private var loadingNext = false
    private var waitingForTrack = false

    private var primary = ""
    private var secondary = ""
    private var artworkUrl: String? = null
    private var artwork: Bitmap? = null
    private var artworkJob: Job? = null
    private var lastDurationMs = 0L

    private var nextAvailable = false
    private var onNext: () -> Unit = {}

    private val sessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlay() = play()

        override fun onPause() = pause()

        override fun onSeekTo(pos: Long) = seekTo(pos)

        override fun onRewind() = seekBy(-BackgroundPlayback.SEEK_STEP_MS)

        override fun onFastForward() = seekBy(BackgroundPlayback.SEEK_STEP_MS)

        override fun onSkipToNext() = next()

        override fun onStop() = pause()

        override fun onCustomAction(action: String?, extras: Bundle?) {
            when (action) {
                CUSTOM_REWIND -> seekBy(-BackgroundPlayback.SEEK_STEP_MS)
                CUSTOM_FORWARD -> seekBy(BackgroundPlayback.SEEK_STEP_MS)
                else -> super.onCustomAction(action, extras)
            }
        }

    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = publish()

        override fun onPlaybackStateChanged(playbackState: Int) = publish()

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = publish()

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) = publish()
    }

    /** Connects the running player to the session and starts the service once. */
    fun bind(player: Player, hasNext: Boolean, onNextEpisode: () -> Unit) {
        ensureSession()
        if (boundPlayer !== player) {
            boundPlayer?.removeListener(playerListener)
            boundPlayer = player
            player.addListener(playerListener)
        }
        nextAvailable = hasNext
        onNext = onNextEpisode
        loadingNext = false
        waitingForTrack = false
        lastDurationMs = 0L
        startServiceOnce()
        publish()
    }

    /** The player goes away, e.g. for the next episode. The service stays. */
    fun unbind(player: Player) {
        if (boundPlayer !== player) return
        player.removeListener(playerListener)
        boundPlayer = null
        nextAvailable = false
        onNext = {}
        publish()
    }

    /** Keeps the CPU awake while the next episode is looked up and starts. */
    fun setNextLoading(loading: Boolean) {
        if (loadingNext == loading) return
        loadingNext = loading
        publish()
    }

    /** While the user decides about a missing track, the CPU may sleep. */
    fun setWaitingForTrack(waiting: Boolean) {
        if (waitingForTrack == waiting) return
        waitingForTrack = waiting
        publish()
    }

    /** Shows or hides the "next episode" button in the controls. */
    fun setNextAvailable(available: Boolean) {
        if (nextAvailable == available) return
        nextAvailable = available
        publish()
    }

    /** Sets the title and cover shown on the lock screen and in the notification. */
    fun updateMedia(title: String, subtitle: String, posterUrl: String?) {
        val textChanged = primary != title || secondary != subtitle
        primary = title
        secondary = subtitle
        if (artworkUrl != posterUrl) {
            artworkUrl = posterUrl
            artwork = null
            artworkJob?.cancel()
            artworkJob = null
            if (!posterUrl.isNullOrBlank()) loadArtwork(posterUrl)
        }
        if (textChanged) publish()
    }

    /** Ends the session and the foreground service, e.g. when leaving the player. */
    fun stop() {
        boundPlayer?.removeListener(playerListener)
        boundPlayer = null
        nextAvailable = false
        onNext = {}
        loadingNext = false
        waitingForTrack = false
        lastDurationMs = 0L
        session?.let { current ->
            current.isActive = false
            current.release()
        }
        session = null
        host = null
        serviceStarted = false
        runCatching { appContext.stopService(Intent(appContext, PlaybackService::class.java)) }
        runCatching {
            NotificationManagerCompat.from(appContext)
                .cancel(BackgroundPlayback.NOTIFICATION_ID)
        }
    }

    fun attachHost(serviceHost: Host) {
        host = serviceHost
        publish()
    }

    fun detachHost(serviceHost: Host) {
        if (host === serviceHost) {
            host = null
            // A service that died outside stop() must start again on next bind.
            serviceStarted = false
        }
    }

    /** The service stopped before it could show a notification; allow a new start. */
    fun serviceNotStarted() {
        if (host == null) serviceStarted = false
    }

    fun play() {
        val player = boundPlayer ?: return
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
        player.play()
        publish()
    }

    fun pause() {
        boundPlayer?.pause()
        publish()
    }

    fun toggle() {
        val player = boundPlayer ?: return
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) pause() else play()
    }

    fun seekBy(deltaMs: Long) {
        val player = boundPlayer ?: return
        val duration = player.duration.takeIf { it > 0L } ?: 0L
        val position = player.currentPosition.coerceAtLeast(0L)
        player.seekTo(BackgroundPlayback.seekTarget(position, duration, deltaMs))
        publish()
    }

    fun seekTo(positionMs: Long) {
        val player = boundPlayer ?: return
        val duration = player.duration.takeIf { it > 0L } ?: 0L
        val target = if (duration > 0L) {
            positionMs.coerceIn(0L, duration)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        player.seekTo(target)
        publish()
    }

    /** Starts the next episode when the button is shown. */
    fun next() {
        if (nextAvailable) onNext.invoke()
    }

    /** The notification for the current state, or null without a session. */
    fun buildNotification(): Notification? {
        val current = session ?: return null
        val actions = BackgroundPlayback.actions(isPlayingNow(), nextAvailable)
        val style = MediaCompat.MediaStyle()
            .setMediaSession(current.sessionToken)
            .setShowActionsInCompactView(*BackgroundPlayback.compactIndices(actions.size))
        val builder = NotificationCompat.Builder(appContext, BackgroundPlayback.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_playback_play)
            .setContentTitle(primary.ifBlank { "Nova" })
            .setContentIntent(openAppIntent())
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setOngoing(true)
            .setStyle(style)
        if (secondary.isNotBlank()) builder.setContentText(secondary)
        artwork?.let { builder.setLargeIcon(it) }
        for (action in actions) {
            builder.addAction(
                actionIcon(action),
                actionTitle(action),
                servicePendingIntent(actionServiceAction(action))
            )
        }
        return builder.build()
    }

    private fun isPlayingNow(): Boolean {
        val player = boundPlayer ?: return false
        return player.playWhenReady && player.playbackState != Player.STATE_ENDED
    }

    private fun ensureSession(): MediaSessionCompat {
        session?.let { return it }
        val created = MediaSessionCompat(appContext, "NovaPlayback")
        created.setCallback(sessionCallback, mainHandler)
        created.setSessionActivity(openAppIntent())
        created.isActive = true
        session = created
        return created
    }

    private fun startServiceOnce() {
        if (serviceStarted) return
        serviceStarted = true
        runCatching {
            ContextCompat.startForegroundService(
                appContext,
                Intent(appContext, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_SHOW)
            )
        }.onFailure {
            serviceStarted = false
            Diagnose.log(
                "Player",
                "Hintergrundwiedergabe nicht verfügbar (${it.javaClass.simpleName})"
            )
        }
    }

    private fun publish() {
        val current = session ?: return
        val player = boundPlayer
        val playingNow = isPlayingNow()
        val state = when {
            player == null -> PlaybackStateCompat.STATE_PAUSED
            player.playbackState == Player.STATE_ENDED -> PlaybackStateCompat.STATE_PAUSED
            player.playbackState == Player.STATE_BUFFERING -> PlaybackStateCompat.STATE_BUFFERING
            player.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            player.playWhenReady -> PlaybackStateCompat.STATE_BUFFERING
            else -> PlaybackStateCompat.STATE_PAUSED
        }
        val duration = player?.duration?.takeIf { it > 0L } ?: lastDurationMs
        if (player != null) lastDurationMs = duration
        val position = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        // Android 13+ builds its controls from the state: slot 1 is play/pause,
        // slot 2 rewind, slot 3 next (or forward) and slot 4 forward. Compact
        // shows three buttons, the opened player shows all four.
        val stateBuilder = PlaybackStateCompat.Builder()
            .setActions(playbackActions())
            .setState(
                state,
                position,
                if (state == PlaybackStateCompat.STATE_PLAYING) 1f else 0f
            )
            .addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    CUSTOM_REWIND,
                    "10 Sekunden zurück",
                    R.drawable.nova_player_rewind
                ).build()
            )
            .addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    CUSTOM_FORWARD,
                    "10 Sekunden vor",
                    R.drawable.nova_player_fastforward
                ).build()
            )
        current.setPlaybackState(stateBuilder.build())
        current.setMetadata(buildMetadata(duration))
        val notification = buildNotification() ?: return
        // The CPU stays awake while playing, while the next episode loads and
        // between players. After a real end only the short linger remains.
        host?.update(
            notification,
            keepAwake = BackgroundPlayback.keepsCpuAwake(
                playingNow = playingNow,
                loadingNext = loadingNext,
                playerMissing = player == null,
                waitingForTrack = waitingForTrack
            )
        )
    }

    private fun playbackActions(): Long {
        var actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_REWIND or
            PlaybackStateCompat.ACTION_FAST_FORWARD
        if (nextAvailable) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
        return actions
    }

    private fun buildMetadata(durationMs: Long): MediaMetadataCompat {
        val title = primary.ifBlank { "Nova" }
        val builder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "Nova")
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs.coerceAtLeast(0L))
        if (secondary.isNotBlank()) {
            builder.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, secondary)
            builder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, secondary)
        }
        artwork?.let { builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it) }
        return builder.build()
    }

    private fun loadArtwork(url: String) {
        artworkJob = scope.launch {
            val bitmap = try {
                val result = Coil.imageLoader(appContext).execute(
                    ImageRequest.Builder(appContext)
                        .data(url)
                        .size(ARTWORK_SIZE, ARTWORK_SIZE)
                        .allowHardware(false)
                        .build()
                )
                result.drawable?.toBitmap(ARTWORK_SIZE, ARTWORK_SIZE)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                null
            }
            if (artworkUrl == url) {
                artwork = bitmap
                publish()
            }
        }
    }

    private fun actionIcon(action: BackgroundPlayback.Action): Int = when (action) {
        BackgroundPlayback.Action.REWIND -> R.drawable.nova_player_rewind
        BackgroundPlayback.Action.PLAY -> R.drawable.ic_playback_play
        BackgroundPlayback.Action.PAUSE -> R.drawable.ic_playback_pause
        BackgroundPlayback.Action.FORWARD -> R.drawable.nova_player_fastforward
        BackgroundPlayback.Action.NEXT -> R.drawable.ic_playback_next
    }

    private fun actionTitle(action: BackgroundPlayback.Action): String = when (action) {
        BackgroundPlayback.Action.REWIND -> "10 Sekunden zurück"
        BackgroundPlayback.Action.PLAY -> "Weiter"
        BackgroundPlayback.Action.PAUSE -> "Pause"
        BackgroundPlayback.Action.FORWARD -> "10 Sekunden vor"
        BackgroundPlayback.Action.NEXT -> "Nächste Folge"
    }

    private fun actionServiceAction(action: BackgroundPlayback.Action): String = when (action) {
        BackgroundPlayback.Action.REWIND -> PlaybackService.ACTION_REWIND
        BackgroundPlayback.Action.PLAY -> PlaybackService.ACTION_PLAY
        BackgroundPlayback.Action.PAUSE -> PlaybackService.ACTION_PAUSE
        BackgroundPlayback.Action.FORWARD -> PlaybackService.ACTION_FORWARD
        BackgroundPlayback.Action.NEXT -> PlaybackService.ACTION_NEXT
    }

    private fun servicePendingIntent(action: String): PendingIntent {
        val intent = Intent(appContext, PlaybackService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(appContext, action.hashCode(), intent, flags)
        } else {
            PendingIntent.getService(appContext, action.hashCode(), intent, flags)
        }
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag()
        )
    }

    private fun immutableFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

    private companion object {
        const val CUSTOM_REWIND = "de.nova.player.action.REWIND"
        const val CUSTOM_FORWARD = "de.nova.player.action.FORWARD"
        const val ARTWORK_SIZE = 256
    }
}
