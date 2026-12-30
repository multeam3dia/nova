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

/** What the TV trailer player shows: HTML in a base page or a plain page link. */
internal data class TrailerTarget(val url: String, val html: String? = null)

private fun escapeHtml(text: String): String = text
    .replace("&", "&amp;")
    .replace("\"", "&quot;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")

/**
 * Picks the view for the in-app player. Video links use an embed frame or a
 * video element inside an HTML page. The base URL is the app ID, so YouTube
 * gets a valid Referer and shows no error 153. A plain page link loads the
 * page itself.
 */
internal fun trailerTarget(link: String, appId: String = "de.nova.player"): TrailerTarget {
    val base = "https://${appId.lowercase()}/"
    Trailers.embedLink(link)?.let { embed ->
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
            <iframe src="${escapeHtml(embed)}" allow="autoplay; encrypted-media; fullscreen" allowfullscreen referrerpolicy="strict-origin-when-cross-origin"></iframe>
            </body></html>
        """.trimIndent()
        return TrailerTarget(base, html)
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
            <video src="${escapeHtml(url)}" controls autoplay playsinline></video>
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
        val context = LocalContext.current
        val appId = context.packageName
        val target = remember(link, appId) { trailerTarget(link, appId) }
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
