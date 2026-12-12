package io.github.namanwtf.engram.vault

import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.export.ExportFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The backup words on disk (D100): kept sealed, readable only with the open memory's keys, gone with the vault. */
class BackupWordsFileTest {
    private val dir: File = Files.createTempDirectory("words").toFile()
    private val master = VaultKeys.newMasterKey()
    private val keys = VaultKeys(master.copyOf())
    private val entropy = Recovery.newEntropy()
    private val words = BackupWordsFile(dir)

    /** As Vault.createWith does: the recovery copy first, then the words. */
    private fun create() {
        File(dir, BackupWordsFile.RECOVERY_NAME).writeBytes(VaultKeys.wrapForRecovery(master, entropy))
        words.write(keys, entropy.copyOf())
    }

    @Test fun theWordsAreKeptEncryptedAtCreation() {
        create()
        assertTrue(words.exists())
        val onDisk = File(dir, BackupWordsFile.NAME).readBytes()
        val phrase = Recovery.toPhrase(entropy)
        assertFalse(String(onDisk, Charsets.ISO_8859_1).contains(phrase.split(' ').first()), "no word in the clear")
        assertFalse(onDisk.toList().windowed(entropy.size).any { it == entropy.toList() }, "no entropy in the clear")
        assertEquals(phrase, words.read(keys))
    }

    @Test fun readingNeedsTheOpenMemory() {
        create()
        assertFailsWith<IllegalStateException> { words.read(null) }
        assertFailsWith<IllegalStateException> { words.exportRoot(null) }
        assertNull(words.read(VaultKeys(VaultKeys.newMasterKey())), "the keys of another memory read nothing")
    }

    @Test fun aVaultWithoutKeptWordsSaysSo() {
        File(dir, BackupWordsFile.RECOVERY_NAME).writeBytes(VaultKeys.wrapForRecovery(master, entropy))
        assertNull(words.read(keys))
        assertNull(words.exportRoot(keys))
    }

    @Test fun aMemoryFrom010KeepsItsWordsOnceThePersonTypesThem() {
        // 0.1.0 wrote the recovery copy only; the person still has the words written down
        File(dir, BackupWordsFile.RECOVERY_NAME).writeBytes(VaultKeys.wrapForRecovery(master, entropy))
        assertFalse(words.keep(keys, Recovery.newEntropy()), "words of another memory are not kept")
        assertFalse(words.exists())
        assertFailsWith<IllegalStateException> { words.keep(null, entropy.copyOf()) }
        assertTrue(words.keep(keys, Recovery.fromPhrase(Recovery.toPhrase(entropy))!!))
        assertEquals(Recovery.toPhrase(entropy), words.read(keys), "the typed words are the kept ones")
        assertContentEquals(ExportFormat.exportRoot(entropy), words.exportRoot(keys))
    }

    @Test fun theExportRootIsTheOneOfTheWords() {
        create()
        assertContentEquals(ExportFormat.exportRoot(entropy), words.exportRoot(keys))
    }

    @Test fun newWordsReplaceTheOldOnes() {
        create()
        val old = words.read(keys)!!
        val fresh = words.replace(keys)
        assertNotEquals(old, fresh)
        assertEquals(fresh, words.read(keys))
        val rec = File(dir, BackupWordsFile.RECOVERY_NAME).readBytes()
        // the old words no longer open the recovery copy; the new ones do
        assertFailsWith<Exception> { VaultKeys.unwrapFromRecovery(rec, Recovery.fromPhrase(old)!!) }
        assertContentEquals(master, VaultKeys.unwrapFromRecovery(rec, Recovery.fromPhrase(fresh)!!))
    }

    @Test fun deleteRemovesThem() {
        create()
        words.delete()
        assertFalse(words.exists())
        assertNull(words.read(keys))
        assertTrue(dir.listFiles()!!.none { it.name.startsWith(BackupWordsFile.NAME) })
    }
}
