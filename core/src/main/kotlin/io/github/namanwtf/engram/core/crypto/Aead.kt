package io.github.namanwtf.engram.core.crypto

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class CryptoException(message: String, cause: Throwable? = null) : GeneralSecurityException(message, cause)

/**
 * AES-256-GCM for small blobs (wrapped keys, a database row's file key, envelope headers).
 * Output: nonce (12 bytes) || ciphertext || tag (16 bytes). Nonces are random: fine for the few thousand uses per key here.
 */
object Aead {
    const val KEY_LEN = 32
    const val NONCE_LEN = 12
    const val TAG_LEN = 16
    private val random = SecureRandom()

    fun seal(key: ByteArray, plaintext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(key.size == KEY_LEN) { "key must be 32 bytes" }
        val nonce = ByteArray(NONCE_LEN).also { random.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LEN * 8, nonce))
        c.updateAAD(aad)
        return nonce + c.doFinal(plaintext)
    }

    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(key.size == KEY_LEN) { "key must be 32 bytes" }
        if (sealed.size < NONCE_LEN + TAG_LEN) throw CryptoException("sealed data too short")
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LEN * 8, sealed.copyOfRange(0, NONCE_LEN)))
            c.updateAAD(aad)
            return c.doFinal(sealed, NONCE_LEN, sealed.size - NONCE_LEN)
        } catch (e: GeneralSecurityException) {
            throw CryptoException("authentication failed", e)
        }
    }

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }
}
