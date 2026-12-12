package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaFive
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.AnalysedText
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.Sensitivity
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Text read from a picture goes through the same path as an edit of the text, and is forgotten with the item. */
class RecognizedTextTest {
    private val png = listOf(NewAttachment("image", "image/png", ByteArray(3000) { 3 }))

    private fun screenshot(f: StoreFixture): String {
        f.store.consents.set(CaptureSource.SCREENSHOT.wire, true)
        return f.note("", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT, attachments = png)
    }

    @Test fun aPictureQueuesOneOcrJobAndNothingRunsAtCapture() {
        val f = StoreFixture()
        val id = f.note("look at this", source = CaptureSource.SHARE, kind = ItemKind.PHOTO, attachments = png + png)
        assertEquals(listOf(id to "ocr"), f.store.pendingJobs("ocr"))
        assertTrue(f.store.recognizedText(id).isEmpty())
    }

    @Test fun ocrTextIsSearchedExtractedIndexedAndMakesCards() {
        val f = StoreFixture()
        val id = screenshot(f)
        val att = f.store.getItem(id)!!.attachments.single().id
        assertTrue(f.store.search.search("quokkaflight").isEmpty())
        val read = "quokkaflight Flight 6E-512 DEL to BOM tomorrow 6am, PNR ABC123"
        assertTrue(f.store.setImageText(id, att, read, 0.87f, "ppocr-test"))

        val item = f.store.getItem(id)!!
        assertEquals("", item.text, "the item's own text is not touched")
        val r = item.recognized.single()
        assertEquals(read, r.text); assertEquals(0.87f, r.confidence, 1e-6f); assertEquals(att, r.attachmentId); assertEquals("ppocr-test", r.modelId)
        // full text (with a snippet from the read text), vectors, extraction and cards all see it
        val hit = f.store.search.search("quokkaflight").single()
        assertEquals(id, hit.item.id)
        assertTrue("quokkaflight" in hit.snippet, hit.snippet)
        assertTrue(f.store.vectors.contains(id))
        val ex = f.store.graph.extractionsOf(id)
        assertTrue(ex.any { it.kind == "booking" }, ex.toString())
        // spans index into the analysed text (title, text, then the read text)
        val analysed = AnalysedText.of(item)
        assertTrue(ex.all { it.start >= 0 && it.end <= analysed.length })
        assertTrue(f.store.cards.list().any { it.kind == CardKind.TRAVEL }, "a booking read from a screenshot makes a travel card")
        assertTrue(f.store.pendingJobs("ocr").isEmpty(), "the job is done")
    }

    @Test fun anOtpReadFromAScreenshotRaisesItsSensitivity() {
        val f = StoreFixture()
        val id = screenshot(f)
        assertEquals(Sensitivity.PERSONAL, f.store.getItem(id)!!.sensitivity)
        f.store.setImageText(id, null, "Your OTP is 482913. Do not share it.", 0.9f, "ppocr-test")
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(id)!!.sensitivity)
    }

    @Test fun readingAgainReplacesTheEarlierReading() {
        val f = StoreFixture()
        val id = screenshot(f)
        val att = f.store.getItem(id)!!.attachments.single().id
        f.store.setImageText(id, att, "firstreading", 0.6f, "m")
        f.store.setImageText(id, att, "secondreading", 0.9f, "m")
        assertEquals(listOf("secondreading"), f.store.recognizedText(id).map { it.text })
        // (similar-looking words still meet in the vector search, so the full-text index is checked directly)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("firstreading")))
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("secondreading")))
        // a picture that holds no text clears the reading
        f.store.setImageText(id, att, "  ", 0.0f, "m")
        assertTrue(f.store.recognizedText(id).isEmpty())
        assertFalse(f.store.setImageText("missing", null, "x", 1f, "m"))
    }

    @Test fun editingTheItemKeepsTheReading() {
        val f = StoreFixture()
        val id = screenshot(f)
        f.store.setImageText(id, null, "wombatreading", 0.9f, "m")
        f.store.updateItem(id, title = "My title", text = "my words")
        assertEquals(1, f.store.search.search("wombatreading").size)
        assertEquals(1, f.store.search.search("words").size)
    }

    @Test fun forgettingTheItemLeavesNothingOfItsOcrText() {
        val file = Files.createTempFile("engram-ocr", ".db").toFile()
        try {
            val f = StoreFixture(file)
            val keep = f.note("an unrelated note")
            val id = screenshot(f)
            val secret = "platypus-7731-reading"
            f.store.setImageText(id, f.store.getItem(id)!!.attachments.single().id, "$secret, meet Asha tomorrow at 5pm", 0.8f, "m")
            assertTrue(f.db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ?", listOf(id)) > 0)
            assertTrue(raw(file).contains(secret), "the test must see the text before the forget")

            f.store.forgetter.forgetItem(id)

            assertEquals(0, f.db.count("SELECT COUNT(*) FROM recognized_text"))
            assertEquals(0, f.db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(id)))
            assertEquals(0, f.db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ?", listOf(id)))
            assertEquals(0, f.db.count("SELECT COUNT(*) FROM jobs WHERE item_id = ?", listOf(id)))
            assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("\"$secret\"")))
            assertTrue(f.store.search.search(secret).isEmpty())
            assertFalse(f.store.vectors.contains(id))
            assertFalse(raw(file).contains(secret), "the read text is still in the database file")
            assertEquals(1, f.store.search.search("unrelated").size)
            assertTrue(f.store.getItem(keep) != null)
        } finally { file.delete() }
    }

    @Test fun forgetEverythingEmptiesTheTable() {
        val f = StoreFixture()
        val id = screenshot(f)
        f.store.setImageText(id, null, "something", 0.9f, "m")
        f.store.forgetter.forgetAll()
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM recognized_text"))
    }

    @Test fun readingsKeepTheOrderOfThePicturesWhenOneIsReadAgain() {
        val f = StoreFixture()
        f.store.consents.set(CaptureSource.SCREENSHOT.wire, true)
        val id = f.note("", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT, attachments = png + png)
        val (a, b) = f.store.getItem(id)!!.attachments.map { it.id }.sorted()
        f.store.setImageText(id, a, "first picture", 0.9f, "m")
        f.store.setImageText(id, b, "second picture", 0.9f, "m")
        f.clock += 60_000
        f.store.setImageText(id, a, "first picture again", 0.9f, "m") // a later reading of the first picture stays first
        assertEquals(listOf("first picture again", "second picture"), f.store.recognizedText(id).map { it.text })
    }

    @Test fun aDatabaseFromBeforeOcrWithDataIsMigrated() {
        val file = Files.createTempFile("engram-v1", ".db").toFile()
        try {
            val f = StoreFixture(file)
            val id = screenshot(f)
            val note = f.note("Lunch with Asha on Friday at Toit")
            // make it what an earlier build left: no recognized_text table, the schema version before it
            f.db.dropSchemaFive()
            f.db.execute("DROP TABLE recognized_text")
            f.db.execute("PRAGMA user_version = 3")
            f.db.close()

            val g = StoreFixture(file)
            assertEquals(Schema.VERSION, g.db.queryOne("PRAGMA user_version") { it.getInt(0) })
            assertEquals("Lunch with Asha on Friday at Toit", g.store.getItem(note)!!.text)
            assertEquals(listOf(note), g.store.search.search("toit").map { it.item.id })
            assertEquals(listOf(id to "ocr"), g.store.pendingJobs("ocr"), "the queued reading survives")
            assertTrue(g.store.recognizedText(id).isEmpty())
            assertTrue(g.store.setImageText(id, null, "quokkaticket PNR XYZ123", 0.8f, "m"))
            assertEquals(id, g.store.search.search("quokkaticket").single().item.id)
            g.db.close()
        } finally { file.delete() }
    }

    private fun raw(f: File): String = String(f.readBytes() + (File(f.path + "-journal").takeIf { it.exists() }?.readBytes() ?: ByteArray(0)), Charsets.ISO_8859_1)
}
