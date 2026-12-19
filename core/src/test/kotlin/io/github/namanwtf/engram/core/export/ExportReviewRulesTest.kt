package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Blank readings, transcripts with no file, and the bounds a restore checks (and capture keeps). */
class ExportReviewRulesTest {
    private val p = Phrase()

    private fun restored(from: StoreFixture): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(exportOf(from, p)), p.words) }

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"))
        return e.reason
    }

    private val item = listOf("A1", "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null)

    @Test fun aPictureReadWithNothingOnItIsNotReadAgainAfterARestore() {
        val a = fixture()
        val id = a.note("", kind = ItemKind.SCREENSHOT, attachments = listOf(NewAttachment("image", "image/png", Random(3).nextBytes(5_000))))
        assertTrue(a.store.setImageText(id, a.store.getItem(id)!!.attachments.single().id, "   ", 0.1f, "ocr-latin-1"))
        // kept as a reading with no text: listed nowhere, searched nowhere, but it counts as read
        assertEquals(1, a.db.count("SELECT COUNT(*) FROM recognized_text WHERE item_id = ? AND text = ''", listOf(id)))
        assertTrue(a.store.recognizedText(id).isEmpty())
        assertTrue(a.store.getItem(id)!!.recognized.isEmpty())
        val b = restored(a)
        assertEquals(1, b.db.count("SELECT COUNT(*) FROM recognized_text WHERE item_id = ? AND text = ''", listOf(id)))
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM jobs WHERE kind = ?", listOf(MemoryStore.JOB_OCR)), "a blank picture is not read again")
        assertTrue(b.store.getItem(id)!!.recognized.isEmpty())
    }

    @Test fun wordsOnAVoiceNoteWithNoAudioComeBack() {
        val a = fixture()
        a.store.consents.set("voice", true)
        val id = a.note("", source = CaptureSource.VOICE, kind = ItemKind.VOICE)
        a.store.updateItem(id, text = "call the plumber")
        assertEquals("", a.store.transcriptOf(id)!!.attachmentId, "the person's words, with no audio to point at")
        val b = restored(a)
        assertEquals(a.store.transcriptOf(id), b.store.transcriptOf(id))
        assertEquals("call the plumber", b.store.getItem(id)!!.text)

        // the same row on a voice note that does have audio is not something Engram writes
        val voice = listOf("A1", "voice", "voice", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null)
        val bytes = craft(p) { w ->
            w.row(Table.ITEMS, voice)
            w.row(Table.TRANSCRIPTS, listOf("A1", "", "", "", 0.0, 1L, 1L, "corrected"))
            w.fileBegin(listOf("F1", "A1", "audio", "audio/wav", 3L, 1L)); w.fileData(byteArrayOf(1, 2, 3), 0, 3); w.fileEnd()
            w.end()
        }
        assertEquals(ExportException.Reason.DAMAGED, rejected(bytes))
    }

    @Test fun namesAndModelIdsHaveTheBoundsCaptureKeeps() {
        val long = "x".repeat(MemoryStore.MAX_NAME_CHARS + 1)
        for (field in listOf(10, 11, 12)) {
            val bytes = craft(p) { w -> w.row(Table.ITEMS, item.toMutableList().also { it[field] = long }); w.end() }
            assertEquals(ExportException.Reason.DAMAGED, rejected(bytes), "field $field")
        }
        val event = craft(p) { w -> w.row(Table.EVENTS, listOf(1L, "E1", 1L, "manual", "capture", "personal", "c", long, null)); w.end() }
        assertEquals(ExportException.Reason.DAMAGED, rejected(event))
        val model = "m".repeat(MemoryStore.MAX_MODEL_CHARS + 1)
        val reading = craft(p) { w -> w.row(Table.ITEMS, item); w.row(Table.RECOGNIZED, listOf("R1", "A1", null, "ocr", "words", 0.9, model, 1L)); w.end() }
        assertEquals(ExportException.Reason.DAMAGED, rejected(reading))

        // and capture keeps within them: a long sender is cut, a long source key is cut and ends with the hash of the whole key
        val f = fixture()
        val key = "notification:com.example:" + "k".repeat(3000)
        val first = f.store.capture(NewCapture(CaptureSource.IMPORT, ItemKind.NOTE, "hello", "", f.clock, sender = long + "y", sourceKey = key))
        assertIs<CaptureResult.Stored>(first)
        val (sender, stored) = f.db.query("SELECT sender, source_key FROM items WHERE id = ?", listOf(first.itemId)) { it.getString(0) to it.getString(1) }.single()
        assertEquals(MemoryStore.MAX_NAME_CHARS, sender.length)
        assertEquals(MemoryStore.MAX_KEY_CHARS, stored.length)
        assertTrue(stored.endsWith("#" + MemoryStore.keyHash(key)))
        // the same long key is the same item again; another long key with the same start is another item
        assertEquals(first.itemId, (f.store.capture(NewCapture(CaptureSource.IMPORT, ItemKind.NOTE, "hello", "", f.clock, sourceKey = key)) as CaptureResult.Stored).itemId)
        val other = f.store.capture(NewCapture(CaptureSource.IMPORT, ItemKind.NOTE, "hello", "", f.clock, sourceKey = key + "z"))
        assertIs<CaptureResult.Stored>(other)
        assertTrue(other.itemId != first.itemId)
        // what capture stored restores
        val b = restored(f)
        assertEquals(2, b.db.count("SELECT COUNT(*) FROM items WHERE source_key IS NOT NULL"))
    }

    @Test fun idsAreCheckedInAliasesLinksAndPromises() {
        val entity = listOf("P1", "person", "Asha", "asha", 1L, "confirmed")
        val cases = listOf(
            listOf(Table.ENTITIES to entity, Table.ALIASES to listOf("P 1", "asha k")),
            listOf(Table.ENTITIES to entity, Table.LINKS to listOf("L-1", "item", "A1", "mentions", "entity", "P1", 1.0, "A1", null, "user", 1L, "confirmed")),
            listOf(Table.ENTITIES to entity, Table.LINKS to listOf("L1", "item", "A1", "mentions", "entity", "../P1", 1.0, "A1", null, "user", 1L, "confirmed")),
            listOf(Table.COMMITMENTS to listOf("C1", "A1", "X;1", "outgoing", null, "send deck", null, "done", 0.9, 1L, "confirmed", "rules")),
            listOf(Table.COMMITMENTS to listOf("C1", "A1", null, "outgoing", "", "send deck", null, "done", 0.9, 1L, "confirmed", "rules")),
        )
        for (rows in cases) {
            val bytes = craft(p) { w -> w.row(Table.ITEMS, item); for ((t, v) in rows) w.row(t, v); w.end() }
            assertEquals(ExportException.Reason.DAMAGED, rejected(bytes), rows.toString())
        }
    }

    @Test fun aHandWrittenToDoCameWithSchemaNine() {
        // D285: the user state 'kept' (a to-do written by hand, D281) is new in schema 9; a file of an earlier schema holding one is damaged
        val todo = listOf("C1", "A1", null, "mine", null, "Call the plumber", null, "open", 1.0, 1L, "kept")
        val old = craft(p, schema = 8) { w -> w.row(Table.ITEMS, item); w.row(Table.COMMITMENTS, todo); w.end() }
        assertEquals(ExportException.Reason.DAMAGED, rejected(old))
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(craft(p, schema = 9) { w -> w.row(Table.ITEMS, item); w.row(Table.COMMITMENTS, todo); w.end() }), p.words)
        assertEquals(1, b.db.count("SELECT COUNT(*) FROM commitments WHERE id = 'C1' AND user_state = 'kept' AND origin = 'person'"))
        // a schema 8 file without one is still read as it is
        val c = fixture()
        Restorer(c.store).restore(ByteArrayInputStream(craft(p, schema = 8) { w -> w.row(Table.ITEMS, item); w.end() }), p.words)
        assertEquals(1, c.db.count("SELECT COUNT(*) FROM items"))
    }

    @Test fun aConsentRowForTypedNotesIsSkipped() {
        val bytes = craft(p) { w ->
            w.row(Table.CONSENTS, listOf("manual", 1L, 1L, "", null))
            w.row(Table.CONSENTS, listOf("share", 1L, 1L, "", null))
            w.end()
        }
        val b = fixture()
        val summary = Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words)
        assertEquals(1, summary.consentsReset)
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM capture_consents WHERE source = 'manual'"))
        assertFalse(b.store.consents.isEnabled("share"))
    }
}
