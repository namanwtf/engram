package io.github.namanwtf.engram.remind

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReminderBookTest {
    private class MapStore : ReminderBook.Store {
        val m = HashMap<String, Long>()
        override fun all(): Map<String, Long> = HashMap(m)
        override fun put(key: String, value: Long) { m[key] = value }
        override fun remove(keys: Collection<String>) { keys.forEach { m.remove(it) } }
    }

    private val store = MapStore()
    private val book = ReminderBook(store)

    @Test fun keepsOnlyAnIdAndATime() {
        book.set("a", 100L); book.set("b", 200L)
        assertEquals(mapOf("a" to 100L, "b" to 200L), book.all())
        assertEquals(100L, book.at("a"))
        book.set("a", 300L)
        assertEquals(300L, book.at("a"))
        assertEquals(listOf("a"), book.remove(listOf("a", "zzz")))
        assertNull(book.at("a"))
    }

    @Test fun forgettingAnItemDropsItsReminder() {
        book.set("kept", 1L); book.set("forgotten", 2L)
        store.m["unrelated"] = 9L // something else in the same file is left alone
        assertEquals(listOf("forgotten"), book.retainOnly(setOf("kept")))
        assertEquals(mapOf("kept" to 1L), book.all())
        book.clear()
        assertTrue(book.all().isEmpty())
        assertEquals(9L, store.m["unrelated"])
    }

    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 12, h, m).atZone(zone).toInstant().toEpochMilli()
    private fun local(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()

    @Test fun choicesInTheMorning() {
        val c = ReminderBook.choices(at(9), zone)
        assertEquals(LocalDateTime.of(2026, 12, 12, 12, 0), local(c.laterToday!!), "three hours on")
        assertEquals(LocalDateTime.of(2026, 12, 13, 9, 0), local(c.tomorrow))
        assertEquals(LocalDateTime.of(2026, 12, 19, 9, 0), local(c.nextWeek))
    }

    @Test fun choicesInTheEvening() {
        assertEquals(LocalDateTime.of(2026, 12, 12, 20, 0), local(ReminderBook.choices(at(18), zone).laterToday!!), "8 pm comes first")
        assertNull(ReminderBook.choices(at(22, 30), zone).laterToday, "too late for later today")
    }
}
