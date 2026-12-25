package de.nova.player

import de.nova.player.pair.PairCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairCryptoTest {

    private class Parties(code: String = "12345678") {
        val phone = PairCrypto.newKeyPair()
        val tv = PairCrypto.newKeyPair()
        val phonePublic = phone.public.encoded
        val tvPublic = tv.public.encoded
        val phoneNonce = PairCrypto.randomBytes(PairCrypto.NONCE_BYTES)
        val tvNonce = PairCrypto.randomBytes(PairCrypto.NONCE_BYTES)
        val shared = PairCrypto.sharedSecret(phone.private, tvPublic)!!
        val session = PairCrypto.session(shared, code, phoneNonce, tvNonce, phonePublic, tvPublic)
    }

    @Test
    fun bothSidesDeriveTheSameKeysAndProofs() {
        val phone = PairCrypto.newKeyPair()
        val tv = PairCrypto.newKeyPair()
        val phoneNonce = PairCrypto.randomBytes(PairCrypto.NONCE_BYTES)
        val tvNonce = PairCrypto.randomBytes(PairCrypto.NONCE_BYTES)
        val phoneShared = PairCrypto.sharedSecret(phone.private, tv.public.encoded)!!
        val tvShared = PairCrypto.sharedSecret(tv.private, phone.public.encoded)!!
        assertArrayEquals(phoneShared, tvShared)
        val a = PairCrypto.session(
            phoneShared, "12345678", phoneNonce, tvNonce,
            phone.public.encoded, tv.public.encoded
        )
        val b = PairCrypto.session(
            tvShared, "12345678", phoneNonce, tvNonce,
            phone.public.encoded, tv.public.encoded
        )
        assertArrayEquals(a.serverProof, b.serverProof)
        assertArrayEquals(a.clientProof, b.clientProof)
        assertArrayEquals(a.encKey, b.encKey)
        assertArrayEquals(a.aad, b.aad)
    }

    @Test
    fun wrongCodeOrOtherHandshakeGivesOtherKeys() {
        val p = Parties()
        val wrongCode = PairCrypto.session(
            p.shared, "12345679", p.phoneNonce, p.tvNonce, p.phonePublic, p.tvPublic
        )
        assertFalse(PairCrypto.sameBytes(p.session.serverProof, wrongCode.serverProof))
        assertFalse(PairCrypto.sameBytes(p.session.clientProof, wrongCode.clientProof))
        assertFalse(PairCrypto.sameBytes(p.session.encKey, wrongCode.encKey))

        val otherNonce = PairCrypto.randomBytes(PairCrypto.NONCE_BYTES)
        val replayed = PairCrypto.session(
            p.shared, "12345678", p.phoneNonce, otherNonce, p.phonePublic, p.tvPublic
        )
        assertFalse(PairCrypto.sameBytes(p.session.serverProof, replayed.serverProof))
        assertFalse(PairCrypto.sameBytes(p.session.encKey, replayed.encKey))
    }

    @Test
    fun bundleIsEncryptedAndOnlyOpensWithTheRightKeyAndHandshake() {
        val p = Parties()
        val plain = "Sicherung mit Fortschritt".toByteArray(Charsets.UTF_8)
        val sealed = PairCrypto.encrypt(p.session.encKey, p.session.aad, plain)
        assertEquals(PairCrypto.IV_BYTES, sealed.iv.size)
        assertEquals(plain.size + PairCrypto.TAG_BYTES, sealed.ciphertext.size)
        assertFalse(String(sealed.ciphertext, Charsets.ISO_8859_1).contains("Sicherung"))

        val opened = PairCrypto.decrypt(p.session.encKey, sealed.iv, p.session.aad, sealed.ciphertext)
        assertNotNull(opened)
        assertArrayEquals(plain, opened)

        val wrongKey = PairCrypto.session(
            p.shared, "99999999", p.phoneNonce, p.tvNonce, p.phonePublic, p.tvPublic
        ).encKey
        assertNull(PairCrypto.decrypt(wrongKey, sealed.iv, p.session.aad, sealed.ciphertext))
        assertNull(
            PairCrypto.decrypt(
                p.session.encKey, sealed.iv, p.session.aad + 1.toByte(), sealed.ciphertext
            )
        )
        val tampered = sealed.ciphertext.copyOf()
        tampered[0] = (tampered[0].toInt() xor 1).toByte()
        assertNull(PairCrypto.decrypt(p.session.encKey, sealed.iv, p.session.aad, tampered))
        assertNull(
            PairCrypto.decrypt(
                p.session.encKey, ByteArray(PairCrypto.IV_BYTES), p.session.aad, sealed.ciphertext
            )
        )
    }

    @Test
    fun brokenPeerKeysAreRejected() {
        val local = PairCrypto.newKeyPair()
        assertNull(PairCrypto.sharedSecret(local.private, ByteArray(0)))
        assertNull(PairCrypto.sharedSecret(local.private, byteArrayOf(1, 2, 3)))
        assertNull(PairCrypto.sharedSecret(local.private, ByteArray(600) { 7 }))
    }

    @Test
    fun hexRoundTripAndBadText() {
        val data = ByteArray(32) { (it * 7).toByte() }
        assertEquals(data.size * 2, PairCrypto.hex(data).length)
        assertArrayEquals(data, PairCrypto.unhex(PairCrypto.hex(data)))
        assertNull(PairCrypto.unhex("abc"))
        assertNull(PairCrypto.unhex("zz"))
        assertTrue(PairCrypto.unhex("")!!.isEmpty())
    }
}
