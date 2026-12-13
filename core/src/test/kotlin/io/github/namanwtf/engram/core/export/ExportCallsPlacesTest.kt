package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.calls.CallCursor
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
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
import kotlin.test.assertFalse
import kotlin.test.assertIs

/** Calls, named places and stays are in the encrypted export (D145) and come back; a file of schema 5 is still read. */
class ExportCallsPlacesTest {
    private val p = Phrase()
    private val h = 3_600_000L

    private fun StoreFixture.withSources() = apply {
        store.consents.set(CallRules.CONSENT, true)
        store.consents.set(LocalSources.CONSENT_PLACES, true)
    }

    @Test fun callsPlacesAndStaysGoOutAndComeBack() {
        val a = fixture().withSources()
        val call = (a.store.capture(CallRules.capture(CallLogRow(9, "+91 98765 43210", "Asha", CallRules.TYPE_MISSED, a.clock - h, 0))!!) as CaptureResult.Stored).itemId
        val stay = (a.store.capture(a.store.local.capture(DetectedStay(28.6139, 77.2090, 18.0, a.clock - 5 * h, a.clock - 2 * h, 9))) as CaptureResult.Stored).itemId
        val place = a.store.local.nameFromStay(stay, "Home", PlaceLabel.HOME)!!
        val tables = listOf("calls", "places", "stays")
        val before = tables.associateWith { t -> a.db.query("SELECT * FROM $t") { r -> (0 until 9).mapNotNull { runCatching { r.getStringOrNull(it) }.getOrNull() } } }

        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(exportOf(a, p)), p.words)
        for (t in tables) assertEquals(before[t], b.db.query("SELECT * FROM $t") { r -> (0 until 9).mapNotNull { runCatching { r.getStringOrNull(it) }.getOrNull() } }, t)
        val s = b.store.getItem(stay)!!.stay!!
        assertEquals(place.id, s.placeId)
        assertEquals("Home", s.placeName)
        assertEquals("Asha", b.store.getItem(call)!!.call!!.name)
        // both sources come back off, and the call log is not read in again from before the newest call that came back
        assertFalse(b.store.consents.isEnabled(CallRules.CONSENT))
        assertFalse(b.store.consents.isEnabled(LocalSources.CONSENT_PLACES))
        assertEquals(CallCursor(date = a.clock - h), b.store.local.callCursor())
        // switched on again on the same phone: the same call is the same item
        b.withSources()
        val again = b.store.capture(CallRules.capture(CallLogRow(9, "+91 98765 43210", "Asha", CallRules.TYPE_MISSED, a.clock - h, 0))!!)
        assertIs<CaptureResult.Stored>(again)
        assertEquals(call, again.itemId)
        assertEquals(1, b.db.count("SELECT COUNT(*) FROM calls"))
    }

    private val callItem = listOf("C1", "call", "call_log", 1L, 1L, "", "Asha", null, "personal", "incoming", "Asha", null, null, "E1", "active", "call:1:1", null, null)
    private val stayItem = listOf("S1", "stay", "places", 1L, 1L, "", "", null, "personal", "self", null, null, null, "E2", "active", "stay:1", null, null)
    private val callRow = listOf("C1", "123", "Asha", "missed", 1L, 0L, "", 0L)
    private val placeRow = listOf("P1", "Home", "home", 28.6, 77.2, 150.0, "named", 1L, 1L)
    private val stayRow = listOf("S1", 28.6, 77.2, 20.0, 1L, 3_600_001L, "P1")

    @Test fun aSchemaFiveFileIsReadAndMayNotHoldTheNewTables() {
        val old = craft(p, schema = 5) { w -> w.row(Table.ITEMS, callItem.toMutableList().also { it[1] = "note"; it[2] = "manual"; it[15] = null }); w.end() }
        val b = fixture()
        Restorer(b.store).restore(ByteArrayInputStream(old), p.words)
        assertEquals(1, b.db.count("SELECT COUNT(*) FROM items"))
        val bad = craft(p, schema = 5) { w -> w.row(Table.ITEMS, callItem); w.row(Table.CALLS, callRow); w.end() }
        val e = assertFailsWith<ExportException> { Restorer(fixture().store).restore(ByteArrayInputStream(bad), p.words) }
        assertEquals(ExportException.Reason.DAMAGED, e.reason)
    }

    @Test fun rowsThatEngramDoesNotWriteAreDamage() {
        val good = craft(p) { w -> w.row(Table.ITEMS, callItem); w.row(Table.ITEMS, stayItem); w.row(Table.CALLS, callRow); w.row(Table.PLACES, placeRow); w.row(Table.STAYS, stayRow); w.end() }
        val ok = fixture()
        Restorer(ok.store).restore(ByteArrayInputStream(good), p.words)
        assertEquals(1, ok.db.count("SELECT COUNT(*) FROM stays WHERE place_id = 'P1'"))

        fun <T> List<T>.with(i: Int, v: T) = toMutableList().also { it[i] = v }
        val cases = mapOf(
            "a call for an item that is not a call" to craft(p) { w -> w.row(Table.ITEMS, stayItem); w.row(Table.CALLS, callRow.with(0, "S1")); w.end() },
            "a call for no item" to craft(p) { w -> w.row(Table.CALLS, callRow); w.end() },
            "an unknown call type" to craft(p) { w -> w.row(Table.ITEMS, callItem); w.row(Table.CALLS, callRow.with(3, "conference")); w.end() },
            "a blank call name" to craft(p) { w -> w.row(Table.ITEMS, callItem); w.row(Table.CALLS, callRow.with(2, " ")); w.end() },
            "an unknown presentation" to craft(p) { w -> w.row(Table.ITEMS, callItem); w.row(Table.CALLS, callRow.with(6, "-2")); w.end() },
            "a withheld number that is there" to craft(p) { w -> w.row(Table.ITEMS, callItem); w.row(Table.CALLS, callRow.with(6, "hidden")); w.end() },
            "a name flag that is not 0 or 1" to craft(p) { w -> w.row(Table.ITEMS, callItem); w.row(Table.CALLS, callRow.with(7, 2L)); w.end() },
            "a place off the earth" to craft(p) { w -> w.row(Table.PLACES, placeRow.with(3, 91.0)); w.end() },
            "a place state" to craft(p) { w -> w.row(Table.PLACES, placeRow.with(6, "secret")); w.end() },
            "a named place without a name" to craft(p) { w -> w.row(Table.PLACES, placeRow.with(1, "")); w.end() },
            "a place radius" to craft(p) { w -> w.row(Table.PLACES, placeRow.with(5, Double.NaN)); w.end() },
            "a stay at a place not in the file" to craft(p) { w -> w.row(Table.ITEMS, stayItem); w.row(Table.STAYS, stayRow); w.end() },
            "a stay that ends before it begins" to craft(p) { w -> w.row(Table.ITEMS, stayItem); w.row(Table.STAYS, stayRow.with(5, 0L).with(6, null)); w.end() },
            "a stay longer than a week" to craft(p) { w -> w.row(Table.ITEMS, stayItem); w.row(Table.STAYS, stayRow.with(5, 10L * 24 * h).with(6, null)); w.end() },
            "stays before places" to craft(p) { w -> w.row(Table.ITEMS, stayItem); w.row(Table.STAYS, stayRow.with(6, null)); w.row(Table.PLACES, placeRow); w.end() },
        )
        for ((why, bytes) in cases) {
            val b = fixture()
            val e = assertFailsWith<ExportException>(why) { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
            assertEquals(ExportException.Reason.DAMAGED, e.reason, "$why: ${e.message}")
            assertEquals(0, b.db.count("SELECT COUNT(*) FROM items") + b.db.count("SELECT COUNT(*) FROM places"), why)
        }
    }
}
