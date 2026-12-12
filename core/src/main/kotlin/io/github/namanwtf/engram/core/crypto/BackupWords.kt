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
        val master = keys.masterCopy()
        val unwrapped = try { VaultKeys.unwrapFromRecovery(mkRec, entropy) } catch (_: CryptoException) { null }
        try {
            if (unwrapped != null && MessageDigest.isEqual(unwrapped, master)) return entropy
            entropy.fill(0)
            return null
        } finally {
            master.fill(0); unwrapped?.fill(0)
        }
    }
}
