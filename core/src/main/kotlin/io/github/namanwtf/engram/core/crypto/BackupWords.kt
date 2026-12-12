package io.github.namanwtf.engram.core.crypto

import java.security.MessageDigest

/**
 * The backup words (the recovery phrase) kept inside the vault, so the person can read them again in Settings > Backup (D100).
 *
 * The 32 random bytes behind the words are sealed with a key derived from the master key, so they can only be read while the memory
 * is open. Reading checks that they still open the recovery copy of the master key: words that no longer match (new words were made
 * and the write of the second file was cut off) are never shown.
 */
object BackupWords {
    private val AAD = "engram/backup-words/v1".toByteArray()

    fun seal(keys: VaultKeys, entropy: ByteArray): ByteArray {
        require(entropy.size == 32) { "entropy must be 32 bytes" }
        return Aead.seal(keys.backup, entropy, AAD)
    }

    /** The entropy, or null when [sealed] is damaged, not made with these keys, or does not open [mkRec] to this master key. */
    fun open(keys: VaultKeys, sealed: ByteArray, mkRec: ByteArray): ByteArray? {
        val entropy = try { Aead.open(keys.backup, sealed, AAD) } catch (_: CryptoException) { return null }
        if (matches(keys, entropy, mkRec)) return entropy
        entropy.fill(0)
        return null
    }

    /**
     * True when [entropy] opens the recovery copy [mkRec] to the master key of [keys]: words typed by the person (a memory made by 0.1.0
     * kept none) that belong to this memory. Compared in constant time; every copy of a key made here is zeroed.
     */
    fun matches(keys: VaultKeys, entropy: ByteArray, mkRec: ByteArray): Boolean {
        val master = keys.masterCopy()
        val unwrapped = try { VaultKeys.unwrapFromRecovery(mkRec, entropy) } catch (_: CryptoException) { null }
        try {
            return unwrapped != null && MessageDigest.isEqual(unwrapped, master)
        } finally {
            master.fill(0); unwrapped?.fill(0)
        }
    }
}
