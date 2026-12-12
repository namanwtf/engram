package io.github.namanwtf.engram.core.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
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

    fun seal(recipientPublic: ByteArray, plaintext: ByteArray): ByteArray {
        val eph = generateKeyPair()
        val ephPub = eph.public.encoded
        require(ephPub.size == PUB_LEN) { "unexpected public key size ${ephPub.size}" }
        val key = deriveKey(eph.private, publicKey(recipientPublic), ephPub, recipientPublic)
        val out = ByteArrayOutputStream(plaintext.size + 200)
        out.write(MAGIC)
        out.write(VERSION.toInt())
        out.write(ephPub)
        StreamAead.encrypt(key, ByteArrayInputStream(plaintext), out)
        return out.toByteArray()
    }

    fun open(recipientPrivate: ByteArray, recipientPublic: ByteArray, envelope: ByteArray): ByteArray {
        if (envelope.size < 4 + 1 + PUB_LEN || !envelope.copyOfRange(0, 4).contentEquals(MAGIC) || envelope[4] != VERSION) {
            throw CryptoException("not a sealed envelope")
        }
        val ephPub = envelope.copyOfRange(5, 5 + PUB_LEN)
        val key = try {
            deriveKey(privateKey(recipientPrivate), publicKey(ephPub), ephPub, recipientPublic)
        } catch (e: GeneralSecurityException) {
            throw CryptoException("bad envelope key", e)
        }
        return StreamAead.decrypt(key, envelope.copyOfRange(5 + PUB_LEN, envelope.size))
    }

    private fun deriveKey(priv: PrivateKey, pub: PublicKey, ephPub: ByteArray, recipientPub: ByteArray): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        val secret = ka.generateSecret()
        return Hkdf.derive(secret, ephPub + recipientPub, "engram/sealed/v1")
    }
}
