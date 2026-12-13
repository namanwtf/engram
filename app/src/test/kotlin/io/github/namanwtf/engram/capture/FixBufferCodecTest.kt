package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.core.places.Fix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The plain form of one location fix inside its sealed file: fixed size, and anything else is not a fix. */
class FixBufferCodecTest {
    @Test fun roundTrips() {
        val f = Fix(1_800_000_000_000L, 28.6139, 77.2090, 35.5)
        val b = FixBuffer.encode(f)
        assertEquals(32, b.size)
        assertEquals(f, FixBuffer.decode(b))
    }

    @Test fun wrongSizesAreNotFixes() {
        assertNull(FixBuffer.decode(ByteArray(0)))
        assertNull(FixBuffer.decode(ByteArray(31)))
        assertNull(FixBuffer.decode(ByteArray(33)))
    }

    @Test fun fileNamesAreRandomAndSayNothing() {
        val names = List(500) { FixBuffer.randomName() }
        assertEquals(500, names.toSet().size)
        assertTrue(names.all { Regex("[0-9a-f]{32}").matches(it) }) // no time in the name, unlike a ULID
    }

    @Test fun thinningKeepsTheFirstAndTheLast() {
        assertTrue(FixBuffer.thin(FixBuffer.MAX_FILES - 1).isEmpty())
        val n = FixBuffer.MAX_FILES
        val drop = FixBuffer.thin(n)
        assertFalse(0 in drop) // the arrival of the open stay is never lost
        assertFalse(n - 1 in drop)
        assertTrue(drop.size >= n / 2 - 1)
        assertTrue(drop.all { it in 1 until n - 1 })
    }

    @Test fun aFixNextToTheLastOneIsNotKept() {
        val last = Fix(1_800_000_000_000L, 28.6139, 77.2090, 20.0)
        assertTrue(PlacesSource.isNew(last, null))
        assertFalse(PlacesSource.isNew(last.copy(t = last.t + 60_000L, lat = last.lat + 0.0001), last)) // ~11 m, a minute later
        assertTrue(PlacesSource.isNew(last.copy(t = last.t + 60_000L, lat = last.lat + 0.001), last)) // ~110 m away
        assertTrue(PlacesSource.isNew(last.copy(t = last.t + PlacesSource.NEAR_MS), last)) // same spot, but late enough
    }
}
