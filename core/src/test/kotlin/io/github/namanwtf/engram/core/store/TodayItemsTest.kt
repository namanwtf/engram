package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** D432: the Today screen reads what was kept in one day, newest first; read only, archived notes left out. */
class TodayItemsTest {
    private val f = StoreFixture()
    private val h = 3_600_000L

    @Test fun whatWasKeptInTheDayNewestFirstTheEndsHalfOpen() {
        val start = f.clock - 30 * h
        val end = start + 24 * h
        val before = f.note("Yesterday's last note", createdAt = start - 1)
        val first = f.note("Breakfast with Asha", createdAt = start)
        val mid = f.note("Call the plumber", createdAt = start + 3 * h)
        val last = f.note("Late note", createdAt = end - 1)
        val after = f.note("Tomorrow's first note", createdAt = end)
        val day = f.store.itemsBetween(start, end).map { it.id }
        assertEquals(listOf(last, mid, first), day)
        assertTrue(before !in day && after !in day)
        assertEquals(listOf(last, mid), f.store.itemsBetween(start, end, limit = 2).map { it.id })
        assertEquals(emptyList(), f.store.itemsBetween(end, start))
        assertEquals(emptyList(), f.store.itemsBetween(start, end, limit = 0))
    }

    @Test fun notesOfTheSameMomentComeInTheOrderKeptNewestFirst() {
        val at = f.clock - h
        val a = f.note("First of two", createdAt = at)
        val b = f.note("Second of two", createdAt = at)
        assertEquals(listOf(b, a), f.store.itemsBetween(at, at + 1).map { it.id })
    }

    @Test fun anArchivedNoteIsLeftOutAndASensitiveOneIsListed() {
        val at = f.clock - h
        val kept = f.note("Dinner on Friday", createdAt = at)
        val archived = f.note("Old restored note", createdAt = at + 1)
        val secret = f.note("Your code is 482913", createdAt = at + 2)
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(archived))
        f.store.updateItem(secret, sensitivity = Sensitivity.SENSITIVE)
        val day = f.store.itemsBetween(at, at + h)
        assertEquals(listOf(secret, kept), day.map { it.id })
        assertEquals(Sensitivity.SENSITIVE, day.first().sensitivity)
    }

    @Test fun readingTheDayWritesNothing() {
        f.note("Something kept", createdAt = f.clock - h)
        val changes = f.db.count("SELECT total_changes()")
        f.store.itemsBetween(f.clock - 2 * h, f.clock + h)
        assertEquals(changes, f.db.count("SELECT total_changes()"))
    }
}
