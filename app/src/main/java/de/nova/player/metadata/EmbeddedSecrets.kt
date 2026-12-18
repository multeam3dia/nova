package de.nova.player.metadata

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * App secrets for this private build. The value is encrypted with AES/GCM and
 * only decrypted in memory when it is needed. Do not log or show the result.
 */
internal object EmbeddedSecrets {
    private const val PART_A = "_M2yK_0u9IwsLfKd"
    private const val PART_B = "YzR747csiU_oWS5s"
    private const val IV_HEX = "bbb3f0b52a4a317a256592d1"
    private const val DATA_HEX = "bdc576baabfffc5a676f5259515c1fb72905b306ad6ef0329141401dd3ea6e5e8761c9a32a25b79c7c7650622c7fd8bf"
    private const val MDBLIST_IV_HEX = "94e8788c39097ececa7e710d"
    private const val MDBLIST_DATA_HEX = "58c5d6694035be43acfbf33440a5a7a1b4a3fee7ae145e1fc5af72b79bb483b8275911665000c6e065"

    val tmdbToken: String by lazy { decrypt(IV_HEX, DATA_HEX) }

    val mdbListKey: String by lazy { decrypt(MDBLIST_IV_HEX, MDBLIST_DATA_HEX) }

    private fun decrypt(ivHex: String, dataHex: String): String = runCatching {
        val pass = PART_A + PART_B
        val key = SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest(pass.toByteArray(Charsets.UTF_8)),
            "AES"
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, hex(ivHex)))
        String(cipher.doFinal(hex(dataHex)), Charsets.UTF_8)
    }.getOrDefault("")

    private fun hex(text: String): ByteArray {
        require(text.length % 2 == 0)
        return ByteArray(text.length / 2) { i ->
            text.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
