package io.github.namanwtf.engram.core.crypto

import io.github.namanwtf.engram.core.export.ExportFormat
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupWordsTest {
    private val master = VaultKeys.newMasterKey()
    private val keys = VaultKeys(master.copyOf())
    private val entropy = Recovery.newEntropy()
    private val rec = VaultKeys.wrapForRecovery(master, entropy)

    @Test fun sealedWordsOpenWithTheSameKeysAndMatchTheRecoveryCopy() {
        val sealed = BackupWords.seal(keys, entropy)
        assertFalse(sealed.toList().windowed(entropy.size).any { it == entropy.toList() }, "the entropy is not in the sealed bytes")
        assertContentEquals(entropy, BackupWords.open(keys, sealed, rec))
    }

    @Test fun otherKeysDamageOrStaleWordsGiveNothing() {
        val sealed = BackupWords.seal(keys, entropy)
        assertNull(BackupWords.open(VaultKeys(VaultKeys.newMasterKey()), sealed, rec), "another memory's keys")
        assertNull(BackupWords.open(keys, sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }, rec), "damaged")
        // new words were made (a new recovery copy) and the second write was cut off: the old words must not be shown
        assertNull(BackupWords.open(keys, sealed, VaultKeys.wrapForRecovery(master, Recovery.newEntropy())), "stale")
    }

    @Test fun theExportRootFromKeptWordsIsTheOneFromTypedWords() {
        val opened = BackupWords.open(keys, BackupWords.seal(keys, entropy), rec)!!
        val typed = Recovery.fromPhrase(Recovery.toPhrase(entropy))!!
        assertContentEquals(ExportFormat.exportRoot(typed), ExportFormat.exportRoot(opened))
    }

    @Test fun typedWordsMatchOnlyTheirOwnMemory() {
        // a memory made by 0.1.0 kept no words: the person types them, and they are kept only if they open this memory's recovery copy
        val typed = Recovery.fromPhrase(Recovery.toPhrase(entropy))!!
        assertTrue(BackupWords.matches(keys, typed, rec))
        assertFalse(BackupWords.matches(keys, Recovery.newEntropy(), rec), "someone else's words")
        assertFalse(BackupWords.matches(VaultKeys(VaultKeys.newMasterKey()), typed, rec), "another memory")
        assertFalse(BackupWords.matches(keys, typed, rec.copyOf(rec.size - 1)), "a damaged recovery copy")
    }
}
