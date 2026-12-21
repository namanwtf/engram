package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.LocalSources
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Schema 12 (D424): a place may be labelled `hotel`. Such a place goes out and comes back; a file of an earlier schema that holds the
 * label is damaged (an older Engram refuses a schema 12 file as made by a newer one instead), and the older labels still restore.
 */
class ExportHotelTest {
    private val p = Phrase()
    private val place = listOf("P1", "Taj, Goa", "hotel", 15.5, 73.8, 150.0, "named", 1L, 1L)

    private fun restore(bytes: ByteArray): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(bytes), p.words) }

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM places"))
        return e.reason
    }

    @Test fun aHotelGoesOutAndComesBack() {
        val a = fixture()
        a.store.consents.set(LocalSources.CONSENT_PLACES, true)
        val stay = (a.store.capture(a.store.local.capture(DetectedStay(15.5, 73.8, 18.0, a.clock - 5 * H, a.clock - 2 * H, 9))) as CaptureResult.Stored).itemId
        a.store.local.nameFromStay(stay, "Taj, Goa", PlaceLabel.HOTEL)!!
        val bytes = exportOf(a, p)
        assertEquals(ExportFormat.HOTEL_SCHEMA, ExportFormat.readHeader(ByteArrayInputStream(bytes)).schema)
        val b = restore(bytes)
        assertEquals("hotel", b.store.local.places().single().label)
        assertEquals(PlaceLabel.HOTEL, PlaceLabel.parse(b.store.local.places().single().label))
    }

    @Test fun onlyASchemaTwelveFileMayHoldAHotel() {
        assertEquals("hotel", restore(craft(p, schema = 12) { w -> w.row(Table.PLACES, place); w.end() }).store.local.places().single().label)
        for (schema in listOf(10, 11)) {
            assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = schema) { w -> w.row(Table.PLACES, place); w.end() }), "schema $schema")
            // the labels it had are still read
            assertEquals("work", restore(craft(p, schema = schema) { w -> w.row(Table.PLACES, place.with(2, "work")); w.end() }).store.local.places().single().label)
        }
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 12) { w -> w.row(Table.PLACES, place.with(2, "resort")); w.end() }), "an unknown label")
    }

    private fun List<Any?>.with(i: Int, v: Any?): List<Any?> = toMutableList().also { it[i] = v }

    private companion object { const val H = 3_600_000L }
}
