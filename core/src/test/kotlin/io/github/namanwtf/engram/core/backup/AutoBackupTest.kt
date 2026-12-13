package io.github.namanwtf.engram.core.backup

import io.github.namanwtf.engram.core.crypto.StreamAead
import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.core.export.ExportFormat
import io.github.namanwtf.engram.core.export.Exporter
import io.github.namanwtf.engram.core.export.Phrase
import io.github.namanwtf.engram.core.export.Restorer
import io.github.namanwtf.engram.core.export.exportOf
import io.github.namanwtf.engram.core.export.fixture
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoBackupTest {
    private val dir: File = Files.createTempDirectory("engram-backup").toFile()
    private val set = "a1b2c3d4"
    private val photo = Random(7).nextBytes(200_000)

    private class Ledger : BackupLedger { override var writing: String? = null }

    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun memory(): StoreFixture = fixture().apply {
        note("Asha Sharma lives in Mumbai", title = "Asha")
        note("कल सुबह दस बजे डॉक्टर से मिलना है")
        note("kal Ravi ko call karna hai yaar")
        note("", kind = ItemKind.PHOTO, attachments = listOf(NewAttachment("image", "image/jpeg", photo)))
    }

    private fun names() = dir.list()!!.sorted()

    private fun backup(f: StoreFixture, p: Phrase, folder: BackupFolder = DirBackupFolder(dir), ledger: BackupLedger = Ledger(), keep: Int = 3, cancelled: () -> Boolean = { false }): BackupResult =
        AutoBackup(folder, ledger).export(f.store, p.root, set, keep, cancelled = cancelled)

    /** The decrypted body of a backup, all of it: what a reader with the words sees. */
    private fun plaintext(file: File, p: Phrase): ByteArray = file.inputStream().buffered().use { input ->
        val header = ExportFormat.readHeader(input)
        val key = header.unlock(p.words)
        StreamAead.decryptingStream(key, input, header.bytes).readBytes()
    }

    @Test fun aBackupIsWrittenCheckedAndNamed() {
        val f = memory(); val p = Phrase(); val ledger = Ledger()
        val r = backup(f, p, ledger = ledger)
        assertEquals(listOf(r.name), names())
        val parsed = BackupNames.parse(r.name)!!
        assertEquals(set, parsed.set); assertFalse(parsed.partial)
        assertEquals(f.clock / 1000 * 1000, parsed.at)
        assertEquals(File(dir, r.name).length(), r.bytes)
        assertEquals(4L, r.items); assertEquals(1L, r.files)
        assertNull(ledger.writing)
        File(dir, r.name).inputStream().buffered().use { Exporter.verify(it, p.root, r.id) }
        assertTrue(f.store.audit.list().any { it.action == AutoBackup.AUDIT_ACTION })
    }

    @Test fun anAutomaticBackupRestoresOnANewPhoneWithTheWordsAlone() {
        val f = memory(); val p = Phrase()
        val r = backup(f, p)
        val phone = fixture()
        val summary = File(dir, r.name).inputStream().buffered().use { Restorer(phone.store).restore(it, p.words) }
        assertEquals(4, summary.items); assertEquals(1, summary.files)
        fun texts(x: StoreFixture) = x.db.query("SELECT id, text FROM items ORDER BY id") { it.getString(0) to it.getString(1) }
        assertEquals(texts(f), texts(phone))
        val pic = phone.db.query("SELECT item_id FROM attachments") { it.getString(0) }.single()
        val a = phone.store.getItem(pic)!!.attachments.single()
        assertContentEquals(photo, ByteArrayOutputStream().also { phone.store.openAttachment(a.id)!!.copyTo(it) }.toByteArray())
    }

    @Test fun rotationKeepsTheNewestAndDeletesTheOldestOnlyAfterANewGoodOne() {
        val f = memory(); val p = Phrase()
        val made = (1..5).map { f.clock += DAY; backup(f, p, keep = 3) }
        assertEquals(made.takeLast(3).map { it.name }.sorted(), names())
        assertEquals(listOf(made[0].name), made[3].deleted)
        assertEquals(listOf(made[1].name), made[4].deleted)
        assertTrue(made.take(3).all { it.deleted.isEmpty() })
    }

    @Test fun keepingOneStillNeverLeavesTheFolderWithoutAGoodCopy() {
        val f = memory(); val p = Phrase()
        val a = backup(f, p, keep = 1)
        f.clock += DAY
        val b = backup(f, p, keep = 1)
        assertEquals(listOf(b.name), names()); assertEquals(listOf(a.name), b.deleted)
    }

    @Test fun theNewBackupStaysEvenWhenAnOlderOneCarriesALaterTime() {
        // the folder's own listing order must not matter (a file system lists in any order): both orders give the same answer
        for (reversed in listOf(false, true)) {
            dir.listFiles()!!.forEach { it.delete() }
            val folder = Listed(DirBackupFolder(dir), reversed)
            val f = memory(); val p = Phrase()
            val future = (1..3).map { f.clock += DAY; backup(f, p, folder, keep = 3) }
            f.clock -= 30 * DAY // the clock was moved back: all three are dated far ahead
            val now = backup(f, p, folder, keep = 3)
            assertTrue(now.name in names())
            assertEquals(3, names().size)
            assertEquals(listOf(future[0].name), now.deleted, "the earliest of those dated ahead goes first")
        }
    }

    /** A folder that lists its files in name order, or reversed. */
    private class Listed(private val d: BackupFolder, private val reversed: Boolean) : BackupFolder by d {
        override fun list(): List<BackupFolder.Entry> = d.list().sortedBy { it.name }.let { if (reversed) it.reversed() else it }
    }

    @Test fun otherSetsAndOtherFilesAreNeverTouched() {
        val f = memory(); val p = Phrase()
        val other = BackupNames.base("0badcafe", f.clock - 9 * DAY) + BackupNames.FINAL
        val otherPartial = BackupNames.base("0badcafe", f.clock - 9 * DAY) + BackupNames.PARTIAL
        listOf(other, otherPartial, "notes.txt", "engram-2026-01-01.engram").forEach { File(dir, it).writeText("theirs") }
        repeat(4) { f.clock += DAY; backup(f, p, keep = 1) }
        for (n in listOf(other, otherPartial, "notes.txt", "engram-2026-01-01.engram")) assertEquals("theirs", File(dir, n).readText(), n)
        assertEquals(1, AutoBackup.list(DirBackupFolder(dir), set).size)
    }

    @Test fun twoBackupsInTheSameSecondGetTwoNames() {
        val f = memory(); val p = Phrase()
        val a = backup(f, p); val b = backup(f, p)
        assertTrue(a.name != b.name)
        assertEquals(2, BackupNames.parse(b.name)!!.n)
        assertEquals(listOf(b.name, a.name), AutoBackup.list(DirBackupFolder(dir), set).map { it.name })
    }

    // ---- partial writes --------------------------------------------------------------------------------------------------

    /** A folder whose writes fail after [limit] bytes (no room, the drive pulled out). */
    private class FailingWrites(private val inner: BackupFolder, private val limit: Long) : BackupFolder by inner {
        override fun openWrite(name: String): OutputStream = object : FilterOutputStream(inner.openWrite(name)) {
            var n = 0L
            override fun write(b: ByteArray, off: Int, len: Int) { n += len; if (n > limit) throw IOException("no room"); out.write(b, off, len) }
        }
    }

    /** A folder that hands back changed bytes on read (a provider that kept something else). */
    private class ChangedOnRead(private val inner: BackupFolder) : BackupFolder by inner {
        override fun openRead(name: String): InputStream = object : FilterInputStream(inner.openRead(name)) {
            var pos = 0L
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val k = super.read(b, off, len)
                for (i in 0 until k) if (pos + i == 5_000L) b[off + i] = (b[off + i].toInt() xor 1).toByte()
                if (k > 0) pos += k
                return k
            }
        }
    }

    @Test fun aWriteThatFailsLeavesNoFileAndTheOldBackupsAsTheyWere() {
        val f = memory(); val p = Phrase(); val ledger = Ledger()
        val old = (1..3).map { f.clock += DAY; backup(f, p, ledger = ledger) }
        val before = old.associate { it.name to File(dir, it.name).readBytes().contentHashCode() }
        f.clock += DAY
        assertFailsWith<IOException> { backup(f, p, folder = FailingWrites(DirBackupFolder(dir), 100_000), ledger = ledger) }
        assertEquals(before.keys.sorted(), names())
        before.forEach { (n, h) -> assertEquals(h, File(dir, n).readBytes().contentHashCode()) }
        assertNull(ledger.writing)
    }

    @Test fun aFileThatDoesNotReadBackIsDeletedAndNothingIsRotated() {
        val f = memory(); val p = Phrase(); val ledger = Ledger()
        val old = (1..3).map { f.clock += DAY; backup(f, p, ledger = ledger) }
        f.clock += DAY
        assertFailsWith<AutoBackup.ReadBackFailed> { backup(f, p, folder = ChangedOnRead(DirBackupFolder(dir)), ledger = ledger) }
        assertEquals(old.map { it.name }.sorted(), names()) // the oldest is still there: the new one was not good
        assertNull(ledger.writing)
    }

    @Test fun aCancelStopsTheBackupAndDeletesItsFile() {
        val f = memory(); val p = Phrase(); val ledger = Ledger()
        val old = backup(f, p, ledger = ledger)
        f.clock += DAY
        var asked = 0
        val e = assertFailsWith<ExportException> { backup(f, p, ledger = ledger, cancelled = { ++asked > 3 }) }
        assertEquals(ExportException.Reason.CANCELLED, e.reason)
        assertEquals(listOf(old.name), names())
        assertNull(ledger.writing)
    }

    @Test fun whatAKilledRunLeftIsDeletedAtTheNextRun() {
        val f = memory(); val p = Phrase(); val ledger = Ledger()
        val good = backup(f, p, ledger = ledger)
        f.clock += DAY
        // a process killed while writing: a .partial of this set, and a half copy under a final name that the ledger names
        val partial = BackupNames.base(set, f.clock - 3_600_000) + BackupNames.PARTIAL
        val halfCopy = BackupNames.base(set, f.clock - 3_600_000) + BackupNames.FINAL
        File(dir, partial).writeBytes(File(dir, good.name).readBytes().copyOf(3_000))
        File(dir, halfCopy).writeBytes(File(dir, good.name).readBytes().copyOf(3_000))
        ledger.writing = halfCopy
        val next = backup(f, p, ledger = ledger)
        assertEquals(listOf(good.name, next.name).sorted(), names())
        assertNull(ledger.writing)
    }

    @Test fun aFolderThatCannotRenameGetsACheckedCopy() {
        val f = memory(); val p = Phrase(); val ledger = Ledger()
        val r = backup(f, p, folder = DirBackupFolder(dir, canRename = false), ledger = ledger)
        assertEquals(listOf(r.name), names())
        File(dir, r.name).inputStream().buffered().use { Exporter.verify(it, p.root, r.id) }
        assertNull(ledger.writing)
    }

    @Test fun aCopyThatFailsLeavesNothing() {
        val f = memory(); val p = Phrase(); val ledger = Ledger()
        // the first write (the .partial) goes through; the copy under the final name fails half-way
        val folder = object : BackupFolder by DirBackupFolder(dir, canRename = false) {
            var writes = 0
            override fun openWrite(name: String): OutputStream =
                if (++writes == 1) DirBackupFolder(dir).openWrite(name) else FailingWrites(DirBackupFolder(dir), 10_000).openWrite(name)
        }
        assertFailsWith<IOException> { backup(f, p, folder = folder, ledger = ledger) }
        assertEquals(emptyList(), names())
        assertNull(ledger.writing)
    }

    // ---- forget ------------------------------------------------------------------------------------------------------------

    @Test fun aForgottenItemIsInNoBackupAfterTheForgetAndRotatesOutOfTheOldOnes() {
        val f = memory(); val p = Phrase()
        val secret = "zebra quartz pomegranate 7731"
        val id = f.note("the locker code is $secret")
        val before = backup(f, p)
        assertTrue(plaintext(File(dir, before.name), p).toString(Charsets.UTF_8).contains(secret)) // the probe finds it when it is there

        f.store.forgetter.forgetItem(id)
        f.clock += DAY
        val after = backup(f, p)
        assertFalse(plaintext(File(dir, after.name), p).toString(Charsets.UTF_8).contains(secret))
        val phone = fixture()
        File(dir, after.name).inputStream().buffered().use { Restorer(phone.store).restore(it, p.words) }
        assertNull(phone.store.getItem(id))
        assertTrue(phone.store.search.search("quartz").isEmpty())
        assertEquals(0L, phone.db.query("SELECT COUNT(*) FROM items WHERE text LIKE ?", listOf("%quartz%")) { it.getLong(0) }.single())

        // two more good backups (three kept): the one from before the forget is gone, and no file in the folder holds the item
        repeat(2) { f.clock += DAY; backup(f, p) }
        assertFalse(File(dir, before.name).exists())
        for (n in names()) assertFalse(plaintext(File(dir, n), p).toString(Charsets.UTF_8).contains(secret), n)
    }

    @Test fun deleteOldBackupsAfterForgetEverythingKeepsOnlyThoseMadeSince() {
        val f = memory(); val p = Phrase()
        val old = (1..3).map { f.clock += DAY; backup(f, p, keep = 5) }
        f.clock += DAY
        f.store.forgetter.forgetAll()
        // what "forget everything" notes: exactly the names there now, never a time (a clock moved later must not reach new ones)
        val noted = AutoBackup.bases(DirBackupFolder(dir), set)
        assertEquals(3, noted.size)
        f.clock -= 30 * DAY // the clock moved back: the backup made since carries an older time than those noted
        val since = backup(f, p, keep = 5)
        val other = BackupNames.base("0badcafe", f.clock - 9 * DAY) + BackupNames.FINAL
        File(dir, other).writeText("theirs")
        assertEquals(3, AutoBackup.deleteNamed(DirBackupFolder(dir), set, noted))
        assertEquals(listOf(other, since.name).sorted(), names())
        assertTrue(old.none { File(dir, it.name).exists() })
    }

    @Test fun theLedgerNamesTheFileBeforeAByteIsWritten() {
        val f = memory(); val p = Phrase()
        val seen = mutableListOf<String?>()
        val ledger = object : BackupLedger { override var writing: String? = null; set(v) { field = v; seen += v } }
        val folder = object : BackupFolder by DirBackupFolder(dir) {
            override fun openWrite(name: String): OutputStream { assertEquals(name, ledger.writing); return DirBackupFolder(dir).openWrite(name) }
        }
        backup(f, p, folder = folder, ledger = ledger)
        assertEquals(null, seen.last())
        assertTrue(seen.any { it?.endsWith(BackupNames.PARTIAL) == true })
    }

    private companion object { const val DAY = 86_400_000L }
    @Test fun aNameTheRotationCannotReadIsNotKept() {
        val f = memory(); val p = Phrase(); val ledger = Ledger()
        // a folder app that names the file "<name> (1).engram"
        val odd = object : BackupFolder by DirBackupFolder(dir) {
            override fun rename(from: String, to: String): String? {
                val n = to.removeSuffix(BackupNames.FINAL) + " (1)" + BackupNames.FINAL
                File(dir, from).renameTo(File(dir, n)); return n
            }
        }
        assertFailsWith<IOException> { AutoBackup(odd, ledger).export(f.store, p.root, set, 3) }
        assertEquals(emptyList(), names())
        assertNull(ledger.writing)
    }

    @Test fun aBackupDatedFarAheadDoesNotHoldAPlaceForEver() {
        val f = memory(); val p = Phrase()
        val ahead = BackupNames.base(set, f.clock + 400 * DAY) + BackupNames.FINAL
        File(dir, ahead).writeBytes(exportOf(f, p))
        val a = backup(f, p, keep = 2)
        f.clock += DAY
        val b = backup(f, p, keep = 2)
        assertEquals(listOf(a.name, b.name).sorted(), names(), "the one a year ahead went first")
    }

}

class BackupHealthTest {
    private val zone = java.time.ZoneId.of("Asia/Kolkata")
    private fun at(d: Int, h: Int, m: Int = 0) = java.time.ZonedDateTime.of(2026, 12, d, h, m, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun ageIsInCalendarDays() {
        assertNull(BackupHealth.lastBackupAgeDays(null, at(13, 10), zone))
        assertEquals(0, BackupHealth.lastBackupAgeDays(at(13, 1), at(13, 23), zone))
        assertEquals(1, BackupHealth.lastBackupAgeDays(at(12, 23, 59), at(13, 0, 1), zone))
        assertEquals(6, BackupHealth.lastBackupAgeDays(at(7, 10), at(13, 9), zone))
        assertEquals(0, BackupHealth.lastBackupAgeDays(at(20, 10), at(13, 9), zone)) // the clock was moved back
    }

    @Test fun atMostOneAutomaticBackupADay() {
        assertTrue(BackupHealth.isDue(null, at(13, 10), zone))
        assertFalse(BackupHealth.isDue(at(13, 0, 5), at(13, 23, 50), zone))
        assertTrue(BackupHealth.isDue(at(12, 23, 50), at(13, 0, 5), zone))
        assertTrue(BackupHealth.isDue(at(20, 10), at(13, 10), zone))
    }

    @Test fun status() {
        assertEquals(BackupHealth.Status.OFF, BackupHealth.status(false, true, at(13, 1), at(13, 2), zone))
        assertEquals(BackupHealth.Status.NEEDS_WORDS, BackupHealth.status(true, false, at(13, 1), at(13, 2), zone))
        assertEquals(BackupHealth.Status.NEVER, BackupHealth.status(true, true, null, at(13, 2), zone))
        assertEquals(BackupHealth.Status.CURRENT, BackupHealth.status(true, true, at(11, 1), at(13, 2), zone))
        assertEquals(BackupHealth.Status.LATE, BackupHealth.status(true, true, at(10, 1), at(13, 2), zone))
    }
}

class BackupNamesTest {
    @Test fun namesRoundTripAndSortByTime() {
        val t = 1_765_600_000_123L
        val base = BackupNames.base("0123abcd", t)
        assertEquals("engram-backup-0123abcd-20251213T042640Z", base)
        assertEquals(BackupNames.Parsed("0123abcd", t / 1000 * 1000, 1, false), BackupNames.parse(base + ".engram"))
        assertEquals(BackupNames.Parsed("0123abcd", t / 1000 * 1000, 3, true), BackupNames.parse(BackupNames.base("0123abcd", t, 3) + ".partial"))
        for (bad in listOf("engram-backup-0123abcd-20251213T042640Z.txt", "engram-backup-0123ABCD-20251213T042640Z.engram", "engram-2026-01-01.engram", "x.partial"))
            assertNull(BackupNames.parse(bad), bad)
        assertTrue(BackupNames.isSetId(BackupNames.newSetId()))
    }
}
