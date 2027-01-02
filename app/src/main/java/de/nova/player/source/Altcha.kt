package de.nova.player.source

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.Base64

/** Solves the ALTCHA proof-of-work challenge that the redirect gate can require. */
internal object AltchaSolver {
    private const val MAX_STEPS = 200_000

    fun solveJson(body: String): String? = runCatching { solve(body) }.getOrNull()

    private fun solve(body: String): String? {
        val root = Json.parseToJsonElement(body).jsonObject
        val algorithm = root["algorithm"]?.jsonPrimitive?.contentOrNull
            ?.trim().orEmpty().ifEmpty { "SHA-256" }
        if (!algorithm.equals("SHA-256", ignoreCase = true)) return null
        val challenge = root["challenge"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val salt = root["salt"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val signature = root["signature"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val maxNumber = root["maxnumber"]?.jsonPrimitive?.intOrNull ?: 100_000
        val expected = hexBytes(challenge.lowercase()) ?: return null
        if (salt.isEmpty() || signature.isEmpty()) return null
        val number = solution(salt, expected, maxNumber.coerceIn(0, MAX_STEPS)) ?: return null
        val payload = buildJsonObject {
            put("algorithm", "SHA-256")
            put("challenge", challenge)
            put("number", JsonPrimitive(number))
            put("salt", salt)
            put("signature", signature)
        }.toString()
        return Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8))
    }

    private fun solution(salt: String, challenge: ByteArray, maxNumber: Int): Int? {
        val digest = MessageDigest.getInstance("SHA-256")
        val saltBytes = salt.toByteArray(Charsets.UTF_8)
        for (number in 0..maxNumber) {
            digest.reset()
            digest.update(saltBytes)
            digest.update(number.toString().toByteArray(Charsets.UTF_8))
            if (digest.digest().contentEquals(challenge)) return number
        }
        return null
    }

    private fun hexBytes(hex: String): ByteArray? {
        if (hex.length != 64) return null
        return ByteArray(32) { index ->
            hex.substring(index * 2, index * 2 + 2).toIntOrNull(16)?.toByte() ?: return null
        }
    }
}
