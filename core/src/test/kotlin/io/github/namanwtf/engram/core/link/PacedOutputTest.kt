package io.github.namanwtf.engram.core.link

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PacedOutputTest {
    @Test fun bytesArriveWholeAndInSlices() {
        val sink = ByteArrayOutputStream()
        var waits = 0
        val data = ByteArray(10_000) { it.toByte() }
        PacedOutput(sink, 4096) { waits++ }.write(data, 0, data.size)
        assertContentEquals(data, sink.toByteArray())
        assertEquals(3, waits, "4096 + 4096 + 1808")
    }

    @Test fun aReaderThatIsNotReadingStopsTheWriterAtTheNextSlice() {
        val sink = ByteArrayOutputStream()
        var waits = 0
        val out = PacedOutput(sink, 100) { if (++waits == 3) throw IOException("the reader is not reading") }
        assertFailsWith<IOException> { out.write(ByteArray(1000), 0, 1000) }
        assertEquals(200, sink.size(), "two slices went through; nothing after the failure")
    }

    @Test fun offsetsAreHonoured() {
        val sink = ByteArrayOutputStream()
        PacedOutput(sink, 3) {}.write(byteArrayOf(1, 2, 3, 4, 5, 6, 7), 2, 4)
        assertContentEquals(byteArrayOf(3, 4, 5, 6), sink.toByteArray())
    }
}
