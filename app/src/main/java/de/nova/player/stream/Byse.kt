package de.nova.player.stream

import de.nova.player.core.Net
import de.nova.player.core.Stream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Resolves Filemoon and Byse embeds.
 *
 * The player first opens the embed frame and asks the Byse API for access:
 * a short-lived challenge is signed with a fresh EC key (attestation), and,
 * when the video requires it, a proof of work is solved. The playback data
 * comes back AES-256-GCM encrypted.
 */
object Byse {

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val accept = "application/json, text/plain, */*"

    suspend fun resolve(embedUrl: String): Stream? =
        try {
            embedFlow(embedUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    private suspend fun embedFlow(link: String): Stream? {
        val http = link.toHttpUrlOrNull() ?: return null
        val segments = http.pathSegments
        if (segments.size < 2) return null
        val type = segments[segments.size - 2]
        val code = segments.last()
        if (type != "e" && type != "d") return null
        val domain = origin(link) ?: return null
        val prefix = if (type == "e") "embed/" else ""
        val initialHeaders = mapOf(
            "Referer" to link,
            "Origin" to domain,
            "Accept" to accept,
            "User-Agent" to UA
        )

        val details = Net.apiText("$domain/api/videos/$code/${prefix}details", initialHeaders)
        val frame = jsonString(details, "embed_frame_url")?.takeIf { it.startsWith("http") }
            ?: return null
        val playbackDomain = origin(frame) ?: return null
        val settings = Net.apiText("$domain/api/videos/$code/${prefix}settings", initialHeaders)
        val captchaRequired = jsonBool(settings, "captcha_required")

        val accessHeaders = mapOf(
            "Referer" to frame,
            "Origin" to playbackDomain,
            "Accept" to accept,
            "User-Agent" to UA
        )
        val challenge = Net.apiPostJson(
            "$playbackDomain/api/videos/access/challenge",
            "",
            accessHeaders
        )
        val challengeId = jsonString(challenge, "challenge_id") ?: return null
        val nonce = jsonString(challenge, "nonce") ?: return null

        var viewerId = randomId()
        var deviceId = randomId()
        val attestation = attestation(nonce)
        val attestBody = buildJsonObject {
            put("viewer_id", viewerId)
            put("device_id", deviceId)
            put("challenge_id", challengeId)
            put("nonce", nonce)
            put("signature", attestation.signature)
            put("public_key", attestation.publicKey)
            put(
                "client",
                buildJsonObject {
                    put("user_agent", UA)
                    put("architecture", "x86")
                    put("bitness", "64")
                    put("platform", "Windows")
                    put("platform_version", "10.0.0")
                    put("pixel_ratio", 1.0)
                    put("screen_width", 1920)
                    put("screen_height", 1080)
                    put("languages", buildJsonArray { add("en-US") })
                }
            )
            put(
                "storage",
                buildJsonObject {
                    put("cookie", viewerId)
                    put("local_storage", viewerId)
                    put("indexed_db", "$viewerId:$deviceId")
                    put("cache_storage", "$viewerId:$deviceId")
                }
            )
            put("attributes", buildJsonObject { put("entropy", "high") })
        }.toString()
        val attestJson = Net.apiPostJson(
            "$playbackDomain/api/videos/access/attest",
            attestBody,
            mapOf(
                "Referer" to frame,
                "Origin" to playbackDomain,
                "Content-Type" to "application/json",
                "User-Agent" to UA
            )
        )
        val token = jsonString(attestJson, "token") ?: return null
        viewerId = jsonString(attestJson, "viewer_id") ?: viewerId
        deviceId = jsonString(attestJson, "device_id") ?: deviceId
        val confidence = jsonNumber(attestJson, "confidence") ?: return null
        val fingerprint = buildJsonObject {
            put("token", token)
            put("viewer_id", viewerId)
            put("device_id", deviceId)
            put("confidence", JsonPrimitive(confidence))
        }

        val playbackHeaders = mutableMapOf(
            "Referer" to frame,
            "Origin" to playbackDomain,
            "X-Embed-Parent" to link,
            "Content-Type" to "application/json",
            "Accept" to accept,
            "User-Agent" to UA
        )
        if (captchaRequired) {
            val capHeaders = playbackHeaders.toMap()
            val captcha = Net.apiPostJson(
                "$playbackDomain/api/videos/$code/embed/captcha",
                buildJsonObject { put("fingerprint", fingerprint) }.toString(),
                capHeaders
            )
            val powNonce = jsonString(captcha, "pow_nonce") ?: return null
            val powToken = jsonString(captcha, "pow_token") ?: return null
            val difficulty = jsonInt(captcha, "pow_difficulty") ?: 16
            val solution = withContext(Dispatchers.Default) { solvePow(powNonce, difficulty) }
            val verify = Net.apiPostJson(
                "$playbackDomain/api/videos/$code/embed/captcha/verify",
                buildJsonObject {
                    put("pow_token", powToken)
                    put("solution", solution)
                    put("fingerprint", fingerprint)
                }.toString(),
                capHeaders
            )
            val captchaToken = jsonString(verify, "token") ?: return null
            playbackHeaders["X-Captcha-Token"] = captchaToken
        }

        val playbackJson = Net.apiPostJson(
            "$playbackDomain/api/videos/$code/embed/playback",
            buildJsonObject { put("fingerprint", fingerprint) }.toString(),
            playbackHeaders
        )
        val source = decodePlayback(playbackJson) ?: return null
        // The CDN binds the signed playlist to the User-Agent of the API call.
        return Stream(
            source,
            frame,
            mapOf("Origin" to playbackDomain, "User-Agent" to UA)
        )
    }

    private fun origin(url: String): String? {
        val http = url.toHttpUrlOrNull() ?: return null
        val defaultPort = if (http.scheme == "https") 443 else 80
        return "${http.scheme}://${http.host}" +
            if (http.port != defaultPort) ":${http.port}" else ""
    }

    private fun randomId(): String = UUID.randomUUID().toString().replace("-", "")

    private class Attestation(val signature: String, val publicKey: JsonObject)

    private fun attestation(nonce: String): Attestation {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val publicKey = pair.public as ECPublicKey
        val x = base64Url(stripLeadingZero(publicKey.w.affineX.toByteArray()))
        val y = base64Url(stripLeadingZero(publicKey.w.affineY.toByteArray()))
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(pair.private)
        signer.update(nonce.toByteArray(Charsets.UTF_8))
        val raw = derToRaw(signer.sign())
        val jwk = buildJsonObject {
            put("crv", "P-256")
            put("ext", true)
            put("key_ops", buildJsonArray { add("verify") })
            put("kty", "EC")
            put("x", x)
            put("y", y)
        }
        return Attestation(base64Url(raw), jwk)
    }

    private fun derToRaw(der: ByteArray): ByteArray {
        var offset = 2
        val rLength = der[offset + 1].toInt() and 0xFF
        val r = stripLeadingZero(der.copyOfRange(offset + 2, offset + 2 + rLength))
        offset += 2 + rLength
        val sLength = der[offset + 1].toInt() and 0xFF
        val s = stripLeadingZero(der.copyOfRange(offset + 2, offset + 2 + sLength))
        val raw = ByteArray(64)
        System.arraycopy(r, 0, raw, 32 - r.size, r.size)
        System.arraycopy(s, 0, raw, 64 - s.size, s.size)
        return raw
    }

    private fun stripLeadingZero(bytes: ByteArray): ByteArray =
        if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes

    private fun decodePlayback(apiJson: String): String? {
        val root = parseObj(apiJson) ?: return null
        val playback = root["playback"] as? JsonObject ?: return null
        val rawParts = (playback["key_parts"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        val version = (playback["version"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val keys = playbackKeys(rawParts, version)

        val iv = (playback["iv"] as? JsonPrimitive)?.content?.let(::base64Url) ?: return null
        val payload = (playback["payload"] as? JsonPrimitive)?.content?.let(::base64Url) ?: return null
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
            bestSource(plain)?.let { return it }
        }
        return null
    }

    private fun playbackKeys(rawParts: List<String>, version: Int): List<ByteArray> {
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

    private fun bestSource(plain: String): String? {
        val root = parseObj(plain) ?: return null
        val sources = (root["sources"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        return sources.mapNotNull { obj ->
            val url = (obj["url"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val height = (obj["height"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
            url to height
        }.maxByOrNull { it.second }?.first
    }

    private fun parseObj(text: String): JsonObject? =
        runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

    private fun jsonString(text: String, name: String): String? =
        (parseObj(text)?.get(name) as? JsonPrimitive)?.content

    private fun jsonBool(text: String, name: String): Boolean =
        (parseObj(text)?.get(name) as? JsonPrimitive)?.content == "true"

    private fun jsonInt(text: String, name: String): Int? =
        (parseObj(text)?.get(name) as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt()

    private fun jsonNumber(text: String, name: String): Double? =
        (parseObj(text)?.get(name) as? JsonPrimitive)?.content?.toDoubleOrNull()

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun base64Url(s: String): ByteArray? = try {
        val clean = s.trim().replace('-', '+').replace('_', '/')
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        Base64.getDecoder().decode(padded)
    } catch (_: IllegalArgumentException) {
        null
    }

    // Proof of work: find a counter whose hash has enough leading zero bits.
    private const val POW_SIZE = 512
    private const val POW_MASK = POW_SIZE - 1
    private const val POW_DIFFUSE_ROUNDS = 2
    private const val POW_XOR = -1640531535
    private const val POW_MUL = -2048144777

    private fun rotl(value: Int, bits: Int): Int = (value shl bits) or (value ushr (32 - bits))

    private fun mix(words: IntArray) {
        words[0] = words[0] + words[1]
        words[3] = rotl(words[3] xor words[0], 16)
        words[2] = words[2] + words[3]
        words[1] = rotl(words[1] xor words[2], 12)
        words[0] = words[0] + words[1]
        words[3] = rotl(words[3] xor words[0], 8)
        words[2] = words[2] + words[3]
        words[1] = rotl(words[1] xor words[2], 7)
    }

    private fun powHash(input: ByteArray): IntArray {
        val state = intArrayOf(1779033703, -1150833019, 1013904242, -1521486534)
        for (value in input) {
            state[0] = state[0] + (value.toInt() and 0xFF)
            state[0] = rotl(state[0], 7)
            mix(state)
        }
        repeat(8) { mix(state) }
        val buffer = IntArray(POW_SIZE)
        for (i in 0 until POW_SIZE) {
            mix(state)
            buffer[i] = state[0] xor state[2]
        }
        repeat(POW_DIFFUSE_ROUNDS) {
            for (s in 0 until POW_SIZE) {
                val a = buffer[s] and POW_MASK
                var c = buffer[s] + buffer[a]
                c = rotl(c, 13)
                c = c xor (buffer[(s + 1) and POW_MASK] * POW_XOR)
                buffer[s] = c
                state[0] = state[0] xor c
                mix(state)
            }
        }
        val out = IntArray(8)
        val chunk = POW_SIZE / 8
        for (i in 0 until 8) {
            mix(state)
            var s = state[0]
            val start = i * chunk
            for (c in 0 until chunk) {
                val d = buffer[start + c]
                s = s + d
                s = rotl(s, 5)
                s = s xor (d * POW_MUL)
            }
            out[i] = s xor state[2]
        }
        return out
    }

    private fun leadingZeroBits(words: IntArray): Int {
        var count = 0
        for (word in words) {
            if (word == 0) {
                count += 32
                continue
            }
            return count + Integer.numberOfLeadingZeros(word)
        }
        return count
    }

    private const val MAX_POW_DIFFICULTY = 20

    internal suspend fun solvePow(nonce: String, difficulty: Int): String {
        if (difficulty <= 0) return "0"
        if (difficulty > MAX_POW_DIFFICULTY) {
            throw IllegalStateException("Die Prüfung ist zu schwer.")
        }
        val prefix = "$nonce:"
        var candidate = 0
        while (true) {
            if (candidate and 0x3FF == 0) coroutineContext.ensureActive()
            val input = (prefix + candidate).toByteArray(Charsets.ISO_8859_1)
            if (leadingZeroBits(powHash(input)) >= difficulty) return candidate.toString()
            candidate++
        }
    }
}
