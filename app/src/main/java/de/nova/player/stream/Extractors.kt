package de.nova.player.stream

import android.util.Log
import de.nova.player.core.Net
import de.nova.player.core.Stream
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Turns a hoster embed link into a direct HLS or MP4 link.
 *
 * Nearly every page is plain HTML with one small obfuscation step, so the
 * decoding runs here instead of in a browser.
 */
object Extractors {

    private const val TAG = "NovaHoster"
    private val junk = listOf("@$", "^^", "~@", "%?", "*~", "!!", "#&")

    private val m3u8Regex = Regex("""https?://[^\s'"<>\\]+?\.m3u8[^'"<>\s\\]*""")
    private val mp4Regex = Regex("""https?://[^\s'"<>\\]+?\.mp4[^'"<>\s\\]*""")
    private val jsRedirectRegex = Regex(
        """(?:window\.)?location(?:\.href)?\s*=\s*['"]([^'"]+)['"]""" +
            """|location\.replace\(\s*['"]([^'"]+)['"]"""
    )

    suspend fun resolve(hoster: String, embedUrl: String, referer: String?): Stream {
        val name = hoster.lowercase()
        var (url, html) = Net.follow(embedUrl, referer)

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
            name.contains("vidmoly") -> decodeVidmoly(html)?.let { Stream(it, url) }
            name.contains("filemoon") -> filemoonStream(url)
            else -> null
        } ?: generic(html)?.let { Stream(it, if (name.contains("voe")) null else url) }

        if (stream == null) {
            throw IllegalStateException("Kein Stream gefunden.")
        }

        return stream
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

    /** Vidmoly writes the playlist straight into the player setup: `file: '...m3u8'`. */
    private fun decodeVidmoly(html: String): String? {
        val cleaned = html
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("&amp;", "&")
        return Regex("""file\s*:\s*['"]([^'"]+?\.m3u8[^'"]*)['"]""")
            .find(cleaned)?.groupValues?.get(1)
    }

    /**
     * Filemoon (Byse frontend) serves the playback data as JSON from
     * `/api/videos/<code>`. The playlist is encrypted with AES-256-GCM; the key
     * is built from two parts of `key_parts`, picked by `version`.
     */
    private suspend fun filemoonStream(embedUrl: String): Stream? {
        val http = embedUrl.toHttpUrlOrNull() ?: return null
        val code = http.pathSegments.lastOrNull { it.isNotBlank() } ?: return null
        val defaultPort = if (http.scheme == "https") 443 else 80
        val base = "${http.scheme}://${http.host}" +
            if (http.port != defaultPort) ":${http.port}" else ""

        val apiJson = try {
            Net.apiText("$base/api/videos/$code", mapOf("Referer" to embedUrl))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val source = decodeFilemoon(apiJson) ?: return null

        // The player frame is the referer and origin the CDN expects.
        var referer = embedUrl
        var headers = emptyMap<String, String>()
        val details = try {
            Net.apiText("$base/api/videos/$code/embed/details", mapOf("Referer" to embedUrl))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }
        val frame = runCatching {
            ((Json.parseToJsonElement(details) as? JsonObject)?.get("embed_frame_url") as? JsonPrimitive)?.content
        }.getOrNull()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        if (frame != null) {
            referer = frame
            Regex("""^https?://[^/]+""").find(frame)?.value?.let { headers = mapOf("Origin" to it) }
        }
        return Stream(source, referer, headers)
    }

    private fun decodeFilemoon(apiJson: String): String? {
        val root = runCatching { Json.parseToJsonElement(apiJson) as? JsonObject }.getOrNull() ?: return null
        val playback = root["playback"] as? JsonObject ?: return null
        val rawParts = (playback["key_parts"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        val version = (playback["version"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val keys = filemoonKeys(rawParts, version)

        for ((ivName, payloadName) in listOf("iv" to "payload", "iv2" to "payload2")) {
            val iv = (playback[ivName] as? JsonPrimitive)?.content?.let(::base64Url) ?: continue
            val payload = (playback[payloadName] as? JsonPrimitive)?.content?.let(::base64Url) ?: continue
            for (key in keys) {
                val plain = try {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(
                        Cipher.DECRYPT_MODE,
                        SecretKeySpec(key, "AES"),
                        GCMParameterSpec(128, iv)
                    )
                    String(cipher.doFinal(payload), Charsets.UTF_8)
                } catch (_: Exception) {
                    continue
                }
                bestFilemoonSource(plain)?.let { return it }
            }
        }
        return null
    }

    private fun filemoonKeys(rawParts: List<String>, version: Int): List<ByteArray> {
        val parts = rawParts.mapNotNull(::base64Url)
        val keys = ArrayList<ByteArray>()
        fun add(a: ByteArray?, b: ByteArray?) {
            if (a == null || b == null || a.size + b.size != 32) return
            val key = a + b
            if (keys.none { it.contentEquals(key) }) keys.add(key)
        }
        if (version in 1..parts.size) add(parts[version - 1], parts[parts.size - version])
        if (parts.size >= 2) add(parts[0], parts[1])
        val halves = parts.filter { it.size == 16 }
        if (halves.size >= 2) {
            add(halves[0], halves[1])
            add(halves[1], halves[0])
        }
        return keys
    }

    private fun bestFilemoonSource(plain: String): String? {
        val root = runCatching { Json.parseToJsonElement(plain) as? JsonObject }.getOrNull() ?: return null
        val sources = (root["sources"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        return sources.mapNotNull { obj ->
            val url = (obj["url"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val height = (obj["height"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
            url to height
        }.maxByOrNull { it.second }?.first
    }

    private fun base64Url(s: String): ByteArray? = try {
        val clean = s.trim().replace('-', '+').replace('_', '/')
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        Base64.getDecoder().decode(padded)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Filemoon and friends pack their player code with a small unpacker. */
    private fun generic(rawHtml: String): String? {
        var html = rawHtml
        unpackIfPacked(html)?.let { html = it }

        val cleaned = html
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("&amp;", "&")

        m3u8Regex.find(cleaned)?.let { return it.value }
        Regex("""["'](?:hls|file|source|src)["']\s*:\s*["']([^"']+\.m3u8[^"']*)["']""")
            .find(cleaned)?.let { return it.groupValues[1] }
        mp4Regex.find(cleaned)?.let { return it.value }
        return null
    }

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
