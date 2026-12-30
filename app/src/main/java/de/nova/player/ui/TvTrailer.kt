package de.nova.player.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.nova.player.source.Trailers
import kotlinx.coroutines.delay
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean

/** What the TV trailer player shows: HTML in a base page or a plain page link. */
internal data class TrailerTarget(
    val url: String,
    val html: String? = null,
    /** True when the page reports start and player errors to Nova. */
    val reportPlayback: Boolean = false
)

/** Time to wait for the first played frame before the trailer opens outside. */
internal const val TRAILER_START_TIMEOUT_MS = 20_000L

private fun escapeHtml(text: String): String = text
    .replace("&", "&amp;")
    .replace("\"", "&quot;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")

private val YOUTUBE_SCRIPT = """
<script>
  var novaPlayed = false;
  function novaStarted() {
    if (novaPlayed) return;
    novaPlayed = true;
    try { NovaTrailer.started(); } catch (e) {}
  }
  function novaFailed() { try { NovaTrailer.failed(); } catch (e) {} }
  var novaPlayer = null;
  function novaPoll() {
    if (novaPlayed || !novaPlayer) return;
    try { if (novaPlayer.getPlayerState() === 1) novaStarted(); } catch (e) {}
    if (!novaPlayed) setTimeout(novaPoll, 500);
  }
  function onYouTubeIframeAPIReady() {
    try {
      novaPlayer = new YT.Player('trailer-frame', {
        events: {
          'onReady': function () { novaPoll(); },
          'onStateChange': function (e) { if (e.data === 1) novaStarted(); },
          'onError': function () { novaFailed(); }
        }
      });
    } catch (e) { novaFailed(); }
  }
  var tag = document.createElement('script');
  tag.src = 'https://www.youtube.com/iframe_api';
  tag.onerror = function () { novaFailed(); };
  document.head.appendChild(tag);
</script>
""".trimIndent()

/**
 * Picks the view for the in-app player. Video links use an embed frame or a
 * video element inside an HTML page. The base URL is the app ID, so YouTube
 * gets a valid Referer and shows no error 153. A plain page link loads the
 * page itself.
 */
internal fun trailerTarget(link: String, appId: String = "de.nova.player"): TrailerTarget {
    val base = "https://${appId.lowercase()}/"
    Trailers.embedLink(link)?.let { embed ->
        val youtube = embed.contains("youtube-nocookie.com/embed/")
        val src = if (youtube) {
            val origin = URLEncoder.encode(base.trimEnd('/'), "UTF-8")
            "$embed&enablejsapi=1&origin=$origin"
        } else embed
        val script = if (youtube) "\n$YOUTUBE_SCRIPT" else ""
        val html = """
            <!DOCTYPE html>
            <html><head>
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="referrer" content="strict-origin-when-cross-origin">
            <style>
              html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}
              iframe{width:100%;height:100%;border:0;background:#000}
            </style>
            </head><body>
            <iframe id="trailer-frame" src="${escapeHtml(src)}" allow="autoplay; encrypted-media; fullscreen" allowfullscreen referrerpolicy="strict-origin-when-cross-origin"></iframe>$script
            </body></html>
        """.trimIndent()
        return TrailerTarget(base, html, reportPlayback = youtube)
    }
    Trailers.directVideoLink(link)?.let { url ->
        val html = """
            <!DOCTYPE html>
            <html><head>
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
              html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}
              video{width:100%;height:100%;background:#000}
            </style>
            </head><body>
            <video src="${escapeHtml(url)}" controls autoplay playsinline onplaying="try{NovaTrailer.started()}catch(e){}" onerror="try{NovaTrailer.failed()}catch(e){}"></video>
            </body></html>
        """.trimIndent()
        return TrailerTarget("http://localhost/", html, reportPlayback = true)
    }
    return TrailerTarget(link)
}

private class TrailerSession {
    val started = AtomicBoolean(false)
    val failed = AtomicBoolean(false)
    @Volatile var disposed = false
}

/**
 * Full-screen trailer player in Nova. Back closes the player and stops playback.
 * When the trailer does not start or the player reports an error, [onFallback]
 * opens the trailer in YouTube or the browser instead.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TvTrailerPlayer(
    link: String,
    onClose: () -> Unit,
    onFallback: () -> Unit = {}
) {
    val context = LocalContext.current
    val appId = context.packageName
    val target = remember(link, appId) { trailerTarget(link, appId) }
    val closeState = rememberUpdatedState(onClose)
    val fallbackState = rememberUpdatedState(onFallback)
    val handler = remember { Handler(Looper.getMainLooper()) }
    Dialog(
        onDismissRequest = { closeState.value() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val session = remember(link) { TrailerSession() }
        fun triggerFallback() {
            if (session.disposed || !session.failed.compareAndSet(false, true)) return
            handler.post {
                if (session.disposed) return@post
                closeState.value()
                fallbackState.value()
            }
        }
        val webView = remember(context, link) {
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(Color.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        if (request?.isForMainFrame == true) triggerFallback()
                    }

                    @Suppress("DEPRECATION")
                    override fun onReceivedError(
                        view: WebView?,
                        errorCode: Int,
                        description: String?,
                        failingUrl: String?
                    ) {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) triggerFallback()
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?
                    ) {
                        if (request?.isForMainFrame == true &&
                            (errorResponse?.statusCode ?: 0) >= 400
                        ) {
                            triggerFallback()
                        }
                    }
                }
                webChromeClient = WebChromeClient()
                isFocusable = true
                isFocusableInTouchMode = true
                if (target.reportPlayback) {
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun started() {
                                session.started.set(true)
                            }

                            @JavascriptInterface
                            fun failed() {
                                triggerFallback()
                            }
                        },
                        "NovaTrailer"
                    )
                }
            }
        }
        DisposableEffect(webView) {
            if (target.html != null) {
                webView.loadDataWithBaseURL(target.url, target.html, "text/html", "utf-8", null)
            } else {
                webView.loadUrl(target.url)
            }
            onDispose {
                session.disposed = true
                webView.stopLoading()
                webView.removeJavascriptInterface("NovaTrailer")
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
        // A remote needs a focus target, so the player takes the focus at once.
        LaunchedEffect(webView) {
            withFrameNanos { }
            runCatching { webView.requestFocus() }
        }
        if (target.reportPlayback) {
            LaunchedEffect(webView) {
                delay(TRAILER_START_TIMEOUT_MS)
                if (!session.started.get()) triggerFallback()
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ComposeColor.Black)
        ) {
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize()
            )
            Text(
                text = "Zurück beendet den Trailer.",
                color = ComposeColor.White.copy(alpha = 0.7f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
            )
        }
    }
}
