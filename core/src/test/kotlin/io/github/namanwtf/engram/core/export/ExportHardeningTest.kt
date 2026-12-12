package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.store.BlobStore
import io.github.namanwtf.engram.core.store.MemoryBlobStore
import io.github.namanwtf.engram.core.store.MemoryStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The key of an export is its own, a written file is read back before it counts, and every failure says what it is. */
class ExportHardeningTest {
    private val p = Phrase()
    private val item = listOf("A1", "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null)

    private fun withFile(): Pair<io.github.namanwtf.engram.core.store.StoreFixture, ByteArray> {
        val f = fixture()
        f.note("a note about the dentist on Monday")
        f.note("", kind = ItemKind.PHOTO, attachments = listOf(NewAttachment("image", "image/png", Random(5).nextBytes(330_000))))
        return f to exportOf(f, p)
    }

    @Test fun theExportKeyComesFromItsOwnRootNotFromTheRecoveryKey() {
        val rk = Recovery.recoveryKey(p.entropy)
        val root = p.root
        assertFalse(rk.contentEquals(root), "the export root must not be the key of the recovery wrap")
        val (f, file) = withFile()
        val header = ExportFormat.readHeader(ByteArrayInputStream(file))
        assertTrue("root_info=engram/export-root/v1\n" in String(header.bytes, Charsets.UTF_8))
        // the recovery key used as if it were the root does not open the file
        assertEquals(ExportException.Reason.WRONG_PHRASE, assertFailsWith<ExportException> { header.unlockWithRoot(rk) }.reason)
        // and a file keyed straight from the recovery key (the earlier draft) is not taken for this phrase's export
        val old = ByteArrayOutputStream().also { Exporter(f.store).export(rk, it) }.toByteArray()
        assertEquals(ExportException.Reason.WRONG_PHRASE, assertFailsWith<ExportException> { Restorer(fixture().store).restore(ByteArrayInputStream(old), p.words) }.reason)
        assertContentEquals(root, ExportFormat.exportRoot(p.entropy))
    }

    @Test fun theFileJustWrittenIsReadBackAndAnyOtherIsNot() {
        val (f, file) = withFile()
        val id = ExportFormat.readHeader(ByteArrayInputStream(file)).exportIdHex
        var seen = 0L
        Exporter.verify(ByteArrayInputStream(file), p.root, id, progress = { seen = it })
        assertEquals(file.size.toLong(), seen)

        fun refused(bytes: ByteArray, root: ByteArray = p.root, expect: String = id) =
            assertFailsWith<ExportException> { Exporter.verify(ByteArrayInputStream(bytes), root, expect) }.reason
        assertEquals(ExportException.Reason.DAMAGED, refused(file.copyOf().also { it[it.size - 40] = (it[it.size - 40].toInt() xor 1).toByte() }))
        for (cut in listOf(bodyStart(file) + 10, file.size / 2, file.size - 1)) assertEquals(ExportException.Reason.DAMAGED, refused(file.copyOf(cut)), "cut at $cut")
        assertEquals(ExportException.Reason.DAMAGED, refused(file + byteArrayOf(0)))
        // a whole, valid export, but not the one that was just written
        assertEquals(ExportException.Reason.DAMAGED, refused(exportOf(f, p)))
        assertEquals(ExportException.Reason.WRONG_PHRASE, refused(file, Phrase().root))
    }

    @Test fun onlyTheCallerWritesTheAuditRowOfAnExport() {
        val f = fixture()
        f.note("one")
        val e = Exporter(f.store)
        val summary = e.export(p.root, ByteArrayOutputStream())
        assertTrue(f.store.audit.list().none { it.action == "export" }, "an export that may not have reached its place is not logged")
        e.logExported(summary)
        assertEquals(1, f.store.audit.list().count { it.action == "export" })
    }

    @Test fun valuesThisBuildDoesNotKnowAreRefusedNotDefaulted() {
        fun with(i: Int, v: Any?) = item.toMutableList().also { it[i] = v }
        val cases = listOf(
            "item kind" to craft(p) { w -> w.row(Table.ITEMS, with(1, "secret")); w.end() },
            "item sensitivity" to craft(p) { w -> w.row(Table.ITEMS, with(8, "public")); w.end() },
            "sensitivity in another case" to craft(p) { w -> w.row(Table.ITEMS, with(8, "SENSITIVE")); w.end() },
            "direction" to craft(p) { w -> w.row(Table.ITEMS, with(9, "sideways")); w.end() },
            "item state" to craft(p) { w -> w.row(Table.ITEMS, with(14, "deleted")); w.end() },
            "blank summary" to craft(p) { w -> w.row(Table.ITEMS, with(17, "  ")); w.end() },
            "event sensitivity" to craft(p) { w -> w.row(Table.EVENTS, listOf(1L, "E1", 1L, "manual", "capture", "none", "c", null, "A1")); w.row(Table.ITEMS, item); w.end() },
            "file kind" to craft(p) { w -> w.row(Table.ITEMS, item); w.fileBegin(listOf("F1", "A1", "video", "video/mp4", 1L, 1L)); w.fileData(ByteArray(1), 0, 1); w.fileEnd(); w.end() },
            "file type" to craft(p) { w -> w.row(Table.ITEMS, item); w.fileBegin(listOf("F1", "A1", "file", "not a type", 1L, 1L)); w.fileData(ByteArray(1), 0, 1); w.fileEnd(); w.end() },
            "kind and type disagree" to craft(p) { w -> w.row(Table.ITEMS, item); w.fileBegin(listOf("F1", "A1", "image", "text/html", 1L, 1L)); w.fileData(ByteArray(1), 0, 1); w.fileEnd(); w.end() },
        )
        for ((why, bytes) in cases) {
            val b = fixture()
            val e = assertFailsWith<ExportException>(why) { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
            assertEquals(ExportException.Reason.DAMAGED, e.reason, "$why: ${e.message}")
            assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"), why)
            assertTrue(b.blobs.blobs.isEmpty(), why)
        }
        // every value Engram writes itself is taken
        for (s in listOf("general", "personal", "sensitive")) {
            val b = fixture()
            Restorer(b.store).restore(ByteArrayInputStream(craft(p) { w -> w.row(Table.ITEMS, with(8, s)); w.end() }), p.words)
            assertEquals(listOf(s), b.db.query("SELECT sensitivity FROM items") { it.getString(0) })
        }
    }

    @Test fun aDamagedStoredFileIsToldApartFromAFailedWrite() {
        val (f, _) = withFile()
        val name = f.blobs.blobs.keys.single()
        f.blobs.blobs[name] = f.blobs.blobs[name]!!.copyOf().also { it[100] = (it[100].toInt() xor 1).toByte() }
        assertEquals(ExportException.Reason.STORED_DAMAGED, assertFailsWith<ExportException> { Exporter(f.store).export(p.root, ByteArrayOutputStream()) }.reason)
        f.blobs.blobs.remove(name)
        assertEquals(ExportException.Reason.STORED_DAMAGED, assertFailsWith<ExportException> { Exporter(f.store).export(p.root, ByteArrayOutputStream()) }.reason)
        // a target that cannot take the bytes is a plain write failure, as before
        val (g, _) = withFile()
        val full = object : java.io.OutputStream() { override fun write(b: Int) = throw IOException("no space left on the target") }
        assertFailsWith<IOException> { Exporter(g.store).export(p.root, full) }
    }

    @Test fun aFailureToReadTheExportIsNotDamageAndAFullPhoneIsNotAnUnreadableFile() {
        val (_, file) = withFile()
        // the document goes away half-way
        val failing = object : InputStream() {
            var i = 0
            override fun read(): Int = if (i < file.size / 2) file[i++].toInt() and 0xff else throw IOException("the provider went away")
        }
        val b = fixture()
        assertEquals(ExportException.Reason.UNREADABLE, assertFailsWith<ExportException> { Restorer(b.store).restore(failing, p.words) }.reason)
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"))

        // the phone has no room for the file
        val noRoom = object : BlobStore by MemoryBlobStore() {
            override fun write(name: String, input: InputStream) { input.read(ByteArray(10)); throw IOException("ENOSPC (No space left on device)") }
        }
        val c = MemoryStore(JdbcSqlDb.migrated(), VaultKeys(VaultKeys.newMasterKey()), noRoom, now = { 1L })
        c.open()
        assertEquals(ExportException.Reason.NO_ROOM, assertFailsWith<ExportException> { Restorer(c).restore(ByteArrayInputStream(file), p.words) }.reason)
        assertEquals(0, c.db.count("SELECT COUNT(*) FROM items"))
    }

    @Test fun aCancelStopsInsideALargeFile() {
        val (_, file) = withFile()
        var rebuilt = false
        var completed = 0
        val blobs = object : BlobStore by MemoryBlobStore() {
            val inner = MemoryBlobStore()
            override fun write(name: String, input: InputStream) { inner.write(name, input); completed++ }
        }
        val c = MemoryStore(JdbcSqlDb.migrated(), VaultKeys(VaultKeys.newMasterKey()), blobs, now = { 1L })
        c.open()
        // the cancel comes once the analysis is done, that is just as the file starts: it must not wait for the whole file
        val e = assertFailsWith<ExportException> {
            Restorer(c).restore(ByteArrayInputStream(file), p.words, progress = { phase, done, total -> if (phase == RestorePhase.REBUILDING && done == total) rebuilt = true }, cancelled = { rebuilt })
        }
        assertEquals(ExportException.Reason.CANCELLED, e.reason)
        assertEquals(0, completed, "the file was stored before the cancel was seen")
    }
}
