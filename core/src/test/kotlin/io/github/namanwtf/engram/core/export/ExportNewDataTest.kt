package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventDetails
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The data of schemas 2 to 4 (source keys, consent identities, forgotten keys, transcripts, read text) goes out and comes back. */
class ExportNewDataTest {
    private val p = Phrase()

    private fun restored(from: StoreFixture): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(exportOf(from, p)), p.words) }

    private fun StoreFixture.event(id: Long, title: String = "Design review"): NewCapture {
        val start = clock + id * 3_600_000L
        return NewCapture(CaptureSource.CALENDAR, ItemKind.EVENT, "$title in Room 4", title, clock, dueAt = start,
            sourceKey = "calendar:1:$id:$start", event = EventDetails("1", id, start, start + 3_600_000L, location = "Room 4"))
    }

    private fun StoreFixture.withCalendar() = apply {
        store.consents.set("calendar", true)
        store.consents.set("calendar:1", true, identity = "me@example.org|com.example|Work")
    }

    @Test fun sourceKeysAndFingerprintsComeBackAndAReadOfTheSameInstanceUpdatesInPlace() {
        val a = fixture().withCalendar()
        val id = (a.store.capture(a.event(7)) as CaptureResult.Stored).itemId
        val before = a.db.query("SELECT source_key, source_hash FROM items WHERE id = ?", listOf(id)) { it.getString(0) to it.getString(1) }.single()
        val b = restored(a)
        assertEquals(before, b.db.query("SELECT source_key, source_hash FROM items WHERE id = ?", listOf(id)) { it.getString(0) to it.getString(1) }.single())
        // the facts the calendar stated come back too: no analysis could find them again
        val fact = b.store.graph.extractionsOf(id).single { it.extractor == MemoryStore.SOURCE_CALENDAR }
        assertEquals("Room 4", fact.attrs["location"] ?: fact.attrs.values.first { it == "Room 4" })
        // with the calendar switched on again, the same instance is the same item, not a second one
        b.withCalendar()
        val again = b.store.capture(b.event(7))
        assertIs<CaptureResult.Stored>(again)
        assertEquals(id, again.itemId)
        assertEquals(CaptureResult.Change.UNCHANGED, again.change)
        assertEquals(1, b.db.count("SELECT COUNT(*) FROM items"))
    }

    @Test fun twoItemsWithOneSourceKeyAreDamage() {
        val row = { id: String -> listOf(id, "event", "calendar", 1L, 1L, "t", "x", null, "personal", "self", null, null, null, "E$id", "active", "calendar:1:7:1", "a".repeat(64)) }
        val bytes = craft(p) { w -> w.row(Table.ITEMS, row("A1")); w.row(Table.ITEMS, row("A2")); w.end() }
        val b = fixture()
        assertEquals(ExportException.Reason.DAMAGED, assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }.reason)
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"))
        // and a fingerprint that is not one Engram writes
        val odd = craft(p) { w -> w.row(Table.ITEMS, row("A1").toMutableList().also { it[16] = "not a hash" }); w.end() }
        assertEquals(ExportException.Reason.DAMAGED, assertFailsWith<ExportException> { Restorer(fixture().store).restore(ByteArrayInputStream(odd), p.words) }.reason)
    }

    @Test fun everySwitchComesBackOffWithWhatItWasGivenFor() {
        val a = fixture().withCalendar()
        a.store.consents.set("notification", true)
        a.store.consents.set("notification:com.example.chat", true)
        a.store.consents.set("notification:com.example.bank", false)
        a.store.consents.set("voice", true)
        val b = restored(a)
        for (key in listOf("calendar", "calendar:1", "notification", "notification:com.example.chat", "notification:com.example.bank", "voice", "share", "tile", "screenshot")) {
            assertFalse(b.store.consents.isEnabled(key), key)
        }
        // the apps and calendars are still listed, switched off, so they can be switched on again
        assertEquals(listOf("com.example.bank" to false, "com.example.chat" to false), b.store.consents.notificationAppStates())
        assertEquals("me@example.org|com.example|Work", b.store.consents.identityOf("calendar:1"))
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM capture_consents WHERE enabled = 1"))
        // a consent key for a source this build does not know is damage
        val bad = craft(p) { w -> w.row(Table.CONSENTS, listOf("radio:1", 1L, 1L, "", null)); w.end() }
        assertEquals(ExportException.Reason.DAMAGED, assertFailsWith<ExportException> { Restorer(fixture().store).restore(ByteArrayInputStream(bad), p.words) }.reason)
    }

    @Test fun somethingForgottenStaysForgottenAfterARestore() {
        val a = fixture().withCalendar()
        val gone = (a.store.capture(a.event(7)) as CaptureResult.Stored).itemId
        a.store.capture(a.event(8, "Lunch"))
        a.store.forgetter.forgetItem(gone)
        assertEquals(1, a.db.count("SELECT COUNT(*) FROM source_tombstones"))
        val b = restored(a)
        assertEquals(
            a.db.query("SELECT source, key_hash, created_at FROM source_tombstones") { listOf(it.getString(0), it.getString(1), it.getLong(2)) },
            b.db.query("SELECT source, key_hash, created_at FROM source_tombstones") { listOf(it.getString(0), it.getString(1), it.getLong(2)) },
        )
        b.withCalendar()
        val back = b.store.capture(b.event(7))
        assertIs<CaptureResult.Refused>(back)
        assertEquals(MemoryStore.FORGOTTEN, back.reason)
        assertEquals(listOf("Lunch"), b.store.items(source = CaptureSource.CALENDAR).map { it.title })
    }

    @Test fun aTranscriptComesBackWithItsFileAndIsNotMadeAgain() {
        val a = fixture()
        a.store.consents.set("voice", true)
        val wav = Random(9).nextBytes(70_000)
        val id = a.note("", source = CaptureSource.VOICE, kind = ItemKind.VOICE, attachments = listOf(NewAttachment("audio", "audio/wav", wav)))
        val att = a.store.getItem(id)!!.attachments.single().id
        a.store.setTranscript(id, att, "Kal Ravi ko deck bhejna hai", "whisper-tiny", "hi", 0.8f)
        val before = a.store.transcriptOf(id)!!
        val b = restored(a)
        assertEquals(before, b.store.transcriptOf(id))
        assertEquals(att, b.store.getItem(id)!!.attachments.single().id, "the attachment keeps its id, so the transcript still points at it")
        assertEquals("Kal Ravi ko deck bhejna hai", b.store.getItem(id)!!.text)
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM jobs WHERE kind = 'transcribe'"), "no model is needed again for a voice note already transcribed")
        assertTrue(b.store.search.search("deck bhejna").any { it.item.id == id })

        // a voice note that was never transcribed waits for the model again
        val c = fixture()
        c.store.consents.set("voice", true)
        val raw = c.note("", source = CaptureSource.VOICE, kind = ItemKind.VOICE, attachments = listOf(NewAttachment("audio", "audio/wav", wav)))
        val d = restored(c)
        assertEquals(listOf(raw), d.db.query("SELECT item_id FROM jobs WHERE kind = 'transcribe' AND state = 'pending'") { it.getString(0) })
    }

    @Test fun textReadFromPicturesComesBackIsSearchedAndIsNotReadAgain() {
        val a = fixture()
        val png = Random(4).nextBytes(20_000)
        val read = a.note("", kind = ItemKind.SCREENSHOT, attachments = listOf(NewAttachment("image", "image/png", png)))
        val readAtt = a.store.getItem(read)!!.attachments.single().id
        a.store.setImageText(read, readAtt, "Booking ref PNR 4521 for Chennai", 0.9f, "ocr-latin-1")
        // typed text next to a picture that was never read: the picture still waits for OCR
        val unread = a.note("my notes about the whiteboard", kind = ItemKind.PHOTO, attachments = listOf(NewAttachment("image", "image/jpeg", png)))
        val before = a.store.recognizedText(read)
        val b = restored(a)
        assertEquals(before, b.store.recognizedText(read))
        // the full-text row and the analysis read the recognised text
        assertTrue(b.store.search.search("PNR 4521").any { it.item.id == read })
        assertTrue(b.store.search.search("Chennai").any { it.item.id == read })
        assertEquals(b.store.itemCount().toInt(), b.store.vectors.size)
        assertEquals(listOf(unread), b.db.query("SELECT item_id FROM jobs WHERE kind = 'ocr' AND state = 'pending'") { it.getString(0) })
        assertNotNull(b.store.getItem(read)!!.recognized.singleOrNull())
    }

    @Test fun textReadFromAFileThatIsNotInTheExportIsDamage() {
        val item = listOf("A1", "photo", "manual", 1L, 1L, "", "", null, "personal", "self", null, null, null, "E1", "active", null, null, null)
        val bytes = craft(p) { w ->
            w.row(Table.ITEMS, item)
            w.row(Table.RECOGNIZED, listOf("R1", "A1", "F9", "ocr", "words", 0.9, "m", 1L))
            w.end()
        }
        assertEquals(ExportException.Reason.DAMAGED, assertFailsWith<ExportException> { Restorer(fixture().store).restore(ByteArrayInputStream(bytes), p.words) }.reason)
        val transcript = craft(p) { w ->
            w.row(Table.ITEMS, item)
            w.row(Table.TRANSCRIPTS, listOf("A1", "F9", "m", "en", 0.5, 1L, 1L, "auto"))
            w.end()
        }
        assertEquals(ExportException.Reason.DAMAGED, assertFailsWith<ExportException> { Restorer(fixture().store).restore(ByteArrayInputStream(transcript), p.words) }.reason)
        val unknownKind = craft(p) { w ->
            w.row(Table.ITEMS, item)
            w.row(Table.RECOGNIZED, listOf("R1", "A1", null, "handwriting", "words", 0.9, "m", 1L))
            w.end()
        }
        assertEquals(ExportException.Reason.DAMAGED, assertFailsWith<ExportException> { Restorer(fixture().store).restore(ByteArrayInputStream(unknownKind), p.words) }.reason)
    }

    @Test fun theProgressTotalCountsTheNewTables() {
        val a = fixture().withCalendar()
        val gone = (a.store.capture(a.event(7)) as CaptureResult.Stored).itemId
        a.store.forgetter.forgetItem(gone)
        val png = Random(4).nextBytes(1_000)
        val read = a.note("", kind = ItemKind.SCREENSHOT, attachments = listOf(NewAttachment("image", "image/png", png)))
        a.store.setImageText(read, a.store.getItem(read)!!.attachments.single().id, "words", 0.9f, "m")
        var last = 0L to 0L
        Exporter(a.store).export(p.root, java.io.ByteArrayOutputStream(), progress = { d, t -> last = d to t })
        assertEquals(last.second, last.first, "done reaches the total exactly")
        val rows = listOf("events", "items", "entity_aliases", "entities", "capture_consents", "source_tombstones", "recognized_text", "transcripts").sumOf { a.db.count("SELECT COUNT(*) FROM $it") }
        assertTrue(last.second >= rows + 2, "total ${last.second} < $rows rows + one file")
    }
}
