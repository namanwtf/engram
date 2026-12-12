package io.github.namanwtf.engram.core.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CryptoTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun hkdfMatchesRfc5869TestCase1() {
        val ikm = hex("0b".repeat(22))
        val salt = hex("000102030405060708090a0b0c")
        val info = hex("f0f1f2f3f4f5f6f7f8f9")
        val okm = Hkdf.expand(Hkdf.extract(salt, ikm), info, 42)
        assertContentEquals(hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), okm)
    }

    @Test fun aeadRoundTripAndTamper() {
        val key = Aead.randomBytes(32)
        val sealed = Aead.seal(key, "hello".toByteArray(), "ctx".toByteArray())
        assertEquals("hello", String(Aead.open(key, sealed, "ctx".toByteArray())))
        assertFailsWith<CryptoException> { Aead.open(key, sealed, "other".toByteArray()) }
        assertFailsWith<CryptoException> { Aead.open(Aead.randomBytes(32), sealed, "ctx".toByteArray()) }
        val bad = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFailsWith<CryptoException> { Aead.open(key, bad, "ctx".toByteArray()) }
        assertFailsWith<CryptoException> { Aead.open(key, ByteArray(5)) }
    }

    @Test fun streamRoundTripsAtChunkBoundaries() {
        val key = Aead.randomBytes(32)
        for (n in listOf(0, 1, 100, StreamAead.CHUNK - 1, StreamAead.CHUNK, StreamAead.CHUNK + 1, 3 * StreamAead.CHUNK, 3 * StreamAead.CHUNK + 17)) {
            val data = ByteArray(n) { (it * 31).toByte() }
            val enc = StreamAead.encrypt(key, data)
            assertContentEquals(data, StreamAead.decrypt(key, enc), "size $n")
        }
    }

    @Test fun streamDetectsTamperTruncationReorderAndWrongKey() {
        val key = Aead.randomBytes(32)
        val data = ByteArray(3 * StreamAead.CHUNK + 5) { it.toByte() }
        val enc = StreamAead.encrypt(key, data)
        val chunkLen = StreamAead.CHUNK + 16
        val header = 22
        // flipped byte
        assertFailsWith<CryptoException> { StreamAead.decrypt(key, enc.copyOf().also { it[header + 10] = (it[header + 10].toInt() xor 1).toByte() }) }
        // cut at a chunk boundary (drops the last chunk): the new last chunk is not flagged last
        assertFailsWith<CryptoException> { StreamAead.decrypt(key, enc.copyOf(header + 3 * chunkLen)) }
        // cut in the middle of a chunk
        assertFailsWith<CryptoException> { StreamAead.decrypt(key, enc.copyOf(enc.size - 3)) }
        // swapped chunks 0 and 1
        val swapped = enc.copyOf()
        System.arraycopy(enc, header, swapped, header + chunkLen, chunkLen)
        System.arraycopy(enc, header + chunkLen, swapped, header, chunkLen)
        assertFailsWith<CryptoException> { StreamAead.decrypt(key, swapped) }
        // extra chunk appended
        assertFailsWith<CryptoException> { StreamAead.decrypt(key, enc + enc.copyOfRange(header, header + chunkLen)) }
        assertFailsWith<CryptoException> { StreamAead.decrypt(Aead.randomBytes(32), enc) }
        assertFailsWith<CryptoException> { StreamAead.decrypt(key, ByteArray(3)) }
        assertFailsWith<CryptoException> { StreamAead.decrypt(key, "not engram data at all, sorry".toByteArray()) }
    }

    @Test fun streamingEncryptAndDecryptSpeakTheSameFormatAndBindExtraData() {
        val key = Aead.randomBytes(32)
        for (n in listOf(0, 5, StreamAead.CHUNK, 2 * StreamAead.CHUNK + 3)) {
            val data = ByteArray(n) { (it * 7).toByte() }
            // pull encryption, push decryption through the old entry point, and the reverse
            val pulled = StreamAead.encryptingStream(key, data.inputStream()).readBytes()
            assertContentEquals(data, StreamAead.decrypt(key, pulled), "size $n")
            val pushed = java.io.ByteArrayOutputStream().also { o -> StreamAead.Writer(key, o).use { it.write(data) } }.toByteArray()
            assertContentEquals(data, StreamAead.decryptingStream(key, pushed.inputStream()).readBytes(), "size $n")
            assertEquals(pushed.size, pulled.size)
            // bytes bound in as associated data must match exactly
            val bound = StreamAead.encryptingStream(key, data.inputStream(), "header".toByteArray()).readBytes()
            assertContentEquals(data, java.io.ByteArrayOutputStream().also { StreamAead.decrypt(key, bound.inputStream(), it, "header".toByteArray()) }.toByteArray())
            assertFailsWith<CryptoException> { StreamAead.decrypt(key, bound) }
            assertFailsWith<CryptoException> { StreamAead.decrypt(key, bound.inputStream(), java.io.ByteArrayOutputStream(), "Header".toByteArray()) }
        }
    }

    @Test fun streamCiphertextDiffersEachTimeAndHidesPlaintext() {
        val key = Aead.randomBytes(32)
        val data = "secret secret secret".toByteArray()
        val a = StreamAead.encrypt(key, data)
        val b = StreamAead.encrypt(key, data)
        assertTrue(!a.contentEquals(b))
        assertTrue(String(a, Charsets.ISO_8859_1).indexOf("secret") < 0)
    }

    @Test fun sealedBoxIsWriteOnlyForTheWriter() {
        val pair = SealedBox.generateKeyPair()
        val pub = pair.public.encoded
        val priv = pair.private.encoded
        val msg = ByteArray(200_000) { (it % 251).toByte() }
        val env = SealedBox.seal(pub, msg)
        assertContentEquals(msg, SealedBox.open(priv, pub, env))
        // another recipient cannot open it
        val other = SealedBox.generateKeyPair()
        assertFailsWith<CryptoException> { SealedBox.open(other.private.encoded, other.public.encoded, env) }
        // tampering is detected
        assertFailsWith<CryptoException> { SealedBox.open(priv, pub, env.copyOf().also { it[env.size - 20] = (it[env.size - 20].toInt() xor 1).toByte() }) }
        assertFailsWith<CryptoException> { SealedBox.open(priv, pub, env.copyOf(env.size - 40)) }
        assertFailsWith<CryptoException> { SealedBox.open(priv, pub, ByteArray(10)) }
        // two envelopes of the same message differ (fresh ephemeral key)
        assertTrue(!env.contentEquals(SealedBox.seal(pub, msg)))
    }

    @Test fun recoveryPhraseRoundTripAndChecks() {
        val entropy = Recovery.newEntropy()
        val phrase = Recovery.toPhrase(entropy)
        assertEquals(Recovery.WORDS, phrase.split(" ").size)
        assertContentEquals(entropy, Recovery.fromPhrase(phrase))
        assertContentEquals(entropy, Recovery.fromPhrase("  " + phrase.uppercase().replace(" ", "  ") + " "))
        // one wrong word, a missing word, junk
        val words = phrase.split(" ").toMutableList()
        val original = words[3]
        words[3] = if (original == "babab") "babad" else "babab"
        assertNull(Recovery.fromPhrase(words.joinToString(" ")))
        assertNull(Recovery.fromPhrase(phrase.substringBeforeLast(" ")))
        assertNull(Recovery.fromPhrase("hello world"))
        assertTrue(phrase.all { it == ' ' || it in "bdfghjklmnprstvzaiou" })
    }

    @Test fun recoveryWrapsTheMasterKey() {
        val master = VaultKeys.newMasterKey()
        val entropy = Recovery.newEntropy()
        val wrapped = VaultKeys.wrapForRecovery(master, entropy)
        assertContentEquals(master, VaultKeys.unwrapFromRecovery(wrapped, entropy))
        assertFailsWith<CryptoException> { VaultKeys.unwrapFromRecovery(wrapped, Recovery.newEntropy()) }
        val keys = VaultKeys(master.copyOf())
        assertTrue(!keys.db.contentEquals(keys.files) && !keys.files.contentEquals(keys.inbox))
        keys.wipe()
        assertTrue(keys.db.all { it == 0.toByte() })
        assertNotNull(master)
    }
}
