package io.github.namanwtf.engram

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.backup.BackupFailure
import io.github.namanwtf.engram.backup.BackupPrefs
import io.github.namanwtf.engram.backup.Backups
import io.github.namanwtf.engram.core.backup.BackupNames
import io.github.namanwtf.engram.core.backup.DirBackupFolder
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.export.ExportFormat
import io.github.namanwtf.engram.core.export.Restorer
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.vault.Vault
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/**
 * Automatic backup on the phone's own pieces (SQLCipher, the encrypted file store, the words sealed under the master key), into a
 * plain directory standing in for the picked folder: the Storage Access Framework picker cannot be driven from a test.
 */
@RunWith(AndroidJUnit4::class)
class BackupInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(ctx.cacheDir, "backup-test")

    @Before fun setUp() { Vault(ctx).destroy(); BackupPrefs(ctx).clear(); dir.deleteRecursively() }

    @After fun tearDown() { Vault(ctx).destroy(); BackupPrefs(ctx).clear(); dir.deleteRecursively() }

    private fun backups(v: Vault) = Backups(ctx, v, folderOf = { DirBackupFolder(dir) }, granted = { true }).also { it.prefs.folder = Uri.fromFile(dir).toString() }

    @Test fun anAutomaticBackupRestoresIntoANewVaultWithTheWordsAlone() {
        val photo = Random(9).nextBytes(120_000)
        val a = Vault(ctx)
        a.create()
        val words = a.backupWords()!!
        val id = (a.session!!.store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.PHOTO, "receipt from the chemist", createdAt = 1_000L,
            attachments = listOf(NewAttachment("image", "image/jpeg", photo)))) as CaptureResult.Stored).itemId

        val b = backups(a)
        val done = b.run(manual = true) as Backups.Outcome.Done
        val file = File(dir, done.name)
        assertTrue(file.exists())
        assertEquals(listOf(done.name), dir.list()!!.toList()) // nothing .partial left
        assertFalse(BackupNames.parse(done.name)!!.partial)
        assertFalse("no clear text in the file", String(file.readBytes(), Charsets.ISO_8859_1).contains("chemist"))
        assertEquals(0, b.lastBackupAgeDays())
        assertEquals("at most one automatic backup a day", Backups.Outcome.Skipped, b.run(manual = false))
        assertNull(b.prefs.writing)
        a.destroy()

        // a new phone: the file and the 17 words, nothing else
        val n = Vault(ctx)
        file.inputStream().buffered().use { input ->
            val header = ExportFormat.readHeader(input)
            val key = header.unlock(words)
            n.createForRestore(Recovery.fromPhrase(words)!!)
            Restorer(n.session!!.store).restore(header, key, input)
        }
        n.mirrorConsents()
        n.endRestore()
        val item = n.session!!.store.getItem(id)!!
        assertEquals("receipt from the chemist", item.text)
        assertArrayEquals(photo, n.session!!.store.readAttachment(item.attachments.single().id))
        n.destroy() // a vault left open would keep a connection to files the next test deletes
    }

    @Test fun aLockedMemoryWritesNoBackup() {
        val a = Vault(ctx)
        a.create()
        a.lock()
        assertEquals(Backups.Outcome.Failed(BackupFailure.LOCKED), backups(a).run(manual = true))
        assertTrue(dir.list().isNullOrEmpty())
    }

    @Test fun deletingTheVaultForgetsTheFolder() {
        val a = Vault(ctx)
        a.create()
        backups(a)
        a.destroy()
        assertNull(BackupPrefs(ctx).folder)
    }
}
