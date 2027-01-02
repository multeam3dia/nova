package de.nova.player.stream

import android.util.Log
import de.nova.player.core.Net
import de.nova.player.core.Stream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Turns a hoster embed link into a direct HLS or MP4 link.
 *
 * Nearly every page is plain HTML with one small obfuscation step, so the
 * decoding runs here instead of in a browser.
 */
object Extractors {

    private const val TAG = "NovaHoster"
    private val junk = listOf("@$", "^^", "~@", "%?", "*~", "!!", "#&")

    private val m3u8Regex = Regex("""(?:https?:)?//[^\s'"<>\\]+?\.m3u8[^'"<>\s\\]*""")
    private val mp4Regex = Regex("""(?:https?:)?//[^\s'"<>\\]+?\.mp4[^'"<>\s\\]*""")
    // Some CDNs bind the stream token to the Accept-Language header of the page request.
    private val STREAM_HEADERS = mapOf("Accept-Language" to Net.ACCEPT_LANGUAGE)
    private val jsRedirectRegex = Regex(
        """(?:window\.)?location(?:\.href)?\s*=\s*['"]([^'"]+)['"]""" +
            """|location\.replace\(\s*['"]([^'"]+)['"]"""
    )

    suspend fun resolve(hoster: String, embedUrl: String, referer: String?): Stream =
        resolve(
            hoster,
            embedUrl,
            referer,
            follow = { url, ref -> Net.follow(url, ref) },
            redirect = { url, ref, timeout -> Net.redirect(url, ref, timeout) }
        )

    suspend fun resolve(
        hoster: String,
        embedUrl: String,
        referer: String?,
        follow: suspend (String, String?) -> Pair<String, String>,
        redirect: suspend (String, String?, Long) -> Pair<Int, String?>
    ): Stream =
        withContext(Dispatchers.Default) {
            val name = hoster.lowercase()
            if (name.contains("vidmoly")) {
                vidmolyStream(embedUrl, referer, redirect)?.let { return@withContext it }
                throw IllegalStateException("Kein Stream gefunden.")
            }
            var (url, html) = follow(embedUrl, referer)

            // Some hosters answer with a tiny page that only bounces to their real
            // embed domain. Follow those hops before reading the player code.
            var hops = 0
            while (hops < 4) {
                val next = jsRedirect(html) ?: break
                val abs = Net.absolute(url, next) ?: break
                Log.d(TAG, "$name hop -> $abs")
                url = abs
                html = Net.text(url, url)
                hops++
            }

            val stream = when {
                name.contains("voe") -> decodeVoe(html)?.let { Stream(it, null) }
                name.contains("filemoon") || name.contains("byse") -> Byse.resolve(url, referer)
                Doodstream.matches(name, url) -> Doodstream.resolve(url, html)
                else -> null
            } ?: generic(html)?.let {
                Stream(it, if (name.contains("voe")) null else url, STREAM_HEADERS)
            }

            stream ?: throw IllegalStateException("Kein Stream gefunden.")
        }

    private fun jsRedirect(html: String): String? {
        if (html.length > 6000) return null
        val m = jsRedirectRegex.find(html) ?: return null
        return (m.groupValues[1].ifBlank { m.groupValues[2] }).takeIf { it.isNotBlank() }
    }

    /** VOE hides the playlist in a ROT13 + base64 chain inside a JSON block. */
    private fun decodeVoe(html: String): String? {
        val blocks = Regex(
            """<script[^>]*type=["']application/json["'][^>]*>(.*?)</script>""",
            RegexOption.DOT_MATCHES_ALL
        ).findAll(html).map { it.groupValues[1] }.toList()

        for (block in blocks) {
            val trimmed = block.trim()
            if (!trimmed.startsWith("[") && !trimmed.startsWith("\"")) continue
            val values = runCatching {
                when (val parsed = Json.parseToJsonElement(trimmed)) {
                    is JsonArray -> parsed.mapNotNull { (it as? JsonPrimitive)?.content }
                    is JsonPrimitive -> listOf(parsed.content)
                    else -> emptyList()
                }
            }.getOrDefault(emptyList())

            for (value in values) {
                val json = runCatching { voeDecode(value) }.getOrNull() ?: continue
                val source = runCatching {
                    (json["source"] as? JsonPrimitive)?.content
                }.getOrNull()
                if (!source.isNullOrBlank()) return source
            }
        }

        Regex("""var\s+a168c\s*=\s*'([^']+)'""").find(html)?.let { m ->
            val json = runCatching { voeDecode(m.groupValues[1]) }.getOrNull()
            val source = runCatching { (json?.get("source") as? JsonPrimitive)?.content }.getOrNull()
            if (!source.isNullOrBlank()) return source
        }

        Regex("""['"]hls['"]\s*:\s*['"]([^'"]+)['"]""").find(html)?.let {
            return it.groupValues[1].replace("\\/", "/")
        }
        return null
    }

    private fun voeDecode(encoded: String): JsonObject {
        val step1 = rot13(encoded)
        var step2 = step1
        for (j in junk) step2 = step2.replace(j, "_")
        step2 = step2.replace("_", "")
        val decoder = java.util.Base64.getDecoder()
        val step3 = String(decoder.decode(step2))
        val step4 = step3.map { (it.code - 3).toChar() }.joinToString("")
        val step5 = String(decoder.decode(step4.reversed()))
        return Json.parseToJsonElement(step5) as JsonObject
    }

    private fun rot13(s: String): String = s.map { c ->
        when {
            c in 'a'..'z' -> 'a' + ((c - 'a' + 13) % 26)
            c in 'A'..'Z' -> 'A' + ((c - 'A' + 13) % 26)
            else -> c
        }
    }.joinToString("")

    /**
     * Vidmoly redirects through a Cloudflare host with IPv6 records. Ask for the
     * redirect once, then load the embed directly on vidmoly.biz with a short
     * timeout, so a stuck route cannot block the whole hoster attempt.
     */
    private suspend fun vidmolyStream(
        embedUrl: String,
        referer: String?,
        redirect: suspend (String, String?, Long) -> Pair<Int, String?>
    ): Stream? {
        val timeout = 10L
        val firstRedirect = try {
            redirect(embedUrl, referer, timeout)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "vidmoly redirect failed: ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            null
        }
        val target = firstRedirect?.second?.let { Net.absolute(embedUrl, it) }
        val code = target?.let {
            Regex("""embed-([A-Za-z0-9]+)\.html""").find(it)?.groupValues?.get(1)
        }
        val candidates = LinkedHashSet<String>()
        if (code != null) candidates.add("https://vidmoly.biz/embed-$code.html")
        if (target != null && target !in candidates) candidates.add(target)
        if (candidates.isEmpty() && firstRedirect != null && firstRedirect.first in 200..299) {
            candidates.add(embedUrl)
        }
        if (candidates.isEmpty()) {
            Log.d(TAG, "vidmoly no redirect target (status=${firstRedirect?.first})")
            return null
        }
        for (candidate in candidates) {
            val page = try {
                Net.text(candidate, embedUrl, timeout)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "vidmoly page failed: ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
                continue
            }
            val source = decodeVidmoly(page) ?: generic(page) ?: continue
            return Stream(source, candidate)
        }
        return null
    }

    /** Vidmoly writes the playlist straight into the player setup: `file: '...m3u8'`. */
    private fun decodeVidmoly(html: String): String? {
        val cleaned = html
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("&amp;", "&")
        return Regex("""file\s*:\s*['"]([^'"]+?\.m3u8[^'"]*)['"]""")
            .find(cleaned)?.groupValues?.get(1)
    }

    /** Filemoon and friends pack their player code with a small unpacker. */
    private fun generic(rawHtml: String): String? {
        var html = rawHtml
        unpackIfPacked(html)?.let { html = it }

        val cleaned = html
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("&amp;", "&")

        m3u8Regex.find(cleaned)?.let { return mediaUrl(it.value) }
        Regex("""["'](?:hls|file|source|src)["']\s*:\s*["']([^"']+\.m3u8[^"']*)["']""")
            .find(cleaned)?.let { return mediaUrl(it.groupValues[1]) }
        mp4Regex.find(cleaned)?.let { return mediaUrl(it.value) }
        return null
    }

    /** Adds HTTPS to protocol-relative media links, as some players write them. */
    private fun mediaUrl(url: String): String = if (url.startsWith("//")) "https:$url" else url

    private fun unpackIfPacked(html: String): String? {
        val m = Regex(
            """eval\(function\(p,a,c,k,e,[dr]\)\{.*?\}\s*\(\s*'(.*?)',\s*(\d+),\s*(\d+),\s*'(.*?)'\.split\('\|'\)""",
            RegexOption.DOT_MATCHES_ALL
        ).find(html) ?: return null

        val payload = m.groupValues[1]
        val base = m.groupValues[2].toIntOrNull() ?: return null
        val words = m.groupValues[4].split("|")

        var out = payload
        for (i in words.indices.reversed()) {
            if (words[i].isEmpty()) continue
            val token = Regex.escape(encode(i, base))
            out = Regex("""\b$token\b""").replace(out, Regex.escapeReplacement(words[i]))
        }
        return out
    }

    private fun encode(index: Int, base: Int): String {
        val digits = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        var n = index
        val sb = StringBuilder()
        do {
            sb.append(digits[n % base])
            n /= base
        } while (n > 0)
        return sb.reverse().toString()
    }
}
