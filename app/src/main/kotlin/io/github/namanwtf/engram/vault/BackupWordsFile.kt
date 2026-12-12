package io.github.namanwtf.engram.vault

import io.github.namanwtf.engram.core.crypto.BackupWords
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.export.ExportFormat
import java.io.File

/**
 * The backup words on disk, next to the recovery copy of the master key ([recoveryFile], `mk.rec`). Sealed with the open memory's
 * keys (see [BackupWords]); there is no way to read them while the memory is locked. Plain files only, so it is tested on the JVM.
 */
class BackupWordsFile(private val dir: File) {
    private val file = File(dir, NAME)
    private val recoveryFile = File(dir, RECOVERY_NAME)

    fun exists(): Boolean = file.exists()

    /** Keeps [entropy] sealed (after the recovery copy of the master key was written with it). */
    fun write(keys: VaultKeys, entropy: ByteArray) = writeAtomic(file, BackupWords.seal(keys, entropy))

    /**
     * The words, or null when none are kept (a vault made before 0.2.0, or the file is damaged or stale). [keys] null means the memory
     * is locked: that throws, so a caller can never show words without the open memory.
     */
    fun read(keys: VaultKeys?): String? {
        checkNotNull(keys) { "locked" }
        if (!file.exists() || !recoveryFile.exists()) return null
        val entropy = BackupWords.open(keys, file.readBytes(), recoveryFile.readBytes()) ?: return null
        return try { Recovery.toPhrase(entropy) } finally { entropy.fill(0) }
    }

    /**
     * The export root made from the kept words ([ExportFormat.exportRoot], the same derivation as from typed words), or null when none
     * are kept. Throws when locked, like [read]. The caller zeroes the result.
     */
    fun exportRoot(keys: VaultKeys?): ByteArray? {
        checkNotNull(keys) { "locked" }
        if (!file.exists() || !recoveryFile.exists()) return null
        val entropy = BackupWords.open(keys, file.readBytes(), recoveryFile.readBytes()) ?: return null
        return try { ExportFormat.exportRoot(entropy) } finally { entropy.fill(0) }
    }

    /**
     * Keeps words the person typed ([entropy]) for a memory that has none (made by 0.1.0): only when they open this memory's recovery
     * copy to its master key, checked as [io.github.namanwtf.engram.vault.Vault.exportRootFor] does. False (nothing written) otherwise.
     * Throws when locked. The caller zeroes [entropy].
     */
    fun keep(keys: VaultKeys?, entropy: ByteArray): Boolean {
        checkNotNull(keys) { "locked" }
        if (!recoveryFile.exists() || !BackupWords.matches(keys, entropy, recoveryFile.readBytes())) return false
        write(keys, entropy)
        return true
    }

    /**
     * New words for the open memory: the master key is wrapped again with new entropy (the old words stop working) and the new words
     * are kept. Used when the person asks for new words (after a warning that the old ones stop working) and after "forget everything". Returns the words.
     */
    fun replace(keys: VaultKeys): String {
        val entropy = Recovery.newEntropy()
        val master = keys.masterCopy()
        try {
            writeAtomic(recoveryFile, VaultKeys.wrapForRecovery(master, entropy))
            write(keys, entropy) // cut off between the two: read() sees stale words and returns null, and new ones can be made again
            return Recovery.toPhrase(entropy)
        } finally {
            master.fill(0); entropy.fill(0)
        }
    }

    fun delete() { file.delete(); File(dir, "$NAME.tmp").delete() }

    companion object {
        const val NAME = "words.sealed"
        const val RECOVERY_NAME = "mk.rec"
    }
}
