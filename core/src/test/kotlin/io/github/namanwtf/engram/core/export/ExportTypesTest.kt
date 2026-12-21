package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.TypeBy
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Schema 13 (D425): a note's type and who gave it are in the export; a file of an earlier schema gets each note's type from its source,
 * kind and files, as the migration does; and a type this build does not know, or one only a later build gives, is damage.
 */
class ExportTypesTest {
    private val p = Phrase()

    /** An item's record of schema 12: schema 10's fields and the pin. */
    private val item = listOf("A1", "note", "share", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null, 0L)

    private fun restore(bytes: ByteArray): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(bytes), p.words) }

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"))
        return e.reason
    }

    private fun type(f: StoreFixture, id: String) = f.store.getItem(id)!!.let { it.type to it.typeBy }

    @Test fun aTypeAndWhoGaveItComeBackFromAnExport() {
        val a = fixture()
        val mine = a.note("git stash pop brings the changes back")
        val video = a.note("The drive home", attachments = listOf(NewAttachment("file", "video/mp4", ByteArray(64))))
        a.store.setType(mine, NoteType.CODE)
        val bytes = exportOf(a, p)
        assertEquals(ExportFormat.SCHEMA, ExportFormat.readHeader(ByteArrayInputStream(bytes)).schema)
        assertTrue(ExportFormat.SCHEMA >= ExportFormat.TYPES_SCHEMA, "a file this build writes carries the types")
        val b = restore(bytes)
        assertEquals(NoteType.CODE to TypeBy.PERSON, type(b, mine))
        assertEquals(NoteType.VIDEO to TypeBy.CAPTURE, type(b, video))
    }

    @Test fun anOlderFilesNotesGetTheTypeTheirFilesGive() {
        val b = restore(craft(p, schema = 12) { w ->
            w.row(Table.ITEMS, item)
            w.row(Table.ITEMS, listOf("A2", "web", "share", 2L, 2L, "", "https://example.com", null, "personal", "self", null, null, null, "E2", "active", null, null, null, 0L))
            w.row(Table.ITEMS, listOf("A3", "note", "manual", 3L, 3L, "", "y", null, "personal", "self", null, null, null, "E3", "active", null, null, null, 0L))
            w.fileBegin(listOf("F1", "A1", "file", "video/mp4", 1L, 1L)); w.fileData(ByteArray(1), 0, 1); w.fileEnd()
            w.end()
        })
        assertEquals(NoteType.VIDEO to TypeBy.CAPTURE, type(b, "A1"), "a shared video, known by its file")
        assertEquals(NoteType.LINK to TypeBy.CAPTURE, type(b, "A2"))
        assertEquals(NoteType.NOTE to TypeBy.CAPTURE, type(b, "A3"))
        // and a schema 10 file, without the pin, the same
        assertEquals(NoteType.LINK, type(restore(craft(p) { w -> w.row(Table.ITEMS, listOf("A2", "web", "share", 2L, 2L, "", "https://example.com", null, "personal", "self", null, null, null, "E2", "active", null, null, null)); w.end() }), "A2").first)
    }

    @Test fun aSchemaThirteenFileHoldsOnlyATypeThisBuildGives() {
        fun file(type: Any?, by: Any?) = craft(p, schema = 13) { w -> w.row(Table.ITEMS, item + listOf(type, by)); w.end() }
        assertEquals(NoteType.SKILL to TypeBy.PERSON, type(restore(file("skill", "person")), "A1"))
        assertEquals(NoteType.PHOTO to TypeBy.CAPTURE, type(restore(file("photo", "capture")), "A1"), "the file's type stands, even with no file behind it")
        assertEquals(ExportException.Reason.DAMAGED, rejected(file("recipe", "capture")), "a type this build does not know")
        assertEquals(ExportException.Reason.DAMAGED, rejected(file("NOTE", "capture")))
        assertEquals(ExportException.Reason.DAMAGED, rejected(file("note", "ai")), "an AI's type comes with a later schema")
        assertEquals(ExportException.Reason.DAMAGED, rejected(file("note", "robot")))
        assertEquals(ExportException.Reason.DAMAGED, rejected(file("call", "person")), "a call is never the person's choice")
        assertEquals(ExportException.Reason.DAMAGED, rejected(file("place", "person")))
        assertEquals(ExportException.Reason.DAMAGED, rejected(file(null, "capture")))
        // a record of schema 13 without the two fields is cut short: damaged, never given a type here
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 13) { w -> w.row(Table.ITEMS, item); w.end() }))
    }
}
