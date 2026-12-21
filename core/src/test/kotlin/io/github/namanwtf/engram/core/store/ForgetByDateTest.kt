package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventDetails
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Forget by date (D423): the items kept from one moment (included) until another (not included) go, each as if forgotten on its own
 * page, through [Forgetter.forgetItems]; what is outside the range stays, and the count said before asking is the number that goes.
 */
class ForgetByDateTest {
    @Test fun theStartIsIncludedAndTheEndIsNot() {
        val f = StoreFixture()
        val from = f.at(2026, 12, 1, 0, 0)
        val until = f.at(2026, 12, 3, 0, 0)
        val before = f.note("the last minute of November", createdAt = from - 1)
        val first = f.note("midnight, the first moment of the range", createdAt = from)
        val middle = f.note("in the middle", createdAt = f.at(2026, 12, 2, 13, 0))
        val last = f.note("the last millisecond of the range", createdAt = until - 1)
        val after = f.note("midnight, the next day", createdAt = until)

        assertEquals(3, f.store.forgetter.countKeptBetween(from, until))
        val r = f.store.forgetter.forgetKeptBetween(from, until)
        assertEquals(3, r.items, "the count said before asking is what goes")
        for (gone in listOf(first, middle, last)) assertNull(f.store.getItem(gone), gone)
        for (kept in listOf(before, after)) assertNotNull(f.store.getItem(kept), kept)
        assertEquals(0, f.store.forgetter.countKeptBetween(from, until))
    }

    @Test fun anEmptyOrBackwardRangeForgetsNothing() {
        val f = StoreFixture()
        val a = f.note("a note")
        assertEquals(0, f.store.forgetter.countKeptBetween(f.clock, f.clock))
        assertEquals(0, f.store.forgetter.countKeptBetween(f.clock + 1, f.clock))
        assertEquals(0, f.store.forgetter.forgetKeptBetween(f.clock + 1, f.clock).items)
        assertNotNull(f.store.getItem(a))
        // still written in the audit log, as a forget of a source that held nothing is
        assertTrue(f.store.audit.list().any { it.action == "forget" && it.dataClass == Forgetter.DATES && it.n == 0 })
    }

    @Test fun eachGoesAsOnItsOwnPageFilesDerivedRowsAndOldVersionsRowsToo() {
        val f = StoreFixture()
        f.store.consents.set("screenshot", true)
        val from = f.at(2026, 11, 1, 0, 0)
        val until = f.at(2026, 12, 1, 0, 0)
        val shot = f.note("Boarding pass PNR QX7K2L", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT, createdAt = f.at(2026, 11, 20),
            attachments = listOf(NewAttachment("image", "image/png", ByteArray(2000) { 3 })))
        val kept = f.note("Book the train to Pune", createdAt = f.at(2026, 12, 5))
        val rows = LegacyRows(f)
        val goneTap = rows.tap(shot)
        val keptTap = rows.tap(kept)
        rows.loopMark("reply:$shot")
        assertEquals(1, f.blobs.names().size)

        f.store.forgetter.forgetKeptBetween(from, until)

        assertNull(f.store.getItem(shot))
        assertEquals(0, f.blobs.names().size, "the picture's file goes")
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM attachments"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM events WHERE item_id = ?", listOf(shot)))
        assertEquals(setOf(keptTap), f.db.query("SELECT id FROM feedback") { it.getString(0) }.toSet(), "the old taps on it go (D421)")
        assertTrue(goneTap.isNotEmpty())
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM meta WHERE key LIKE 'loop:%'"), "and the marks of its loops")
        val forget = f.store.audit.list().first { it.action == "forget" }
        assertEquals(Forgetter.DATES, forget.dataClass, "the audit says a forget by date and how many, never the dates")
        assertEquals(1, forget.n)
    }

    @Test fun theAuditLogNeverHoldsTheDates() {
        val f = StoreFixture()
        val from = f.at(2026, 11, 1, 0, 0)
        val until = f.at(2026, 12, 1, 0, 0)
        f.note("in the range", createdAt = f.at(2026, 11, 20, 9, 30))
        f.store.forgetter.forgetKeptBetween(from, until) // one thing goes
        f.store.forgetter.forgetKeptBetween(from, until) // now an empty range: nothing goes, still written
        f.store.forgetter.forgetKeptBetween(until, from) // a backward range
        val forgets = f.store.audit.list().filter { it.action == "forget" }
        assertEquals(listOf(0, 0, 1), forgets.map { it.n }.sorted())
        for (row in forgets) {
            assertEquals(Forgetter.DATES, row.dataClass)
            assertEquals(Forgetter.DATES, row.detail, "only the word, never the days")
        }
        val written = listOf(from, until, from / 1000, until / 1000).map(Long::toString) + listOf("2026-11", "2026-12", "2026/11", "Nov", "Dec")
        for (row in f.store.audit.list()) for (w in written) {
            assertTrue(w !in row.detail && w !in row.dataClass, "'$w' is in the audit log: ${row.action} ${row.dataClass} ${row.detail}")
        }
    }

    @Test fun aCalendarInstanceForgottenByDateDoesNotComeBack() {
        val f = StoreFixture()
        f.store.consents.set("calendar", true)
        f.store.consents.set("calendar:42", true)
        val at = f.at(2026, 11, 20)
        val r = f.store.capture(NewCapture(CaptureSource.CALENDAR, ItemKind.EVENT, "Dentist", "Dentist", at, sourceKey = "calendar:42:7:$at",
            event = EventDetails("42", 7, at, at + 3_600_000)))
        val id = (r as CaptureResult.Stored).itemId
        f.store.forgetter.forgetKeptBetween(f.at(2026, 11, 1, 0, 0), f.at(2026, 12, 1, 0, 0))
        assertNull(f.store.getItem(id))
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM source_tombstones WHERE source = 'calendar'"), "its tombstone stays, as for one forgotten on its page")
    }
}
