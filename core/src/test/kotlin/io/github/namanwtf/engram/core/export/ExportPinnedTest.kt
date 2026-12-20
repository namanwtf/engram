package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Schema 11 (D419): a note's pin is in the export, a file of schema 10 restores every note unpinned, and a pin is only 0 or 1. */
class ExportPinnedTest {
    private val p = Phrase()

    private val item = listOf("A1", "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null)

    private fun restore(bytes: ByteArray): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(bytes), p.words) }

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"))
        return e.reason
    }

    @Test fun aPinComesBackFromAnExport() {
        val a = fixture()
        val pinned = a.note("The flat's wifi password is on the fridge")
        val other = a.note("Buy milk")
        assertTrue(a.store.setPinned(pinned, true))
        val bytes = exportOf(a, p)
        assertEquals(ExportFormat.PINNED_SCHEMA, ExportFormat.readHeader(ByteArrayInputStream(bytes)).schema)
        val b = restore(bytes)
        assertTrue(b.store.getItem(pinned)!!.pinned)
        assertFalse(b.store.getItem(other)!!.pinned)
    }

    @Test fun aSchemaTenFileRestoresEveryNoteUnpinned() {
        val b = restore(craft(p, schema = 10) { w -> w.row(Table.ITEMS, item); w.end() })
        assertFalse(b.store.getItem("A1")!!.pinned)
    }

    @Test fun aSchemaElevenFileHoldsOnlyAPinOrNone() {
        assertTrue(restore(craft(p, schema = 11) { w -> w.row(Table.ITEMS, item + 1L); w.end() }).store.getItem("A1")!!.pinned)
        assertFalse(restore(craft(p, schema = 11) { w -> w.row(Table.ITEMS, item + 0L); w.end() }).store.getItem("A1")!!.pinned)
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 11) { w -> w.row(Table.ITEMS, item + 2L); w.end() }))
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 11) { w -> w.row(Table.ITEMS, item + (-1L)); w.end() }))
        // a record of schema 11 without the field is cut short: damaged, never read as unpinned
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 11) { w -> w.row(Table.ITEMS, item); w.end() }))
    }
}
