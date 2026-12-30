package de.nova.player.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.WebChromeClient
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

/** What the TV trailer player shows: an embed page, video HTML or the page itself. */
internal data class TrailerTarget(val url: String, val html: String? = null)

/**
 * Picks the view for the in-app TV player. Video links use a player without
 * the YouTube page around it. A plain page link loads the page itself.
 */
internal fun trailerTarget(link: String): TrailerTarget {
    Trailers.embedLink(link)?.let { return TrailerTarget(it) }
    Trailers.directVideoLink(link)?.let { url ->
        val safe = url
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
        val html = """
            <!DOCTYPE html>
            <html><head>
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
              html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}
              video{width:100%;height:100%;background:#000}
            </style>
            </head><body>
            <video src="$safe" controls autoplay playsinline></video>
            </body></html>
        """.trimIndent()
        return TrailerTarget("http://localhost/", html)
    }
    return TrailerTarget(link)
}

/**
 * Full-screen trailer player on TV. Back closes the player and stops playback.
 * On a phone the trailer still opens in YouTube or the browser.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TvTrailerPlayer(link: String, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val target = remember(link) { trailerTarget(link) }
        val context = LocalContext.current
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
                webViewClient = WebViewClient()
                webChromeClient = WebChromeClient()
                isFocusable = true
                isFocusableInTouchMode = true
            }
        }
        DisposableEffect(webView) {
            if (target.html != null) {
                webView.loadDataWithBaseURL(target.url, target.html, "text/html", "utf-8", null)
            } else {
                webView.loadUrl(target.url)
            }
            onDispose {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
        // A remote needs a focus target, so the player takes the focus at once.
        LaunchedEffect(webView) {
            withFrameNanos { }
            runCatching { webView.requestFocus() }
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
