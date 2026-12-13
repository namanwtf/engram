package io.github.namanwtf.engram

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.backup.BackupFailure
import io.github.namanwtf.engram.backup.BackupPrefs
import io.github.namanwtf.engram.backup.Backups
import io.github.namanwtf.engram.core.backup.DirBackupFolder
import io.github.namanwtf.engram.core.backup.SnapshotFormat
import io.github.namanwtf.engram.core.backup.VaultSnapshot
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.export.Restorer
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.vault.Vault
import io.github.namanwtf.engram.vault.VaultState
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/**
 * The nightly backup on the phone's own pieces (D131 to D134): a snapshot of a locked SQLCipher vault, copied with no key, restored
 * with the 17 words alone; an unlock during the copy; and a forget, proved by decrypting every page of the copied database.
 */
@RunWith(AndroidJUnit4::class)
class SnapshotInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(ctx.cacheDir, "snapshot-test")
    private val staging = File(ctx.cacheDir, "snapshot-staging")

    @Before fun setUp() { Vault(ctx).destroy(); BackupPrefs(ctx).clear(); dir.deleteRecursively(); staging.deleteRecursively() }

    @After fun tearDown() { Vault(ctx).destroy(); BackupPrefs(ctx).clear(); dir.deleteRecursively(); staging.deleteRecursively() }

    private fun backups(v: Vault) = Backups(ctx, v, folderOf = { DirBackupFolder(dir) }, granted = { true }).also { it.prefs.folder = Uri.fromFile(dir).toString() }

    private fun note(v: Vault, text: String, attachments: List<NewAttachment> = emptyList(), kind: ItemKind = ItemKind.NOTE): String =
        (v.session!!.store.capture(NewCapture(CaptureSource.MANUAL, kind, text, createdAt = 1_000L, attachments = attachments)) as CaptureResult.Stored).itemId

    @Test fun aSnapshotOfTheLockedVaultRestoresWithTheWordsAlone() {
        val photo = Random(11).nextBytes(150_000)
        val a = Vault(ctx)
        a.create()
        val words = a.backupWords()!!
        val id = note(a, "receipt from the chemist", listOf(NewAttachment("image", "image/jpeg", photo)), ItemKind.PHOTO)
        a.session!!.store.consents.set(CaptureSource.SHARE.wire, true, "test")
        a.lock()
        // captured while locked: waits sealed in the inbox; it is not in the snapshot (D131), it goes into the next one after an unlock
        a.enqueue(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "written while locked", createdAt = 2_000L))
        val mkKs = File(ctx.filesDir, "vault/mk.ks").readBytes()
        assertEquals(VaultState.LOCKED, a.state.value)

        val b = backups(a)
        val done = b.runSnapshot() as Backups.Outcome.Done
        assertEquals(VaultState.LOCKED, a.state.value) // nothing was opened for it
        val file = File(dir, done.name)
        assertEquals(listOf(done.name), dir.list()!!.toList())
        val bytes = file.readBytes()
        assertTrue(SnapshotFormat.isSnapshot(bytes))
        assertFalse("the Keystore wrap is never in it", contains(bytes, mkKs))
        assertFalse("no clear text in it", contains(bytes, "chemist".toByteArray()))
        assertEquals("at most one a day", Backups.Outcome.Skipped, b.runSnapshot())
        assertNull(b.prefs.writing)
        a.destroy()

        // a new phone: the file and the 17 words, nothing else
        val n = Vault(ctx)
        file.inputStream().buffered().use { n.restoreSnapshot(it, Recovery.fromPhrase(words)!!) }
        n.endRestore()
        val store = n.session!!.store
        val item = store.getItem(id)!!
        assertEquals("receipt from the chemist", item.text)
        assertArrayEquals(photo, store.readAttachment(item.attachments.single().id))
        assertFalse("an envelope is never restored from a snapshot", store.db.query("SELECT text FROM items") { it.getString(0) }.contains("written while locked"))
        for (src in Restorer.SOURCES_OFF) assertFalse(src, store.consents.isEnabled(src))
        assertTrue(store.audit.list().any { it.action == "restore" })
        assertEquals("the same words stay the backup words", words, n.backupWords())
        // and the new device key opens it after a lock
        n.lock(); n.unlock()
        assertNotNull(n.session!!.store.getItem(id))
        n.destroy() // a vault left open would keep a connection to files the next test deletes
    }

    @Test fun theWrongWordsLeaveNothingOnThePhone() {
        val a = Vault(ctx)
        a.create()
        note(a, "something")
        a.lock()
        val done = backups(a).runSnapshot() as Backups.Outcome.Done
        a.destroy()
        val n = Vault(ctx)
        val e = runCatching { File(dir, done.name).inputStream().buffered().use { n.restoreSnapshot(it, Recovery.newEntropy()) } }.exceptionOrNull()
        assertEquals(io.github.namanwtf.engram.core.export.ExportException.Reason.WRONG_PHRASE, (e as io.github.namanwtf.engram.core.export.ExportException).reason)
        assertEquals(VaultState.UNINITIALIZED, n.state.value)
        assertFalse(File(ctx.filesDir, "engram.db").exists())
        assertTrue(File(ctx.filesDir, "vault").list().isNullOrEmpty())
    }

    @Test fun anUnlockDuringTheCopyDropsItAndNeverWaits() {
        val a = Vault(ctx)
        a.create()
        note(a, "big", listOf(NewAttachment("audio", "audio/ogg", Random(5).nextBytes(3_000_000))), ItemKind.VOICE)
        a.lock()
        val b = backups(a)
        var asked = 0
        var unlockedIn = -1L
        val outcome = b.runSnapshot {
            if (++asked == 3) {
                // the copy is blocked right here, in the middle; an unlock on another thread must go through at once
                val t0 = System.nanoTime()
                val t = Thread { a.unlock() }.apply { start() }
                t.join(TimeUnit.SECONDS.toMillis(20))
                unlockedIn = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
            }
            false
        }
        assertEquals(Backups.Outcome.Unlocked, outcome)
        assertEquals(VaultState.UNLOCKED, a.state.value)
        assertTrue("the unlock did not wait for the copy ($unlockedIn ms)", unlockedIn in 0..15_000)
        assertTrue("nothing of the copy is left", dir.list().isNullOrEmpty())
        assertNull(b.prefs.writing)
        assertNull("not shown as a failure: it is made again at the next lock", b.prefs.lastFailure)
        // and while open, the daily job makes nothing
        assertEquals(Backups.Outcome.Unlocked, b.runSnapshot())
        a.lock()
        assertTrue(b.runSnapshot() is Backups.Outcome.Done)
    }

    @Test fun aForgottenNoteIsInNoPageOfTheNextSnapshot() {
        val secret = "zebra-passport-7731"
        val a = Vault(ctx)
        a.create()
        val words = a.backupWords()!!
        val id = note(a, "my $secret is in the drawer")
        note(a, "gardening on sunday")
        val dbKey = a.session!!.keys.db.copyOf()
        assertEquals("a rollback journal, no WAL", "delete", a.session!!.db.query("PRAGMA journal_mode") { it.getString(0) }.single().lowercase())
        assertEquals(1L, a.session!!.db.query("PRAGMA secure_delete") { it.getLong(0) }.single())
        a.lock()
        val b = backups(a)
        val first = b.runSnapshot() as Backups.Outcome.Done
        assertFalse("nothing beside the closed database", File(ctx.filesDir, "engram.db-journal").let { it.exists() && it.length() > 0 } || File(ctx.filesDir, "engram.db-wal").exists())
        // control: the same decryption finds the text in the snapshot made before the forget
        assertTrue("control: the text is in the pages before the forget", pagesOf(File(dir, first.name), words, dbKey).contains(secret))

        a.unlock()
        a.session!!.store.forgetter.forgetItem(id)
        a.lock()
        b.prefs.forgetLast() // a second snapshot today
        val second = b.runSnapshot() as Backups.Outcome.Done
        val text = pagesOf(File(dir, second.name), words, dbKey)
        assertFalse("forgotten text found in a page of the snapshot", text.contains(secret))
        assertTrue(text.contains("gardening"))
        dbKey.fill(0)
    }

    /** Every page of the snapshot's database, decrypted (SQLCipher 4: AES-256-CBC, 4096-byte pages, 80 reserved bytes, IV first). */
    private fun pagesOf(snapshot: File, words: String, key: ByteArray): String {
        staging.deleteRecursively()
        snapshot.inputStream().buffered().use { VaultSnapshot.restore(it, Recovery.fromPhrase(words)!!, staging, Schema.VERSION) }.master.fill(0)
        val db = File(staging, "engram.db").readBytes()
        val page = 4096; val reserve = 80
        assertEquals(0, db.size % page)
        val out = ByteArrayOutputStream()
        val aes = Cipher.getInstance("AES/CBC/NoPadding")
        for (p in 0 until db.size / page) {
            val off = p * page
            val start = if (p == 0) 16 else 0 // page 1 starts with the salt
            val iv = db.copyOfRange(off + page - reserve, off + page - reserve + 16)
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            val plain = aes.doFinal(db, off + start, page - reserve - start)
            if (p == 0) assertArrayEquals("page 1 decrypts to a SQLite header (page size 4096)", byteArrayOf(0x10, 0x00), plain.copyOfRange(0, 2))
            out.write(plain)
        }
        staging.deleteRecursively()
        return String(out.toByteArray(), Charsets.ISO_8859_1)
    }

    private fun contains(hay: ByteArray, needle: ByteArray): Boolean {
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    @Test fun newWordsCutOffTheOldWordsForEveryLaterSnapshot() {
        val photo = Random(21).nextBytes(80_000)
        val a = Vault(ctx)
        a.create()
        val oldWords = a.backupWords()!!
        val id = note(a, "the locker code is 4471", listOf(NewAttachment("image", "image/jpeg", photo)), ItemKind.PHOTO)
        val oldDbKey = a.session!!.keys.db.copyOf()
        a.lock()
        val b = backups(a)
        val old = File(dir, (b.runSnapshot() as Backups.Outcome.Done).name)

        a.unlock()
        val newWords = a.newBackupWords()
        assertEquals(newWords, a.backupWords())
        assertTrue("the memory is open again, with everything in it", a.session!!.store.readAttachment(a.session!!.store.getItem(id)!!.attachments.single().id)!!.contentEquals(photo))
        assertFalse("a new master key: a new database key", a.session!!.keys.db.contentEquals(oldDbKey))
        a.lock()
        b.prefs.forgetLast()
        val new = File(dir, (b.runSnapshot() as Backups.Outcome.Done).name)

        // the old words open the old snapshot...
        val m1 = new.parentFile!!.let { old.inputStream().buffered().use { VaultSnapshot.restore(it, Recovery.fromPhrase(oldWords)!!, staging, Schema.VERSION) }.master }
        staging.deleteRecursively()
        // ...but not the new one's mk.rec,
        val e = runCatching { new.inputStream().buffered().use { VaultSnapshot.restore(it, Recovery.fromPhrase(oldWords)!!, staging, Schema.VERSION) } }.exceptionOrNull()
        assertEquals(io.github.namanwtf.engram.core.export.ExportException.Reason.WRONG_PHRASE, (e as io.github.namanwtf.engram.core.export.ExportException).reason)
        // ...nor its database, with the key the old master key gives (the new snapshot staged with the new words to get at the file)
        new.inputStream().buffered().use { VaultSnapshot.restore(it, Recovery.fromPhrase(newWords)!!, staging, Schema.VERSION) }.master.fill(0)
        val k1 = io.github.namanwtf.engram.core.crypto.VaultKeys(m1)
        assertNull("the old master key does not open the new database", io.github.namanwtf.engram.vault.SqlCipherDb.openOrNull(File(staging, "engram.db"), k1.db))
        staging.deleteRecursively()

        // and a restore with the new words alone brings it all back
        a.destroy()
        val n = Vault(ctx)
        new.inputStream().buffered().use { n.restoreSnapshot(it, Recovery.fromPhrase(newWords)!!) }
        n.endRestore()
        assertArrayEquals(photo, n.session!!.store.readAttachment(n.session!!.store.getItem(id)!!.attachments.single().id))
        n.destroy() // a vault left open would keep a connection to files the next test deletes
    }

    @Test fun aLockWhileNewWordsAreBeingMadeChangesNothingAndTheNextSnapshotIsWhole() {
        val a = Vault(ctx)
        a.create()
        val words = a.backupWords()!!
        val id = note(a, "the gate code is 2290")
        val mkKs = File(ctx.filesDir, "vault/mk.ks").readBytes()
        // the screen goes off while the inbox is drained, before the key changes: its close wipes the session's keys
        a.afterDrain = { a.lock() }
        val e = runCatching { a.newBackupWords() }.exceptionOrNull()
        a.afterDrain = {}
        assertTrue("refused, not prepared under a wiped key: $e", e is IllegalStateException)
        assertEquals(VaultState.LOCKED, a.state.value)
        assertArrayEquals("the key did not change", mkKs, File(ctx.filesDir, "vault/mk.ks").readBytes())
        assertTrue("no key change started", File(ctx.filesDir, "vault").list()!!.none { it.startsWith("rotate.") })
        // the nightly copy then is of the old, whole memory, and opens with the old words
        val snap = File(dir, (backups(a).runSnapshot() as Backups.Outcome.Done).name)
        a.destroy()
        val n = Vault(ctx)
        snap.inputStream().buffered().use { n.restoreSnapshot(it, Recovery.fromPhrase(words)!!) }
        n.endRestore()
        assertEquals("the gate code is 2290", n.session!!.store.getItem(id)!!.text)
        n.destroy() // a vault left open would keep a connection to files the next test deletes
    }
}
