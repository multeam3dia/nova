package de.nova.player.pair

import java.io.ByteArrayOutputStream
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Keys and messages for the encrypted WLAN transfer. The one-time code is
 * never sent. Both sides prove that they know it with keys derived from the
 * code and a fresh key exchange, and the backup travels as AES-GCM data.
 */
object PairCrypto {
    const val NONCE_BYTES = 16
    const val IV_BYTES = 12
    const val TAG_BYTES = 16
    const val PROOF_BYTES = 32
    private const val KEY_BYTES = 32
    private const val LABEL = "NovaPair/v2"
    private val random = SecureRandom()

    data class SessionKeys(
        val serverProof: ByteArray,
        val clientProof: ByteArray,
        val encKey: ByteArray,
        val aad: ByteArray
    )

    data class Sealed(val iv: ByteArray, val ciphertext: ByteArray)

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), random)
        }.generateKeyPair()

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

    /** Shared secret with a peer key. Null for a broken or foreign key. */
    fun sharedSecret(privateKey: PrivateKey, peerPublicKey: ByteArray): ByteArray? {
        val peer = parsePublicKey(peerPublicKey) ?: return null
        return try {
            KeyAgreement.getInstance("ECDH").run {
                init(privateKey)
                doPhase(peer, true)
                generateSecret()
            }
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Derives the two proofs and the transfer key. The code goes into the key
     * derivation only; it is never part of a sent message.
     */
    fun session(
        shared: ByteArray,
        code: String,
        clientNonce: ByteArray,
        serverNonce: ByteArray,
        clientPublic: ByteArray,
        serverPublic: ByteArray
    ): SessionKeys {
        val transcript = "$LABEL|${hex(clientNonce)}|${hex(serverNonce)}|" +
            "${hex(clientPublic)}|${hex(serverPublic)}"
        val salt = clientNonce + serverNonce
        val authKey = hkdf(
            shared,
            salt,
            "$transcript|$code|auth".toByteArray(Charsets.UTF_8),
            KEY_BYTES
        )
        val encKey = hkdf(
            shared,
            salt,
            "$transcript|$code|enc".toByteArray(Charsets.UTF_8),
            KEY_BYTES
        )
        val serverProof = hmac(authKey, "server|$transcript".toByteArray(Charsets.UTF_8))
        val clientProof = hmac(authKey, "client|$transcript".toByteArray(Charsets.UTF_8))
        return SessionKeys(serverProof, clientProof, encKey, transcript.toByteArray(Charsets.UTF_8))
    }

    fun encrypt(encKey: ByteArray, aad: ByteArray, plaintext: ByteArray): Sealed {
        val iv = randomBytes(IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(encKey, "AES"),
            GCMParameterSpec(TAG_BYTES * 8, iv)
        )
        cipher.updateAAD(aad)
        return Sealed(iv, cipher.doFinal(plaintext))
    }

    /** Opens AES-GCM data. Null when the key, the IV or the data is wrong. */
    fun decrypt(
        encKey: ByteArray,
        iv: ByteArray,
        aad: ByteArray,
        ciphertext: ByteArray
    ): ByteArray? {
        if (iv.size != IV_BYTES || ciphertext.size < TAG_BYTES) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(encKey, "AES"),
                GCMParameterSpec(TAG_BYTES * 8, iv)
            )
            cipher.updateAAD(aad)
            cipher.doFinal(ciphertext)
        } catch (t: Throwable) {
            null
        }
    }

    /** Compares two values without stopping at the first different byte. */
    fun sameBytes(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun hex(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            out.append(digits[value ushr 4])
            out.append(digits[value and 0x0f])
        }
        return out.toString()
    }

    fun unhex(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        val out = ByteArray(text.length / 2)
        for (index in out.indices) {
            val high = digit(text[index * 2])
            val low = digit(text[index * 2 + 1])
            if (high < 0 || low < 0) return null
            out[index] = ((high shl 4) or low).toByte()
        }
        return out
    }

    private fun digit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private fun parsePublicKey(encoded: ByteArray): PublicKey? {
        if (encoded.isEmpty() || encoded.size > PairProtocol.MAX_PUBLIC_KEY_BYTES) return null
        return try {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded))
            val ec = key as? ECPublicKey ?: return null
            val expected = AlgorithmParameters.getInstance("EC").apply {
                init(ECGenParameterSpec("secp256r1"))
            }.getParameterSpec(ECParameterSpec::class.java)
            val params = ec.params
            val curve = params.curve
            val wanted = expected.curve
            val sameCurve = curve.field.fieldSize == wanted.field.fieldSize &&
                curve.a == wanted.a && curve.b == wanted.b
            val sameGroup = params.generator == expected.generator &&
                params.order == expected.order && params.cofactor == expected.cofactor
            if (sameCurve && sameGroup) key else null
        } catch (t: Throwable) {
            null
        }
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(if (salt.isEmpty()) ByteArray(KEY_BYTES) else salt, ikm)
        val out = ByteArrayOutputStream()
        var block = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(block)
            mac.update(info)
            mac.update(counter.toByte())
            block = mac.doFinal()
            out.write(block)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
