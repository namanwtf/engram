package io.github.namanwtf.engram.core.crypto

import java.security.MessageDigest

/**
 * The recovery phrase: 256 random bits written as 16 pronounceable five-letter words plus one check word (17 words).
 *
 * Each word encodes 16 bits as consonant-vowel-consonant-vowel-consonant ("proquint" style), so it can be read aloud, written down
 * without ambiguity (no 0/O, 1/l) and checked while typing. There is deliberately no word list: nothing to license, nothing to ship.
 * The check word is the first 16 bits of SHA-256 of the entropy, so a mistyped phrase is rejected before it is used.
 * The recovery key is HKDF(entropy, "engram/recovery/v1"); it wraps the master key.
 */
object Recovery {
    private const val CONSONANTS = "bdfghjklmnprstvz"
    private const val VOWELS = "aiou"
    const val WORDS = 17

    fun newEntropy(): ByteArray = Aead.randomBytes(32)

    fun toPhrase(entropy: ByteArray): String {
        require(entropy.size == 32) { "entropy must be 32 bytes" }
        val words = (0 until 16).map { word(((entropy[2 * it].toInt() and 0xff) shl 8) or (entropy[2 * it + 1].toInt() and 0xff)) }
        val check = MessageDigest.getInstance("SHA-256").digest(entropy)
        return (words + word(((check[0].toInt() and 0xff) shl 8) or (check[1].toInt() and 0xff))).joinToString(" ")
    }

    /** Returns the entropy, or null when the phrase is malformed or its check word does not match. Case and extra spaces are ignored. */
    fun fromPhrase(phrase: String): ByteArray? {
        val words = phrase.trim().lowercase().split(Regex("[\\s,.-]+")).filter { it.isNotEmpty() }
        if (words.size != WORDS) return null
        val values = words.map { unword(it) ?: return null }
        val entropy = ByteArray(32)
        for (i in 0 until 16) {
            entropy[2 * i] = (values[i] ushr 8).toByte()
            entropy[2 * i + 1] = values[i].toByte()
        }
        val check = MessageDigest.getInstance("SHA-256").digest(entropy)
        val expected = ((check[0].toInt() and 0xff) shl 8) or (check[1].toInt() and 0xff)
        return if (values[16] == expected) entropy else null
    }

    fun recoveryKey(entropy: ByteArray): ByteArray = Hkdf.derive(entropy, null, "engram/recovery/v1")

    private fun word(v: Int): String {
        val sb = StringBuilder(5)
        sb.append(CONSONANTS[(v shr 12) and 15]).append(VOWELS[(v shr 10) and 3]).append(CONSONANTS[(v shr 6) and 15])
        sb.append(VOWELS[(v shr 4) and 3]).append(CONSONANTS[v and 15])
        return sb.toString()
    }

    private fun unword(w: String): Int? {
        if (w.length != 5) return null
        val c0 = CONSONANTS.indexOf(w[0]); val v0 = VOWELS.indexOf(w[1]); val c1 = CONSONANTS.indexOf(w[2])
        val v1 = VOWELS.indexOf(w[3]); val c2 = CONSONANTS.indexOf(w[4])
        if (c0 < 0 || v0 < 0 || c1 < 0 || v1 < 0 || c2 < 0) return null
        return (c0 shl 12) or (v0 shl 10) or (c1 shl 6) or (v1 shl 4) or c2
    }
}
