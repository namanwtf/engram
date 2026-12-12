package io.github.namanwtf.engram.core.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyAgreement

/**
 * Public-key "sealed envelope" (ECIES on P-256) for capture while locked.
 *
 * The writer knows only the public key, so it can encrypt but never decrypt: the inbox is write-only. A fresh ephemeral key pair is
 * used for every envelope; the AES key is HKDF(ECDH secret, salt = both public keys) and the body uses [StreamAead], so large images
 * work. Format: "ENGS" | version 1 | ephemeral public key (91 bytes, X.509) | StreamAead body (its header authenticates the rest).
 */
object SealedBox {
    private val MAGIC = byteArrayOf('E'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 'S'.code.toByte())
    private const val VERSION: Byte = 1
    private const val PUB_LEN = 91

    fun generateKeyPair(): KeyPair {
        val g = KeyPairGenerator.getInstance("EC")
        g.initialize(ECGenParameterSpec("secp256r1"))
        return g.generateKeyPair()
    }

    fun publicKey(encoded: ByteArray): PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded))
    fun privateKey(encoded: ByteArray): PrivateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(encoded))

    fun seal(recipientPublic: ByteArray, plaintext: ByteArray): ByteArray =
        ByteArrayOutputStream(plaintext.size + 200).also { seal(recipientPublic, ByteArrayInputStream(plaintext), it) }.toByteArray()

    /** Seals [plaintext] into [out] as a stream: a long voice note is never held twice in memory. */
    fun seal(recipientPublic: ByteArray, plaintext: InputStream, out: OutputStream) {
        val eph = generateKeyPair()
        val ephPub = eph.public.encoded
        require(ephPub.size == PUB_LEN) { "unexpected public key size ${ephPub.size}" }
        val key = deriveKey(eph.private, publicKey(recipientPublic), ephPub, recipientPublic)
        try {
            out.write(MAGIC)
            out.write(VERSION.toInt())
            out.write(ephPub)
            StreamAead.encrypt(key, plaintext, out)
        } finally { key.fill(0) }
    }

    /** The size of what [seal] writes for [plaintextLength] bytes. */
    fun sealedSize(plaintextLength: Long): Long = 4L + 1 + PUB_LEN + StreamAead.sealedSize(plaintextLength)

    fun open(recipientPrivate: ByteArray, recipientPublic: ByteArray, envelope: ByteArray): ByteArray =
        ByteArrayOutputStream(envelope.size).also { open(recipientPrivate, recipientPublic, ByteArrayInputStream(envelope), it) }.toByteArray()

    /**
     * Opens a sealed stream into [out], chunk by chunk (each chunk is authenticated before it is written). Only when this returns
     * without an exception is the whole envelope known to be complete and unchanged.
     */
    fun open(recipientPrivate: ByteArray, recipientPublic: ByteArray, input: InputStream, out: OutputStream) {
        val head = ByteArray(4 + 1 + PUB_LEN)
        var n = 0
        while (n < head.size) { val r = input.read(head, n, head.size - n); if (r < 0) break; n += r }
        if (n < head.size || !head.copyOfRange(0, 4).contentEquals(MAGIC) || head[4] != VERSION) throw CryptoException("not a sealed envelope")
        val ephPub = head.copyOfRange(5, 5 + PUB_LEN)
        val key = try {
            deriveKey(privateKey(recipientPrivate), publicKey(ephPub), ephPub, recipientPublic)
        } catch (e: GeneralSecurityException) {
            throw CryptoException("bad envelope key", e)
        }
        try { StreamAead.decrypt(key, input, out) } finally { key.fill(0) }
    }

    private fun deriveKey(priv: PrivateKey, pub: PublicKey, ephPub: ByteArray, recipientPub: ByteArray): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        val secret = ka.generateSecret()
        try { return Hkdf.derive(secret, ephPub + recipientPub, "engram/sealed/v1") } finally { secret.fill(0) }
    }
}
