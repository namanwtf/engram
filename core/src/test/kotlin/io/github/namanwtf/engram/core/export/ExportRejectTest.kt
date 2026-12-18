package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Every way a file can be wrong ends the same: a clear reason, and nothing of it in the memory. */
class ExportRejectTest {
    private val p = Phrase()
    private val chunk = 65_536 + 16

    private val file: ByteArray by lazy {
        val f = fixture()
        f.note("a note about the dentist on Monday")
        f.note("", kind = ItemKind.PHOTO, attachments = listOf(NewAttachment("image", "image/png", Random(3).nextBytes(330_000))))
        exportOf(f, p)
    }

    private fun assertRejected(bytes: ByteArray, phrase: String = p.words, vararg reasons: ExportException.Reason): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), phrase) }
        if (reasons.isNotEmpty()) assertTrue(e.reason in reasons, "got ${e.reason}: ${e.message}")
        assertNothingKept(b)
        return e.reason
    }

    private fun assertNothingKept(b: StoreFixture) {
        for (t in listOf("items", "events", "attachments", "entities", "extractions", "links", "commitments", "cards", "embeddings", "jobs", "items_fts", "audit")) {
            assertEquals(0, b.db.count("SELECT COUNT(*) FROM $t"), t)
        }
        assertTrue(b.blobs.blobs.isEmpty(), "files left behind")
        assertEquals(0, b.store.vectors.size)
    }

    @Test fun aWrongPhraseIsToldApartFromAMistypedOne() {
        assertRejected(file, Phrase().words, ExportException.Reason.WRONG_PHRASE)
        val words = p.words.split(' ').toMutableList()
        words[3] = "qqqq" // never a word of the list: a reversed word sometimes was one, which made this test fail at random
        assertRejected(file, words.joinToString(" "), ExportException.Reason.BAD_PHRASE)
        assertRejected(file, words.take(16).joinToString(" "), ExportException.Reason.BAD_PHRASE)
        assertRejected(file, "", ExportException.Reason.BAD_PHRASE)
        // case and spacing do not matter
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(file), "  " + p.words.uppercase().replace(" ", "   ") + "\n")
        assertEquals(2, b.store.itemCount())
    }

    @Test fun aFileCutShortAnywhereIsRefused() {
        val body = bodyStart(file)
        assertTrue(file.size > body + 4 * chunk, "the body spans several chunks")
        val cuts = listOf(0, 3, 6, 20, body - 1, body, body + 10, body + 22, body + 100, body + 22 + chunk, body + 22 + 2 * chunk, body + 22 + 2 * chunk + 1, file.size - 17, file.size - 16, file.size - 1)
        for (n in cuts) assertRejected(file.copyOf(n), p.words, ExportException.Reason.NOT_AN_EXPORT, ExportException.Reason.DAMAGED)
    }

    @Test fun aFlippedByteInTheHeaderIsRefused() {
        val text = String(file, 7, bodyStart(file) - 7, Charsets.UTF_8)
        fun at(s: String) = 7 + text.indexOf(s)
        // a digit of the time changed into another digit: the header still reads, but the body no longer authenticates
        val created = at("created=") + "created=".length + 3
        val digit = file.copyOf().also { it[created] = (if (it[created] == '5'.code.toByte()) '6' else '5').code.toByte() }
        assertRejected(digit, p.words, ExportException.Reason.DAMAGED)
        for (i in listOf(0, 4, 6, at("schema="), at("kdf=") + 4, at("export_id=") + 12, at("check=") + 8, bodyStart(file) - 2)) {
            val bad = file.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }
            assertRejected(bad)
        }
    }

    @Test fun aFlippedByteInTheBodyIsRefused() {
        val body = bodyStart(file)
        for (i in listOf(body, body + 5, body + 22, body + 22 + 7, body + 22 + chunk + 100, file.size - 20, file.size - 1)) {
            val bad = file.copyOf().also { it[i] = (it[i].toInt() xor 0x40).toByte() }
            assertRejected(bad, p.words, ExportException.Reason.DAMAGED)
        }
    }

    @Test fun reorderedDroppedOrAddedChunksAreRefused() {
        val first = bodyStart(file) + 22
        val c1 = file.copyOfRange(first, first + chunk); val c2 = file.copyOfRange(first + chunk, first + 2 * chunk)
        val swapped = file.copyOf().also { c2.copyInto(it, first); c1.copyInto(it, first + chunk) }
        assertRejected(swapped, p.words, ExportException.Reason.DAMAGED)
        val dropped = file.copyOfRange(0, first + chunk) + file.copyOfRange(first + 2 * chunk, file.size)
        assertRejected(dropped, p.words, ExportException.Reason.DAMAGED)
        assertRejected(file + c1, p.words, ExportException.Reason.DAMAGED)
    }

    @Test fun anotherVersionIsRefusedWithItsOwnReason() {
        assertRejected(file.copyOf().also { it[4] = 3 }, p.words, ExportException.Reason.UNSUPPORTED_VERSION)
        assertRejected(file.copyOf().also { it[4] = 0 }, p.words, ExportException.Reason.UNSUPPORTED_VERSION)
        // format 2 holds schema 10 and nothing else (D352): an earlier schema is refused as older, a later one as newer
        val schema = "schema=${ExportFormat.FORMAT2_SCHEMA}\n"
        val cases = listOf(
            schema to ("schema=${ExportFormat.FORMAT1_SCHEMA}\n" to true), schema to ("schema=1\n" to true),
            schema to ("schema=${ExportFormat.FORMAT2_SCHEMA + 1}\n" to false),
            "format=2\n" to ("format=3\n" to false), "format=2\n" to ("format=1\n" to false), "kdf=hkdf-sha256\n" to ("kdf=hkdf-sha512\n" to false),
        )
        assertVersions(file, cases)
        // format 1 holds schemas 5 to 9: schema 10 in a format 1 header is from a newer Engram, schema 4 from an older one
        val old = craft(p, schema = ExportFormat.FORMAT1_SCHEMA) { w -> w.end() }
        assertEquals(1, old[4].toInt())
        val one = "schema=${ExportFormat.FORMAT1_SCHEMA}\n"
        assertVersions(old, listOf(one to ("schema=${ExportFormat.FORMAT1_MIN_SCHEMA - 1}\n" to true), one to ("schema=${ExportFormat.FORMAT2_SCHEMA}\n" to false)))
        assertRejected("ENGF and something else entirely".toByteArray(), p.words, ExportException.Reason.NOT_AN_EXPORT)
        assertRejected(ByteArray(0), p.words, ExportException.Reason.NOT_AN_EXPORT)
    }

    private fun assertVersions(file: ByteArray, cases: List<Pair<String, Pair<String, Boolean>>>) {
        val text = String(file, 7, bodyStart(file) - 7, Charsets.UTF_8)
        for ((from, change) in cases) {
            val (to, older) = change
            check(from in text) { "the header has no $from" }
            val changed = text.replace(from, to).toByteArray(Charsets.UTF_8)
            val bytes = file.copyOfRange(0, 5) + byteArrayOf((changed.size ushr 8).toByte(), changed.size.toByte()) + changed + file.copyOfRange(bodyStart(file), file.size)
            assertRejected(bytes, p.words, ExportException.Reason.UNSUPPORTED_VERSION)
            val e = assertFailsWith<ExportException> { ExportFormat.readHeader(ByteArrayInputStream(bytes)) }
            assertEquals(older, e.older, to)
        }
    }

    @Test fun oversizePartsAreRefusedBeforeTheyAreRead() {
        val huge = file.copyOf().also { it[5] = 0x7f; it[6] = 0 }
        assertRejected(huge, p.words, ExportException.Reason.TOO_LARGE)
        // a record that claims more than any record Engram writes: refused from its length alone
        assertRejected(craftWithLength(ExportFormat.MAX_RECORD + 1), p.words, ExportException.Reason.TOO_LARGE)
        assertRejected(craftWithLength(-1), p.words, ExportException.Reason.TOO_LARGE)
        val piece = craft(p) { w ->
            w.row(Table.ITEMS, listOf("A1", "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null))
            w.fileBegin(listOf("F1", "A1", "image", "image/png", 200_000L, 1L))
            w.raw(Rec.FILE_DATA, ByteArray(ExportFormat.FILE_PIECE + 1))
        }
        assertRejected(piece, p.words, ExportException.Reason.TOO_LARGE)
        val longText = craft(p) { w ->
            w.row(Table.ITEMS, listOf("A1", "note", "manual", 1L, 1L, "", "x".repeat(300_000), null, "personal", "self", null, null, null, "E1", "active", null, null, null))
            w.end()
        }
        assertRejected(longText, p.words, ExportException.Reason.TOO_LARGE)
    }

    /** A body whose first record claims [len] bytes (written by hand: [RecordWriter] refuses to write such a record). */
    private fun craftWithLength(len: Int): ByteArray {
        val (h, key) = ExportFormat.newHeader(p.root, 1L)
        val out = java.io.ByteArrayOutputStream()
        out.write(h.bytes)
        val body = io.github.namanwtf.engram.core.crypto.StreamAead.Writer(key, out, h.bytes)
        body.write(byteArrayOf(Rec.ROW.toByte(), (len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
        body.write(ByteArray(1000))
        body.finish()
        return out.toByteArray()
    }

    @Test fun malformedBodiesAreRefused() {
        val item = listOf("A1", "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null)
        val cases = listOf(
            "no end record" to craft(p) { w -> w.row(Table.ITEMS, item) },
            "rows out of order" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.EVENTS, listOf(1L, "E1", 1L, "manual", "capture", "personal", "c", null, "A1")); w.end() },
            "wrong count" to craft(p) { w -> w.row(Table.ITEMS, item); w.raw(Rec.END, Fields.encode(null, listOf(5L))) },
            "data after the end" to craft(p) { w -> w.end(); w.row(Table.ITEMS, item) },
            "file for no item" to craft(p) { w -> w.fileBegin(listOf("F1", "A9", "image", "image/png", 1L, 1L)); w.fileData(ByteArray(1), 0, 1); w.fileEnd(); w.end() },
            "file shorter than it says" to craft(p) { w -> w.row(Table.ITEMS, item); w.fileBegin(listOf("F1", "A1", "image", "image/png", 10L, 1L)); w.fileData(ByteArray(3), 0, 3); w.fileEnd(); w.end() },
            "file longer than it says" to craft(p) { w -> w.row(Table.ITEMS, item); w.fileBegin(listOf("F1", "A1", "image", "image/png", 2L, 1L)); w.fileData(ByteArray(3), 0, 3); w.fileEnd(); w.end() },
            "a row inside a file" to craft(p) { w -> w.row(Table.ITEMS, item); w.fileBegin(listOf("F1", "A1", "image", "image/png", 2L, 1L)); w.row(Table.ITEMS, item); w.end() },
            "wrong field type" to craft(p) { w -> w.row(Table.ITEMS, item.toMutableList().also { it[3] = "yesterday" }); w.end() },
            "too few fields" to craft(p) { w -> w.row(Table.ITEMS, item.dropLast(1)); w.end() },
            "an id Engram does not make" to craft(p) { w -> w.row(Table.ITEMS, item.toMutableList().also { it[0] = "../../etc" }); w.end() },
            "the same item twice" to craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.ITEMS, item); w.end() },
            "unknown table" to craft(p) { w -> w.raw(Rec.ROW, byteArrayOf(42, 0, 0)); w.end() },
            "unknown record" to craft(p) { w -> w.raw(9, ByteArray(0)); w.end() },
        )
        for ((why, bytes) in cases) {
            val b = fixture()
            val e = assertFailsWith<ExportException>(why) { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
            assertEquals(ExportException.Reason.DAMAGED, e.reason, "$why: ${e.message}")
            assertNothingKept(b)
        }
    }

    @Test fun aCancelLeavesNothing() {
        val b = fixture()
        var n = 0
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(file), p.words, cancelled = { ++n > 2 }) }
        assertEquals(ExportException.Reason.CANCELLED, e.reason)
        assertNothingKept(b)
    }
}
