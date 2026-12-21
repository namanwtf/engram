package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NewOrigin
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginHow
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Schema 14 (D426): where each note's thing lives goes out and comes back; a file of an earlier schema has none, and its notes get the
 * ones their content allows at the end of the restore; only what the store itself would write is read.
 */
class ExportOriginsTest {
    private val p = Phrase()

    /** An item's record of schema 13: schema 10's fields, the pin, the type and who gave it. */
    private fun item(id: String, kind: String, source: String, text: String = "x", type: String = "note", by: String = "capture", key: String? = null) =
        listOf(id, kind, source, 1L, 1L, "", text, null, "personal", "self", null, null, null, "E$id", "active", key, null, null, 0L, type, by)
    private fun origin(id: String, kind: String, url: String? = null, app: String? = null, location: String? = null, label: String? = null, at: Long = 1L, how: String = "capture") =
        listOf(id, kind, url, app, location, label, at, how)

    private fun restore(bytes: ByteArray): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(bytes), p.words) }

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"))
        return e.reason
    }

    @Test fun originsGoOutAndComeBack() {
        val a = fixture()
        for (s in listOf("share", "screenshot")) a.store.consents.set(s, true)
        val web = (a.store.capture(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "https://example.com/post", createdAt = a.clock, origin = NewOrigin(app = "com.reddit"))) as CaptureResult.Stored).itemId
        val file = (a.store.capture(NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "", createdAt = a.clock + 1, attachments = listOf(NewAttachment("file", "application/pdf", ByteArray(8))),
            origin = NewOrigin(fileUri = "content://p/document/1", fileName = "lease.pdf"))) as CaptureResult.Stored).itemId
        val shot = (a.store.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = a.clock + 2, sourceKey = "shot:1",
            attachments = listOf(NewAttachment("image", "image/png", ByteArray(8))), origin = NewOrigin(app = "Chrome"))) as CaptureResult.Stored).itemId
        a.store.setImageText(shot, null, "youtube.com/watch?v=abc\nTitle", 0.9f, "ocr")
        val typed = a.note("typed")
        val bytes = exportOf(a, p)
        assertEquals(ExportFormat.ORIGINS_SCHEMA, ExportFormat.readHeader(ByteArrayInputStream(bytes)).schema)
        val b = restore(bytes)
        for (id in listOf(web, file, shot)) assertEquals(a.store.origins.of(id), b.store.origins.of(id), id)
        assertEquals(OriginHow.SCREEN, b.store.origins.of(shot)!!.how)
        assertNull(b.store.origins.of(typed))
    }

    @Test fun anOlderFilesNotesGetTheOriginTheirContentAllows() {
        val b = restore(craft(p, schema = 13) { w ->
            w.row(Table.ITEMS, item("A1", "web", "share", "read https://example.com/a", "link"))
            w.row(Table.ITEMS, item("A2", "event", "calendar", "Dentist", "event", key = "calendar:1:7:100"))
            w.row(Table.ITEMS, item("A3", "note", "manual"))
            w.end()
        })
        assertEquals(Origin("A1", OriginKind.WEB, url = "https://example.com/a", at = 1L, how = OriginHow.BACKFILL), b.store.origins.of("A1"))
        assertEquals(Origin("A2", OriginKind.CALENDAR, location = "7", at = 1L, how = OriginHow.BACKFILL), b.store.origins.of("A2"))
        assertNull(b.store.origins.of("A3"))
        // a schema 13 file cannot hold the table
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 13) { w ->
            w.row(Table.ITEMS, item("A1", "web", "share", "https://example.com/a", "link")); w.row(Table.ORIGINS, origin("A1", "app")); w.end()
        }))
    }

    @Test fun aSchemaFourteenFileHoldsOnlyWhatTheStoreWrites() {
        fun file(vararg rows: Pair<Table, List<Any?>>) = craft(p, schema = 14) { w -> for ((t, v) in rows) w.row(t, v); w.end() }
        val share = Table.ITEMS to item("A1", "web", "share", "https://example.com/a", "link")
        val ok = restore(file(share, Table.ORIGINS to origin("A1", "web", url = "https://example.com/a", app = "com.reddit")))
        assertEquals(Origin("A1", OriginKind.WEB, url = "https://example.com/a", app = "com.reddit", at = 1L), ok.store.origins.of("A1"))
        // a note without one in a schema 14 file stays without: nothing is worked out for a file that could have said it
        assertNull(restore(file(share)).store.origins.of("A1"))
        for ((why, bytes) in listOf(
            "the gallery's kind (PR 4)" to file(share, Table.ORIGINS to origin("A1", "gallery", location = "content://media/external/images/media/9")),
            "an unknown kind" to file(share, Table.ORIGINS to origin("A1", "ftp")),
            "an address no browser should get" to file(share, Table.ORIGINS to origin("A1", "web", url = "javascript:alert(1)")),
            "an app address as a web one" to file(share, Table.ORIGINS to origin("A1", "web", url = "intent://scan#Intent;end")),
            "a gallery photo as a file" to file(share, Table.ORIGINS to origin("A1", "file", location = "content://media/external/images/media/9")),
            "a file:// address" to file(share, Table.ORIGINS to origin("A1", "file", location = "file:///data/data/app/db")),
            "read from the screen without an address" to file(share, Table.ORIGINS to origin("A1", "app", how = "screen")),
            "an unknown way of learning it" to file(share, Table.ORIGINS to origin("A1", "app", how = "guess")),
            "no time" to file(share, Table.ORIGINS to origin("A1", "app", at = 0L)),
            "for an item not in the file" to file(share, Table.ORIGINS to origin("A9", "app")),
            "for a typed note" to file(Table.ITEMS to item("A2", "note", "manual"), Table.ORIGINS to origin("A2", "app")),
            "for a call" to file(Table.ITEMS to item("A3", "call", "call_log", type = "call"), Table.ORIGINS to origin("A3", "app")),
            "for a call that says it was shared" to file(Table.ITEMS to item("A4", "call", "share", type = "call"), Table.ORIGINS to origin("A4", "app")),
            "two for one item" to file(share, Table.ORIGINS to origin("A1", "app"), Table.ORIGINS to origin("A1", "app")),
        )) assertEquals(ExportException.Reason.DAMAGED, rejected(bytes), why)
    }

    @Test fun anOlderFilesCallOrStayGetsNoneWhateverItsSourceSays() {
        // a call or a stay is local only, whatever source an odd file gives it (D142): the backfill at the end leaves it without
        val b = restore(craft(p, schema = 13) { w ->
            w.row(Table.ITEMS, item("A1", "call", "share", "https://example.com/a", type = "call")); w.row(Table.ITEMS, item("A2", "web", "share", "https://example.com/b", "link")); w.end()
        })
        assertNull(b.store.origins.of("A1"))
        assertEquals("https://example.com/b", b.store.origins.of("A2")!!.url)
    }

    @Test fun thePersonGivesACallOrAStayNoTypeInARestoreEither() {
        // the store refuses it (MemoryStore.setType), so a file that holds it is damaged (the review of D425)
        for ((kind, source) in listOf("call" to "call_log", "stay" to "places", "note" to "call_log")) {
            assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 13) { w -> w.row(Table.ITEMS, item("A1", kind, source, type = "note", by = "person")); w.end() }), "$kind/$source")
        }
        // the same type given by a person to a note, or by the capture to a call, is fine
        assertEquals("person", restore(craft(p, schema = 13) { w -> w.row(Table.ITEMS, item("A1", "note", "share", type = "note", by = "person")); w.end() }).db.queryOne("SELECT type_by FROM items") { it.getString(0) })
        assertEquals("call", restore(craft(p, schema = 13) { w -> w.row(Table.ITEMS, item("A1", "call", "call_log", type = "call")); w.end() }).db.queryOne("SELECT type FROM items") { it.getString(0) })
    }
}
