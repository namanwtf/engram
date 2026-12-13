package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.core.places.Fix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
