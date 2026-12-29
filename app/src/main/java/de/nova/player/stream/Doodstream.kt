package de.nova.player.stream

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.core.Stream
import de.nova.player.data.Diagnose
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Resolves DoodStream embeds with the pass_md5 flow (as Streamflix does):
 * read the /pass_md5 path and token from the embed page, fetch the CDN prefix
 * and build the final link with a random hash, token and expiry time.
 */
object Doodstream {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private const val PLAYBACK_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 " +
            "Mobile/15E148 Safari/604.1"

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    private val md5PathPattern = Regex("""/pass_md5/[^'"\s<]+""")
    private val tokenPattern = Regex("""[?&]token=([A-Za-z0-9_-]+)""")
    private val hosts = listOf(
        "dood", "my3cloud.", "dsvplay.", "myvidplay.", "playmogo.",
        "do7go.", "d000d.", "vide0.net"
    )

    fun matches(name: String, url: String): Boolean {
        if (name.contains("dood")) return true
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return hosts.any { host.contains(it) }
    }

    suspend fun resolve(finalUrl: String, html: String): Stream? {
        val md5Path = md5PathPattern.find(html)?.value
        if (md5Path == null) {
            Diagnose.log("Doodstream", "pass_md5 fehlt (Turnstile-Seite?)")
            return null
        }
        val base = origin(finalUrl)
        if (base == null) {
            Diagnose.log("Doodstream", "Adresse ist ungültig")
            return null
        }
        val md5Url = base + md5Path
        val token = tokenPattern.find(html)?.groupValues?.getOrNull(1)
            ?: md5Url.substringAfterLast("/")

        val prefix = try {
            Net.apiText(
                md5Url,
                mapOf(
                    "User-Agent" to DESKTOP_UA,
                    "Accept" to "*/*",
                    "Range" to "bytes=0-",
                    "Referer" to finalUrl
                )
            ).trim()
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            val detail = if (e is HttpError) "HTTP ${e.code}" else e.javaClass.simpleName
            Diagnose.log("Doodstream", "pass_md5 fehlgeschlagen: $detail")
            return null
        }
        if (prefix.isBlank()) {
            Diagnose.log("Doodstream", "pass_md5 lieferte keine Adresse")
            return null
        }

        val hash = buildString {
            repeat(10) { append(ALPHABET.random()) }
        }
        val url = prefix + hash + "?token=$token&expiry=${System.currentTimeMillis()}"

        val headers = linkedMapOf(
            "Referer" to finalUrl,
            "Origin" to base,
            "User-Agent" to PLAYBACK_UA,
            "Accept" to "*/*"
        )
        Net.cookieHeader(finalUrl)
            .takeIf { it.isNotBlank() }
            ?.let { headers["Cookie"] = it }
        Diagnose.log("Doodstream", "Stream gefunden")
        return Stream(url, finalUrl, headers)
    }

    private fun origin(url: String): String? {
        val http = url.toHttpUrlOrNull() ?: return null
        val defaultPort = if (http.scheme == "https") 443 else 80
        return "${http.scheme}://${http.host}" +
            if (http.port != defaultPort) ":${http.port}" else ""
    }
}
