package io.github.namanwtf.engram.core.crypto

/**
 * Everything derived from the master key, one label per use. The master key lives only in memory while unlocked; [wipe] zeroes it.
 * (JVM and Android cannot promise that no copy remains, but the references we hold are cleared and the keys are never logged.)
 */
class VaultKeys(private val master: ByteArray) {
    init { require(master.size == 32) { "master key must be 32 bytes" } }

    /** Raw 256-bit SQLCipher key. */
    val db: ByteArray = Hkdf.derive(master, null, "engram/db/v1")
    /** Wraps each file's own random key (the wrapped key is stored in the database row). */
    val files: ByteArray = Hkdf.derive(master, null, "engram/files/v1")
    /** Wraps the sealed-inbox private key. */
    val inbox: ByteArray = Hkdf.derive(master, null, "engram/inbox/v1")
    /** Seals the backup words kept inside the vault, so Settings can show them again (D100). */
    val backup: ByteArray = Hkdf.derive(master, null, "engram/backup-words/v1")

    fun masterCopy(): ByteArray = master.copyOf()

    fun wipe() {
        master.fill(0); db.fill(0); files.fill(0); inbox.fill(0); backup.fill(0)
    }

    companion object {
        fun newMasterKey(): ByteArray = Aead.randomBytes(32)

        /** The master key wrapped by the recovery key, stored next to the Keystore-wrapped copy. */
        fun wrapForRecovery(master: ByteArray, entropy: ByteArray): ByteArray {
            val k = Recovery.recoveryKey(entropy)
            try { return Aead.seal(k, master, "engram/mk-recovery/v1".toByteArray()) } finally { k.fill(0) }
        }

        /** The master key from its recovery copy. The key made from [entropy] is zeroed when done, whatever the outcome. */
        fun unwrapFromRecovery(wrapped: ByteArray, entropy: ByteArray): ByteArray {
            val k = Recovery.recoveryKey(entropy)
            try { return Aead.open(k, wrapped, "engram/mk-recovery/v1".toByteArray()) } finally { k.fill(0) }
        }
    }
}
