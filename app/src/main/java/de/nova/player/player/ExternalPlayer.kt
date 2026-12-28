package de.nova.player.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import de.nova.player.R
import de.nova.player.core.Kind
import de.nova.player.core.Net
import de.nova.player.core.Stream
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Result of checking a stream link the way VLC would request it. */
enum class ExternalProbe {
    OK,
    NEEDS_HEADERS,
    UNAVAILABLE;

    companion object {
        fun of(statusCode: Int, contentType: String? = null): ExternalProbe = when {
            statusCode == 401 || statusCode == 403 -> NEEDS_HEADERS
            statusCode !in 200..299 -> UNAVAILABLE
            contentType?.substringBefore(';')?.trim()
                ?.equals("text/html", ignoreCase = true) == true -> UNAVAILABLE
            else -> OK
        }
    }
}

/** What another player receives: link, title, start position and headers. */
data class ExternalRequest(
    val url: String,
    val mimeType: String,
    val title: String,
    val positionMs: Int,
    val headerLines: List<String>,
    val headerPairs: List<String>
)

/** What the Android share sheet receives: the link as text and the title as subject. */
data class ShareRequest(
    val url: String,
    val mimeType: String,
    val subject: String
)

/**
 * Hands the resolved stream to another player, like "Play using" in Streamflix.
 * The link is checked without Nova's headers first, because VLC ignores them.
 */
object ExternalPlayer {
    const val VLC_USER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"
    const val SHARE_MIME_TYPE = "text/plain"
    const val HINT_HEADERS = "Der Link braucht Kopfzeilen. In VLC klappt er deshalb nicht."
    const val HINT_UNAVAILABLE =
        "Der Link hat ohne Kopfzeilen nicht funktioniert. In VLC klappt er deshalb nicht."
    const val HINT_NO_PLAYER = "Kein anderer Player gefunden."
    const val HINT_NO_SHARE = "Keine App zum Teilen gefunden."

    private val probeClient: OkHttpClient by lazy {
        Net.client.newBuilder()
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /** Movie title or series title with season and episode. */
    fun title(showTitle: String, title: String, kind: Kind, season: Int, number: Int): String {
        val show = showTitle.trim()
        val episode = title.trim()
        val base = show.ifBlank { episode }.ifBlank { "Nova" }
        if (kind == Kind.MOVIE) return base
        return if (season > 0 && number > 0) "$base • S$season E$number" else base
    }

    /** Headers Nova uses for this stream, for players that read the header extras. */
    fun headersFor(stream: Stream): Map<String, String> = buildMap {
        stream.referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
        putAll(stream.headers)
    }

    fun headerLines(headers: Map<String, String>): List<String> =
        headers.map { (name, value) -> "$name: $value" }

    fun headerPairs(headers: Map<String, String>): List<String> =
        headers.flatMap { (name, value) -> listOf(name, value) }

    /** Extras for the other player, kept pure so the contract can be tested. */
    fun request(stream: Stream, title: String, positionMs: Long): ExternalRequest {
        val headers = headersFor(stream)
        return ExternalRequest(
            url = stream.url,
            mimeType = "video/*",
            title = title,
            positionMs = positionMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            headerLines = headerLines(headers),
            headerPairs = headerPairs(headers)
        )
    }

    /** Share data for any app: only the resolved link in the text, so VLC finds it. */
    fun shareRequest(stream: Stream, title: String): ShareRequest = ShareRequest(
        url = stream.url,
        mimeType = SHARE_MIME_TYPE,
        subject = title
    )

    fun hint(result: ExternalProbe): String = when (result) {
        ExternalProbe.OK -> ""
        ExternalProbe.NEEDS_HEADERS -> HINT_HEADERS
        ExternalProbe.UNAVAILABLE -> HINT_UNAVAILABLE
    }

    fun diagnose(result: ExternalProbe): String = when (result) {
        ExternalProbe.OK -> "ok"
        ExternalProbe.NEEDS_HEADERS -> "Kopfzeilen nötig"
        ExternalProbe.UNAVAILABLE -> "ohne Kopfzeilen nicht erreichbar"
    }

    /**
     * Requests the link with VLC's user agent and without Referer, cookies or
     * Nova headers. Only the response headers are needed; the body is closed.
     */
    suspend fun probe(url: String): ExternalProbe {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return ExternalProbe.UNAVAILABLE
        }
        val request = runCatching {
            Request.Builder()
                .url(url)
                .header("User-Agent", VLC_USER_AGENT)
                .build()
        }.getOrElse { return ExternalProbe.UNAVAILABLE }
        return suspendCancellableCoroutine { cont ->
            val call = probeClient.newCall(request)
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resume(ExternalProbe.UNAVAILABLE)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = response.use { ExternalProbe.of(it.code, it.header("Content-Type")) }
                    if (cont.isActive) cont.resume(result)
                }
            })
        }
    }

    /** True when at least one app can receive the shared plain-text link. */
    fun hasShareTarget(context: Context): Boolean {
        val send = Intent(Intent.ACTION_SEND).apply { type = SHARE_MIME_TYPE }
        val pm = context.packageManager
        val targets = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    send,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(send, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrNull() ?: return false
        return targets.isNotEmpty()
    }

    /** Opens the Android share sheet with the resolved stream link. */
    fun share(context: Context, stream: Stream, title: String): Boolean {
        val share = shareRequest(stream, title)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = share.mimeType
            putExtra(Intent.EXTRA_TEXT, share.url)
            putExtra(Intent.EXTRA_SUBJECT, share.subject)
        }
        return openChooser(context, send, R.string.player_share)
    }

    /** Opens the Android chooser with the resolved stream, title and start position. */
    fun launch(context: Context, stream: Stream, title: String, positionMs: Long): Boolean {
        val play = request(stream, title, positionMs)
        val send = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(play.url), play.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra("title", play.title)
            putExtra(Intent.EXTRA_TITLE, play.title)
            putExtra("position", play.positionMs)
            putExtra("return_result", true)
            if (play.headerLines.isNotEmpty()) {
                putExtra("extra_headers", play.headerLines.toTypedArray())
                putExtra("headers", play.headerPairs.toTypedArray())
            }
        }
        return openChooser(context, send, R.string.player_play_with)
    }

    private fun openChooser(context: Context, send: Intent, title: Int): Boolean {
        val chooser = Intent.createChooser(send, context.getString(title))
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(chooser)
            true
        } catch (_: Exception) {
            false
        }
    }
}
