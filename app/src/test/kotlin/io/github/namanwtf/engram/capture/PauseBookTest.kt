package io.github.namanwtf.engram.capture

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PauseBookTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    @Test fun aPauseHoldsUntilItsEnd() {
        val b = PauseBook().pause(now, now + hour)
        assertTrue(b.pausedAt(now)); assertTrue(b.pausedAt(now + hour - 1))
        assertFalse(b.pausedAt(now - 1)); assertFalse(b.pausedAt(now + hour))
        assertEquals(now + hour, b.endAt(now + 10))
        assertNull(b.endAt(now + hour))
    }

    @Test fun resumeEndsItButTheTimeItCoveredStaysPaused() {
        val b = PauseBook().pause(now, Long.MAX_VALUE).resume(now + hour)
        assertNull(b.endAt(now + hour))
        assertTrue(b.pausedAt(now + 10))
        assertFalse(b.pausedAt(now + hour + 1))
    }

    @Test fun untilResumedHasNoEnd() {
        val b = PauseBook().pause(now, Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, b.endAt(now + 400L * 86_400_000L))
    }

    @Test fun oldPausesAreDroppedAfterTheyStopMattering() {
        val b = PauseBook().pause(now, now + hour).pause(now + PauseBook.KEEP_MS + 2 * hour, now + PauseBook.KEEP_MS + 3 * hour)
        assertEquals(1, b.spans.size)
    }

    @Test fun encodesAndDecodes() {
        val b = PauseBook().pause(now, now + hour).pause(now + 2 * hour, Long.MAX_VALUE)
        assertEquals(b, PauseBook.decode(b.encode()))
        assertEquals(PauseBook(), PauseBook.decode(null))
        assertEquals(PauseBook(listOf(5L to 9L)), PauseBook.decode("x-1;5-9;9-5;;-"))
    }

    @Test fun tomorrowMorningIsTheNextSixOClock() {
        val zone = ZoneId.of("Asia/Kolkata")
        fun at(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, d, h, m).atZone(zone).toInstant().toEpochMilli()
        // in the evening: six the next day
        assertEquals(at(14, 6), PauseBook.tomorrowMorning(at(13, 22, 15), zone))
        // from six on: the next day too
        assertEquals(at(14, 6), PauseBook.tomorrowMorning(at(13, 6), zone))
        // before six (after midnight): six the same day, the morning that comes next
        assertEquals(at(13, 6), PauseBook.tomorrowMorning(at(13, 1), zone))
        assertEquals(at(13, 6), PauseBook.tomorrowMorning(at(13, 5, 59), zone))
        // the pause always ends in the future
        assertTrue(PauseBook.tomorrowMorning(at(13, 5, 59), zone) > at(13, 5, 59))
    }
}
