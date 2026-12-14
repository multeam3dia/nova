package de.nova.player.ui

import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import de.nova.player.NovaApp
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.Stream
import de.nova.player.data.ProgressEntry
import de.nova.player.source.Sources
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private sealed interface PlayState {
    data object Loading : PlayState
    data class Ready(val stream: Stream, val hoster: String) : PlayState
    data class Fail(val message: String) : PlayState
}

@Composable
fun PlayerScreen(
    pageUrl: String,
    kindName: String,
    title: String,
    showTitle: String,
    poster: String?,
    season: Int,
    number: Int,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as NovaApp
    val kind = runCatching { Kind.valueOf(kindName) }.getOrDefault(Kind.ANIME)
    var state by remember(pageUrl) { mutableStateOf<PlayState>(PlayState.Loading) }
    var attempt by remember(pageUrl) { mutableStateOf(0) }
    // The small back button and the title show at the start and after a key
    // press, and they stay while the film is paused.
    var chrome by remember { mutableStateOf(true) }
    var paused by remember { mutableStateOf(false) }

    // A pause always brings the title back, and it stays while the film is paused.
    LaunchedEffect(paused) {
        if (paused) chrome = true
    }

    LaunchedEffect(chrome, paused) {
        if (chrome && !paused) {
            delay(4000)
            chrome = false
        }
    }

    // A film is longer than the screen timeout of a TV.
    val activity = context as? android.app.Activity
    DisposableEffect(Unit) {
        activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(pageUrl, attempt) {
        state = PlayState.Loading
        val source = Sources.of(kind)
        val settings = app.settings.flow.first()
        state = try {
            val hosters = source.hosters(pageUrl)
            if (hosters.isEmpty()) {
                PlayState.Fail("Kein Anbieter auf dieser Seite.")
            } else {
                val ordered = hosters.sortedWith(
                    compareBy(
                        { if (it.trackLabel.contains(settings.track, true)) 0 else 1 },
                        { if (it.name.equals(settings.hoster, true)) 0 else 1 }
                    )
                )
                var last: Throwable? = null
                var ready: PlayState? = null
                for (hoster in ordered) {
                    try {
                        val stream = source.resolve(hoster, pageUrl)
                        ready = PlayState.Ready(stream, hoster.name)
                        break
                    } catch (t: Throwable) {
                        last = t
                    }
                }
                ready ?: PlayState.Fail(last?.message ?: "Kein Stream gefunden.")
            }
        } catch (t: Throwable) {
            PlayState.Fail(t.message ?: "Unbekannter Fehler")
        }
    }

    // Remember where the user stopped.
    val resumeMs = remember(pageUrl) {
        app.library.progress.value[pageUrl]?.positionMs ?: 0L
    }

    // The remote back key leaves the player.
    BackHandler { onBack() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Any key brings the small back button back.
            .onPreviewKeyEvent {
                chrome = true
                false
            }
    ) {
        val current = state
        if (current is PlayState.Ready) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                VideoSurface(
                    stream = current.stream,
                    startMs = resumeMs,
                    onPlayingChanged = { playing -> paused = !playing },
                    // The player view owns the keys of the remote, so it reports
                    // every key press, seek and shown controller to Compose.
                    onUserInteraction = { chrome = true },
                    onProgress = { position, duration ->
                        val entry = ProgressEntry(
                            key = pageUrl,
                            title = title,
                            showTitle = showTitle,
                            url = pageUrl,
                            source = "",
                            kind = kind.name,
                            poster = poster,
                            season = season,
                            number = number,
                            positionMs = position,
                            durationMs = duration,
                            updatedAt = System.currentTimeMillis()
                        )
                        ProgressSink.save(app, entry)
                    }
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                when (current) {
                    PlayState.Loading -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Stream wird vorbereitet …",
                            color = Color.White,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                    }
                    is PlayState.Fail -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = "Kein Stream gefunden",
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = current.message,
                            color = Color.White.copy(alpha = 0.7f),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        TextButton(onClick = { attempt++ }) { Text("Andere Quelle versuchen") }
                    }
                    else -> Unit
                }
            }
        }

        // A small bar with the back button and the title. It hides itself after
        // a few seconds of playback, and it stays when the user pauses or seeks.
        AnimatedVisibility(
            visible = chrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            Row(
                modifier = Modifier
                    .padding(10.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
                    .padding(end = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.Default.ArrowBack,
                        contentDescription = "Zurück",
                        tint = Color.White
                    )
                }
                val headline = showTitle.ifBlank { title }
                val second = title.takeIf { it.isNotBlank() && it != headline }
                if (headline.isNotBlank()) {
                    Column(Modifier.padding(start = 2.dp)) {
                        Text(
                            text = headline,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (second != null) {
                            Text(
                                text = second,
                                color = Color.White.copy(alpha = 0.8f),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The progress callback fires from the player thread, so it is handed to a
 * coroutine that is owned by the app instead of a dying screen.
 */
internal object ProgressSink {
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    private var lastSave = 0L

    fun save(app: NovaApp, entry: ProgressEntry) {
        val now = System.currentTimeMillis()
        if (now - lastSave < 4000L) return
        lastSave = now
        scope.launch { app.library.saveProgress(entry) }
    }
}

@Composable
private fun VideoSurface(
    stream: Stream,
    startMs: Long,
    onProgress: (Long, Long) -> Unit,
    onPlayingChanged: (Boolean) -> Unit = {},
    onUserInteraction: () -> Unit = {}
) {
    val context = LocalContext.current
    val player = remember(stream) {
        val headers = buildMap {
            put("User-Agent", Net.UA)
            stream.referer?.let { put("Referer", it) }
            putAll(stream.headers)
        }
        val dataSource = DefaultHttpDataSource.Factory()
            .setUserAgent(Net.UA)
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(dataSource))
            .build()
            .apply {
                val item = MediaItem.Builder()
                    .setUri(stream.url)
                    .apply {
                        if (stream.url.contains(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
                    }
                    .build()
                setMediaItem(item)
                if (startMs > 5000) seekTo(startMs)
                prepare()
                playWhenReady = true
            }
    }

    DisposableEffect(stream) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                onPlayingChanged(isPlaying)
            }
        }
        player.addListener(listener)
        onDispose {
            onProgress(player.currentPosition, player.duration.coerceAtLeast(0))
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (true) {
            delay(5000)
            val duration = player.duration
            if (duration > 0) onProgress(player.currentPosition, duration)
        }
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                setPlayer(null)
                useController = true
                controllerShowTimeoutMs = 5000
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                // The controller shows up on pause, seek and key press.
                setControllerVisibilityListener(
                    object : PlayerView.ControllerVisibilityListener {
                        override fun onVisibilityChanged(visibility: Int) {
                            if (visibility == View.VISIBLE) onUserInteraction()
                        }
                    }
                )
                setOnKeyListener { _, _, _ ->
                    onUserInteraction()
                    false
                }
                // The remote needs the focus for play, pause and seeking.
                requestFocus()
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        update = { view -> view.player = player },
        modifier = Modifier.fillMaxSize()
    )
}

