package de.nova.player.stream

import de.nova.player.core.HttpError
import de.nova.player.core.Net
import de.nova.player.core.Stream
import de.nova.player.data.Diagnose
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

    suspend fun resolve(embedUrl: String, pageUrl: String? = null): Stream? =
        try {
            embedFlow(embedUrl, pageUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diagnose.log("Byse", "Abbruch: ${errorText(e)}")
            null
        }

    private suspend fun embedFlow(link: String, pageUrl: String?): Stream? {
        val http = link.toHttpUrlOrNull() ?: return fail("Start", "Adresse ist ungültig")
        val segments = http.pathSegments
        if (segments.size < 2) return fail("Start", "Pfad enthält keinen Video-Code")
        val type = segments[segments.size - 2]
        val code = segments.last()
        if (type != "e" && type != "d") {
            return fail("Start", "Pfadtyp \"$type\" wird nicht unterstützt")
        }
        val domain = origin(link) ?: return fail("Start", "Host fehlt")
        val prefix = if (type == "e") "embed/" else ""
        val pageHost = pageUrl?.toHttpUrlOrNull()?.host
        Diagnose.log(
            "Byse",
            "Start: Host=${http.host}, Typ=$type, Seite=${pageHost ?: "unbekannt"}"
        )
        val embedExtra = embedHeaders(link, pageUrl)
        val initialHeaders = linkedMapOf(
            "Referer" to link,
            "Origin" to domain,
            "Accept" to accept,
            "User-Agent" to UA
        ).apply { putAll(embedExtra) }

        val details = getText(
            "Details",
            "$domain/api/videos/$code/${prefix}details",
            initialHeaders
        ) ?: return null
        if (parseObj(details) == null) return fail("Details", "Antwort ist kein JSON-Objekt")
        val frame = jsonString(details, "embed_frame_url")?.takeIf { it.startsWith("http") }
            ?: return fail("Details", "Antwort enthält keine gültige Rahmen-Adresse")
        val playbackDomain = origin(frame) ?: return fail("Details", "Rahmen-Adresse ist ungültig")
        Diagnose.log(
            "Byse",
            "Details: ok, Rahmen=${frame.toHttpUrlOrNull()?.host ?: playbackDomain}"
        )

        val settings = getText(
            "Einstellungen",
            "$domain/api/videos/$code/${prefix}settings",
            initialHeaders
        ) ?: return null
        if (parseObj(settings) == null) return fail("Einstellungen", "Antwort ist kein JSON-Objekt")
        val captchaRequired = jsonBool(settings, "captcha_required")
        Diagnose.log(
            "Byse",
            "Einstellungen: ok, Captcha=${if (captchaRequired) "ja" else "nein"}"
        )

        val accessHeaders = mapOf(
            "Referer" to frame,
            "Origin" to playbackDomain,
            "Accept" to accept,
            "User-Agent" to UA
        )
        val challenge = postJson(
            "Challenge",
            "$playbackDomain/api/videos/access/challenge",
            "",
            accessHeaders
        ) ?: return null
        if (parseObj(challenge) == null) return fail("Challenge", "Antwort ist kein JSON-Objekt")
        val challengeId = jsonString(challenge, "challenge_id")
            ?: return fail("Challenge", "Antwort enthält keine Challenge-ID")
        val nonce = jsonString(challenge, "nonce")
            ?: return fail("Challenge", "Antwort enthält keinen Nonce")
        Diagnose.log("Byse", "Challenge: ok")

        var viewerId = randomId()
        var deviceId = randomId()
        val attestation = try {
            attestation(nonce)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail("Attest", errorText(e))
        }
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
        val attestJson = postJson(
            "Attest",
            "$playbackDomain/api/videos/access/attest",
            attestBody,
            mapOf(
                "Referer" to frame,
                "Origin" to playbackDomain,
                "Content-Type" to "application/json",
                "User-Agent" to UA
            )
        ) ?: return null
        if (parseObj(attestJson) == null) return fail("Attest", "Antwort ist kein JSON-Objekt")
        val token = jsonString(attestJson, "token")
            ?: return fail("Attest", "Antwort enthält kein Token")
        viewerId = jsonString(attestJson, "viewer_id") ?: viewerId
        deviceId = jsonString(attestJson, "device_id") ?: deviceId
        val confidence = jsonNumber(attestJson, "confidence")
            ?: return fail("Attest", "Antwort enthält keine Vertrauensangabe")
        Diagnose.log("Byse", "Attest: ok")
        val fingerprint = buildJsonObject {
            put("token", token)
            put("viewer_id", viewerId)
            put("device_id", deviceId)
            put("confidence", JsonPrimitive(confidence))
        }
        val fingerprintBody = buildJsonObject { put("fingerprint", fingerprint) }.toString()

        val playbackHeaders = mutableMapOf(
            "Referer" to frame,
            "Origin" to playbackDomain,
            "Content-Type" to "application/json",
            "Accept" to accept,
            "User-Agent" to UA,
            "Cookie" to "byse_viewer_id=$viewerId; byse_device_id=$deviceId"
        ).apply { putAll(embedExtra) }
        if (captchaRequired) {
            val capHeaders = playbackHeaders.toMap()
            val captcha = postJson(
                "Captcha",
                "$playbackDomain/api/videos/$code/embed/captcha",
                fingerprintBody,
                capHeaders
            ) ?: return null
            if (parseObj(captcha) == null) return fail("Captcha", "Antwort ist kein JSON-Objekt")
            val powNonce = jsonString(captcha, "pow_nonce")
                ?: return fail("Captcha", "Antwort enthält keinen PoW-Nonce")
            val powToken = jsonString(captcha, "pow_token")
                ?: return fail("Captcha", "Antwort enthält kein PoW-Token")
            val difficulty = jsonInt(captcha, "pow_difficulty") ?: 16
            Diagnose.log("Byse", "Captcha: ok, PoW-Schwierigkeit=$difficulty")
            val startedNs = System.nanoTime()
            val solution = try {
                withContext(Dispatchers.Default) { solvePow(powNonce, difficulty) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return fail("PoW", errorText(e))
            }
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
            Diagnose.log("Byse", "PoW: ok, Schwierigkeit=$difficulty, Dauer=$elapsedMs ms")
            val verify = postJson(
                "Verify",
                "$playbackDomain/api/videos/$code/embed/captcha/verify",
                buildJsonObject {
                    put("pow_token", powToken)
                    put("solution", solution)
                    put("fingerprint", fingerprint)
                }.toString(),
                capHeaders
            ) ?: return null
            if (parseObj(verify) == null) return fail("Verify", "Antwort ist kein JSON-Objekt")
            val verifyStatus = jsonString(verify, "status")
            val captchaToken = jsonString(verify, "token")
            if (verifyStatus != "ok" || captchaToken.isNullOrBlank()) {
                val reason = if (verifyStatus != "ok") {
                    "Status=${verifyStatus ?: "unbekannt"}"
                } else {
                    "Antwort unvollständig"
                }
                return fail("Verify", reason)
            }
            Diagnose.log("Byse", "Verify: ok")
            playbackHeaders["X-Captcha-Token"] = captchaToken
        }

        val playbackJson = postJson(
            "Playback",
            "$playbackDomain/api/videos/$code/embed/playback",
            fingerprintBody,
            playbackHeaders
        ) ?: return null
        Diagnose.log("Byse", "Playback: ok")
        val source = decodePlayback(playbackJson) ?: return null
        Diagnose.log("Byse", "Entschlüsselung: ok")
        val sourceHost = source.toHttpUrlOrNull()?.host ?: "unbekannt"
        Diagnose.log("Byse", "Ergebnis: Stream gefunden, Quelle=$sourceHost")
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

    private fun fail(step: String, reason: String): Stream? {
        Diagnose.log("Byse", "$step: fehlgeschlagen: $reason")
        return null
    }

    private fun errorText(error: Throwable): String = when {
        error is HttpError -> "HTTP ${error.code}"
        error.message.isNullOrBlank() -> error.javaClass.simpleName
        else -> "${error.javaClass.simpleName}: ${error.message}"
    }

    private suspend fun getText(
        step: String,
        url: String,
        headers: Map<String, String>
    ): String? = try {
        Net.apiText(url, headers)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diagnose.log("Byse", "$step: fehlgeschlagen: ${errorText(e)}")
        null
    }

    private suspend fun postJson(
        step: String,
        url: String,
        body: String,
        headers: Map<String, String>
    ): String? = try {
        Net.apiPostJson(url, body, headers)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diagnose.log("Byse", "$step: fehlgeschlagen: ${errorText(e)}")
        null
    }

    /** Browser-like parent headers; some embeds only allow listed domains. */
    private fun embedHeaders(link: String, pageUrl: String?): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        val page = pageUrl?.trim()?.takeIf { it.isNotEmpty() }
        if (page != null) {
            val host = page.toHttpUrlOrNull()?.host
            if (!host.isNullOrBlank()) headers["X-Embed-Origin"] = host.removePrefix("www.")
            headers["X-Embed-Referer"] = page
        }
        headers["X-Embed-Parent"] = link
        return headers
    }

    private class Attestation(val signature: String, val publicKey: JsonObject)

    private fun attestation(nonce: String): Attestation {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val publicKey = pair.public as ECPublicKey
        val x = base64Url(fixedCoordinate(publicKey.w.affineX.toByteArray()))
        val y = base64Url(fixedCoordinate(publicKey.w.affineY.toByteArray()))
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

    /** P-256 coordinates are always 32 bytes, also when the first bytes are zero. */
    internal fun fixedCoordinate(bytes: ByteArray): ByteArray {
        val stripped = stripLeadingZero(bytes)
        return when {
            stripped.size == 32 -> stripped
            stripped.size < 32 -> ByteArray(32 - stripped.size) + stripped
            else -> stripped.copyOfRange(stripped.size - 32, stripped.size)
        }
    }

    private fun decodePlayback(apiJson: String): String? {
        val root = parseObj(apiJson) ?: return decodeFail("Antwort ist kein JSON-Objekt")
        val playback = root["playback"] as? JsonObject
            ?: return decodeFail("Antwort enthält keine Wiedergabedaten")
        val rawParts = (playback["key_parts"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        if (rawParts.isEmpty()) return decodeFail("key_parts fehlen")
        val version = (playback["version"] as? JsonPrimitive)?.content?.trim()?.toIntOrNull()
        val key = playbackKey(rawParts, version)
            ?: return decodeFail(
                "Schlüssel aus key_parts ungültig " +
                    "(Teile=${rawParts.size}, Version=${version ?: "fehlt"})"
            )
        val iv = (playback["iv"] as? JsonPrimitive)?.content?.let(::base64Url)
            ?: return decodeFail("iv fehlt oder ist ungültig")
        val payload = (playback["payload"] as? JsonPrimitive)?.content?.let(::base64Url)
            ?: return decodeFail("payload fehlt oder ist ungültig")
        if (payload.size < 16) {
            return decodeFail("payload ist zu kurz (${payload.size} Bytes)")
        }
        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, iv)
            )
            String(cipher.doFinal(payload), Charsets.UTF_8)
        } catch (e: Exception) {
            return decodeFail("Entschlüsselung fehlgeschlagen (${e.javaClass.simpleName})")
        }
        return bestSource(plain)
            ?: decodeFail("entschlüsselte Daten enthalten keine Stream-Adresse")
    }

    private fun decodeFail(reason: String): String? {
        Diagnose.log("Byse", "Entschlüsselung: fehlgeschlagen: $reason")
        return null
    }

    /** Same selection as the player script: version picks two of the 30 parts. */
    private fun playbackKey(rawParts: List<String>, version: Int?): ByteArray? {
        val parts = rawParts.mapNotNull(::base64Url)
        if (parts.size != rawParts.size) return null
        val selected = if (version != null && version in 1..20) {
            val first = version
            val second = 31 - version
            if (first <= parts.size && second <= parts.size) {
                listOf(parts[first - 1], parts[second - 1])
            } else parts
        } else parts
        val key = selected.fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        return key.takeIf { it.size == 32 }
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

    private fun powHash(input: ByteArray, state: IntArray, buffer: IntArray, out: IntArray) {
        state[0] = 1779033703
        state[1] = -1150833019
        state[2] = 1013904242
        state[3] = -1521486534
        for (value in input) {
            state[0] = state[0] + (value.toInt() and 0xFF)
            state[0] = rotl(state[0], 7)
            mix(state)
        }
        repeat(8) { mix(state) }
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
        val state = IntArray(4)
        val buffer = IntArray(POW_SIZE)
        val out = IntArray(8)
        var candidate = 0
        while (true) {
            if (candidate and 0x3FF == 0) coroutineContext.ensureActive()
            val input = (prefix + candidate).toByteArray(Charsets.ISO_8859_1)
            powHash(input, state, buffer, out)
            if (leadingZeroBits(out) >= difficulty) return candidate.toString()
            candidate++
        }
    }
}
